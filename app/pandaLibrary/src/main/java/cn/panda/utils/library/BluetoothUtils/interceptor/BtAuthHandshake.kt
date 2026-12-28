package cn.panda.utils.library.BluetoothUtils.interceptor

import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PIN / PSK 应用层认证握手（HELLO → PROOF → ACK → DONE）与 AES-GCM 会话密钥安装。
 *
 * 认证帧以 [BtCryptoInterceptor.AUTH_HEADER] 标记，不加密、不进正常业务回调；
 * 握手通过后才允许 [BtLink.send] / [BtLink.request] 发送业务数据。
 *
 * 所有握手收发统一在单线程 [executor] 上执行：既保证帧序，又避免从回调投递线程
 * 同步重入同一条 GattQueue 造成死锁。
 */
class BtAuthHandshake internal constructor(
    private val link: BtLink,
    private val config: BtConfig,
    private val secret: String,
    private val initiator: Boolean,
    private val timeoutMs: Long = config.ackTimeoutMs * 3L
) {

    private val waiter = BtResultWaiter<Unit>()
    private val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }

    @Volatile
    private var responderNonce: ByteArray = ByteArray(0)

    @Volatile
    private var expectedInitAck: ByteArray = ByteArray(0)

    @Volatile
    private var crypto: BtCryptoInterceptor? = null

    private val completed = AtomicBoolean(false)
    private val proofAccepted = AtomicBoolean(false)
    private val ackAccepted = AtomicBoolean(false)
    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "bt-auth-handshake").apply { isDaemon = true }
        }

    /** 在后台线程执行握手并返回结果；不应在 Android 主线程调用。 */
    fun execute(): BtResult<Unit> {
        if (secret.isEmpty()) {
            val err = BtError.AuthFailed("authSecret is required for ${config.authMode}")
            fail(err, notifyPeer = true)
            executor.shutdownNow()
            return BtResult.failure(err)
        }
        val callback = object : BtCallback {
            override fun onStateChanged(state: LinkState) {
                if (state is LinkState.Failed || state is LinkState.Closed) {
                    val err = (state as? LinkState.Failed)?.error ?: BtError.Closed()
                    fail(err, notifyPeer = false)
                }
            }

            override fun onError(error: BtError) {
                fail(error, notifyPeer = false)
            }
        }
        val authHandler: (BtMessage) -> Unit = { msg ->
            val type = msg.type
            val payload = msg.payload
            try {
                executor.execute { handle(type, payload) }
            } catch (t: Throwable) {
                fail(BtError.AuthFailed("Auth handshake dispatch failed", t), notifyPeer = false)
            }
        }
        link.setAuthMessageHandler(authHandler)
        link.addCallback(callback)
        try {
            if (initiator) {
                val hello = nonce + config.deviceId.toByteArray(Charsets.UTF_8)
                val period = (config.ackTimeoutMs / 3L).coerceAtLeast(200L)
                executor.scheduleAtFixedRate({
                    if (completed.get() || link.isClosed) return@scheduleAtFixedRate
                    link.sendAuthFrame(
                        TYPE_HELLO,
                        hello,
                        config.ackTimeoutMs
                    )
                }, 0L, period, TimeUnit.MILLISECONDS)
            }
            val result = waiter.awaitResult(timeoutMs)
            if (result.isFailure) {
                // 超时/取消等未经过 fail() 的失败路径也必须把链路置为终态并释放资源，
                // 否则 awaitLink 与底层连接会一直悬挂到外层超时。
                val error = result.error ?: BtError.AuthFailed("Authentication failed")
                fail(error, notifyPeer = false)
            }
            return result
        } finally {
            completed.set(true)
            executor.shutdownNow()
            link.setAuthMessageHandler(null)
            link.removeCallback(callback)
        }
    }

    private fun handle(type: Int, payload: ByteArray) {
        if (completed.get()) return
        if (type == TYPE_FAIL) {
            val reason = runCatching { String(payload, Charsets.UTF_8) }.getOrDefault("").take(120)
            fail(
                BtError.AuthFailed("对端认证失败: ${reason.ifBlank { "unknown" }}"),
                notifyPeer = false
            )
            return
        }
        try {
            when (type) {
                TYPE_HELLO -> if (!initiator) onHello(payload)
                TYPE_PROOF -> if (initiator && proofAccepted.compareAndSet(false, true)) onProof(payload)
                TYPE_ACK -> if (!initiator && ackAccepted.compareAndSet(false, true)) onInitAck(payload)
                TYPE_DONE -> if (initiator) finish()
            }
        } catch (e: BtError) {
            fail(e, notifyPeer = true)
        } catch (t: Throwable) {
            fail(BtError.AuthFailed("Auth handshake failed: ${t.message}", t), notifyPeer = true)
        }
    }

    private fun onHello(payload: ByteArray) {
        if (payload.size <= NONCE_BYTES) throw BtError.AuthFailed("Invalid AUTH_HELLO")
        responderNonce = payload.copyOfRange(0, NONCE_BYTES)
        val deviceIdA = String(payload, NONCE_BYTES, payload.size - NONCE_BYTES, Charsets.UTF_8)
        if (deviceIdA.isBlank()) throw BtError.AuthFailed("Invalid AUTH_HELLO deviceId")
        link.setPeerDeviceId(deviceIdA)
        val key = BtCryptoInterceptor.deriveSessionKey(
            secret, responderNonce, deviceIdA, config.deviceId
        )
        val session = BtCryptoInterceptor(key)
        crypto = session
        val proof = session.proof(
            "RESP",
            responderNonce + config.deviceId.toByteArray(Charsets.UTF_8)
        )
        expectedInitAck = session.proof(
            "INIT",
            responderNonce + deviceIdA.toByteArray(Charsets.UTF_8) +
                config.deviceId.toByteArray(Charsets.UTF_8)
        )
        link.sendAuthFrame(
            TYPE_PROOF,
            config.deviceId.toByteArray(Charsets.UTF_8) + proof,
            timeoutMs
        )
    }

    private fun onProof(payload: ByteArray) {
        if (payload.size <= PROOF_BYTES) throw BtError.AuthFailed("Invalid AUTH_PROOF")
        val proof = payload.copyOfRange(payload.size - PROOF_BYTES, payload.size)
        val deviceIdB = String(payload, 0, payload.size - PROOF_BYTES, Charsets.UTF_8)
        if (deviceIdB.isBlank()) throw BtError.AuthFailed("Invalid AUTH_PROOF deviceId")
        link.setPeerDeviceId(deviceIdB)
        val key = BtCryptoInterceptor.deriveSessionKey(
            secret, nonce, config.deviceId, deviceIdB
        )
        val session = BtCryptoInterceptor(key)
        val expected = session.proof("RESP", nonce + deviceIdB.toByteArray(Charsets.UTF_8))
        if (!expected.contentEquals(proof)) {
            throw BtError.AuthFailed("AUTH_PROOF mismatch")
        }
        crypto = session
        val ack = session.proof(
            "INIT",
            nonce + config.deviceId.toByteArray(Charsets.UTF_8) +
                deviceIdB.toByteArray(Charsets.UTF_8)
        )
        link.sendAuthFrame(TYPE_ACK, ack, timeoutMs)
    }

    private fun onInitAck(payload: ByteArray) {
        val session = crypto ?: throw BtError.AuthFailed("Missing session key")
        if (!payload.contentEquals(expectedInitAck)) {
            throw BtError.AuthFailed("AUTH_ACK mismatch")
        }
        link.sendAuthFrame(TYPE_DONE, ByteArray(0), timeoutMs)
        finish()
    }

    private fun finish() {
        if (!completed.compareAndSet(false, true)) return
        val session = crypto ?: throw BtError.AuthFailed("Missing session key")
        link.completeAuthentication(session)
        BtLog.info("PIN/PSK 认证成功, initiator=$initiator")
        waiter.complete(BtResult.success(Unit))
    }

    private fun fail(error: BtError, notifyPeer: Boolean) {
        if (!completed.compareAndSet(false, true)) return
        BtLog.warn("认证失败: ${error.message}")
        // 本地判定失败（PSK 不一致、PROOF/ACK 不匹配、报文非法等）时尽快通知对端，
        // 避免对端一直等握手超时；对端通知本身导致的失败不再回发，防止乒乓。
        if (notifyPeer && !link.isClosed) {
            val reason = (error.message ?: error.toString()).take(120).toByteArray(Charsets.UTF_8)
            runCatching {
                link.sendAuthFrame(TYPE_FAIL, reason, minOf(config.ackTimeoutMs, 500L))
            }.onFailure { BtLog.warn("发送 AUTH_FAIL 失败: ${it.message}") }
        }
        link.failAuthentication(error)
        waiter.complete(BtResult.failure(error))
    }

    companion object {
        private const val NONCE_BYTES = 16
        private const val PROOF_BYTES = 32
        const val TYPE_HELLO = 118
        const val TYPE_PROOF = 119
        const val TYPE_ACK = 120
        const val TYPE_DONE = 121
        const val TYPE_FAIL = 122
    }
}
