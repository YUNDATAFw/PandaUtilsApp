package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.interceptor.BtAuthHandshake
import cn.panda.utils.library.BluetoothUtils.interceptor.BtCryptoInterceptor
import cn.panda.utils.library.BluetoothUtils.interceptor.BtInterceptor
import cn.panda.utils.library.BluetoothUtils.message.BtFrame
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest
import cn.panda.utils.library.BluetoothUtils.payload.BtTransferInfo
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtNetwork
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class BtAuthTransferTest {

    private fun config(
        deviceId: String,
        mtu: Int = 185,
        authMode: AuthMode = AuthMode.NONE,
        secret: String? = null
    ): BtConfig = BtConfig.Builder(null)
        .explicitDeviceId(deviceId)
        .requestMtu(mtu)
        .ackTimeoutMs(400L)
        .maxRetries(1)
        .authMode(authMode)
        .apply { if (secret != null) authSecret(secret) }
        .build()

    @Test
    fun aesGcmInterceptorEncryptsAndRestoresPayload() {
        val key = BtCryptoInterceptor.deriveSessionKey(
            "246810", ByteArray(16) { it.toByte() }, "device-A", "device-B"
        )
        val interceptor = BtCryptoInterceptor(key)
        val plain = " confidential payload 你好 ".toByteArray()
        val sendCtx = BtInterceptor.Context(
            direction = BtInterceptor.Context.Direction.SEND,
            stage = BtStage.SEND,
            msgId = 1,
            payload = plain,
            headers = LinkedHashMap(),
            flags = 0,
            peerDeviceId = "device-B"
        )
        val cipher = interceptor.onSend(sendCtx)
        assertFalse(cipher.contentEquals(plain))
        assertTrue((sendCtx.flags and BtFrame.Flags.ENCRYPTED) != 0)

        val recvCtx = BtInterceptor.Context(
            direction = BtInterceptor.Context.Direction.RECEIVE,
            stage = BtStage.RECEIVE,
            msgId = 1,
            payload = cipher,
            headers = LinkedHashMap(),
            flags = sendCtx.flags,
            peerDeviceId = "device-A"
        )
        val restored = interceptor.onReceive(recvCtx)
        assertArrayEquals(plain, restored)

        val wrongKey = BtCryptoInterceptor(
            BtCryptoInterceptor.deriveSessionKey("000000", ByteArray(16), "device-A", "device-B")
        )
        val tampered = cipher.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() }
        var threw = false
        try {
            wrongKey.onReceive(
                BtInterceptor.Context(
                    direction = BtInterceptor.Context.Direction.RECEIVE,
                    stage = BtStage.RECEIVE,
                    msgId = 1,
                    payload = tampered,
                    headers = LinkedHashMap(),
                    flags = sendCtx.flags,
                    peerDeviceId = "device-A"
                )
            )
        } catch (e: BtError.AuthFailed) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun pinHandshakeAuthenticatesBothSidesAndEncryptsBusinessData() {
        val network = FakeBtNetwork().apply { mtu = 185 }
        val clientTransport = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.CLIENT, "02:00:00:00:00:01", network)
        val serverTransport = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.SERVER, "02:00:00:00:00:02", network)
        val clientConfig = config("client-device-id", authMode = AuthMode.PIN, secret = "135790")
        val serverConfig = config("server-device-id", authMode = AuthMode.PIN, secret = "135790")
        val client = BtLink(clientTransport, clientConfig)
        val server = BtLink(serverTransport, serverConfig)
        client.requireAuthentication()
        server.requireAuthentication()
        clientTransport.start()
        serverTransport.start()

        assertEquals(
            true,
            client.sendString("before-auth").awaitResult(200).error is BtError.AuthFailed
        )

        val encryptedFrames = java.util.concurrent.atomic.AtomicInteger(0)
        network.writeInterceptor = { bytes, _ ->
            val frame = BtFrame.decode(bytes)
            if (frame.type != BtFrame.Type.ACK && (frame.flags and BtFrame.Flags.ENCRYPTED) != 0) {
                encryptedFrames.incrementAndGet()
            }
            null
        }

        val received = CountDownLatch(1)
        val payloadRef = AtomicReference<String>()
        server.addCallback(object : cn.panda.utils.library.BluetoothUtils.callback.BtCallback {
            override fun onMessage(msg: cn.panda.utils.library.BluetoothUtils.callback.BtMessage) {
                payloadRef.set(String(msg.payload, Charsets.UTF_8))
                received.countDown()
            }
        })

        val initResult = AtomicReference<cn.panda.utils.library.BluetoothUtils.model.BtResult<Unit>>()
        val respResult = AtomicReference<cn.panda.utils.library.BluetoothUtils.model.BtResult<Unit>>()
        val t1 = Thread {
            initResult.set(
                BtAuthHandshake(client, clientConfig, "135790", true, 3_000).execute()
            )
        }
        val t2 = Thread {
            respResult.set(
                BtAuthHandshake(server, serverConfig, "135790", false, 3_000).execute()
            )
        }
        t1.start()
        t2.start()
        t1.join(5_000)
        t2.join(5_000)

        assertTrue("init=${initResult.get()}", initResult.get()?.isSuccess == true)
        assertTrue("resp=${respResult.get()}", respResult.get()?.isSuccess == true)
        assertTrue(client.sendString("top-secret").awaitResult(1_000).isSuccess)
        assertTrue(received.await(2, TimeUnit.SECONDS))
        assertEquals("top-secret", payloadRef.get())
        assertTrue(encryptedFrames.get() >= 1)
        client.close()
        server.close()
        network.shutdown()
    }

    @Test
    fun pinHandshakeRejectsWrongSecret() {
        val network = FakeBtNetwork().apply { mtu = 185 }
        val ct = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.CLIENT, "02:00:00:00:00:01", network)
        val st = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.SERVER, "02:00:00:00:00:02", network)
        val cc = config("client-device-id", authMode = AuthMode.PRE_SHARED_KEY, secret = "111111")
        val sc = config("server-device-id", authMode = AuthMode.PRE_SHARED_KEY, secret = "999999")
        val client = BtLink(ct, cc)
        val server = BtLink(st, sc)
        client.requireAuthentication()
        server.requireAuthentication()
        ct.start()
        st.start()
        val initResult = AtomicReference<cn.panda.utils.library.BluetoothUtils.model.BtResult<Unit>>()
        val respResult = AtomicReference<cn.panda.utils.library.BluetoothUtils.model.BtResult<Unit>>()
        val startedAt = System.currentTimeMillis()
        // 故意给很长的握手超时：验证 PSK 不一致时双方靠 AUTH_FAIL 快速失败，而不是等超时。
        val t1 = Thread { initResult.set(BtAuthHandshake(client, cc, "111111", true, 5_000).execute()) }
        val t2 = Thread { respResult.set(BtAuthHandshake(server, sc, "999999", false, 5_000).execute()) }
        t1.start()
        t2.start()
        t1.join(4_000)
        t2.join(4_000)
        val elapsed = System.currentTimeMillis() - startedAt
        assertFalse("initiator still running", t1.isAlive)
        assertFalse("responder still running", t2.isAlive)
        assertTrue("elapsed should be fast, was ${elapsed}ms", elapsed < 2_000)
        assertEquals(true, initResult.get()?.error is BtError.AuthFailed)
        assertEquals(true, respResult.get()?.error is BtError.AuthFailed)
        assertTrue(respResult.get()?.error?.message?.contains("对端认证失败") == true)
        client.close()
        server.close()
        network.shutdown()
    }

    @Test
    fun authTimeoutFailsLinkInsteadOfLeavingItHanging() {
        val network = FakeBtNetwork().apply {
            mtu = 185
            deliverFrames = false
        }
        val ct = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.CLIENT, "02:00:00:00:00:01", network)
        val st = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.SERVER, "02:00:00:00:00:02", network)
        val cc = config("client-device-id", authMode = AuthMode.PRE_SHARED_KEY, secret = "111111")
        val client = BtLink(ct, cc)
        client.requireAuthentication()
        ct.start()
        st.start()
        val result = BtAuthHandshake(client, cc, "111111", true, 300).execute()
        assertEquals(true, result.error is BtError.Timeout)
        assertTrue("link should be terminal", client.currentState is cn.panda.utils.library.BluetoothUtils.model.LinkState.Failed ||
            client.currentState is cn.panda.utils.library.BluetoothUtils.model.LinkState.Closed)
        assertTrue(client.isClosed)
        client.close()
        st.close()
        network.shutdown()
    }

    @Test
    fun fileTransferRoundTripValidatesSha256AndProgress() {
        val dir = Files.createTempDirectory("bt-transfer-test").toFile()
        val dir2 = Files.createTempDirectory("bt-transfer-recv").toFile()
        val source = File(dir, "hello.bin")
        val content = ByteArray(3_500) { (it * 31 + 7).toByte() }
        source.writeBytes(content)

        val network = FakeBtNetwork().apply { mtu = 185 }
        val ct = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.CLIENT, "02:00:00:00:00:01", network)
        val st = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.SERVER, "02:00:00:00:00:02", network)
        val client = BtLink(ct, config("sender-id", mtu = 185))
        val server = BtLink(st, config("receiver-id", mtu = 185))
        server.setIncomingTransferHandler { info: BtTransferInfo ->
            if (info.name == "hello.bin") File(dir2, info.name) else null
        }
        val progress = java.util.concurrent.atomic.AtomicInteger(0)
        server.setIncomingTransferProgressListener(
            object : cn.panda.utils.library.HttpUtils.response.ProgressListener {
                override fun onProgress(current: Long, total: Long, done: Boolean) {
                    progress.incrementAndGet()
                    assertEquals(content.size.toLong(), total)
                    if (done) assertEquals(content.size.toLong(), current)
                }
            }
        )
        ct.start()
        st.start()
        assertTrue(client.awaitReady(1_000).isSuccess)
        assertTrue(server.awaitReady(1_000).isSuccess)

        val transfer = client.sendFile(source)
        val result = transfer.awaitResult(6_000)
        assertTrue("result=$result", result.isSuccess)
        val info = result.getOrThrow()
        val received = File(dir2, "hello.bin")
        assertArrayEquals(content, received.readBytes())
        assertEquals(64, info.sha256.length)
        assertTrue(progress.get() >= 2)
        assertFalse(File(dir2, "hello.bin.part").exists())
        client.close()
        server.close()
        network.shutdown()
    }

    @Test
    fun fileTransferCancelCleansTempFileAndReportsCanceled() {
        val dir = Files.createTempDirectory("bt-cancel-src").toFile()
        val dir2 = Files.createTempDirectory("bt-cancel-recv").toFile()
        val source = File(dir, "cancel.bin")
        source.writeBytes(ByteArray(8_000) { it.toByte() })

        val network = FakeBtNetwork().apply { mtu = 185 }
        val ct = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.CLIENT, "02:00:00:00:00:01", network)
        val st = FakeBtTransport(cn.panda.utils.library.BluetoothUtils.model.BtRole.SERVER, "02:00:00:00:00:02", network)
        val client = BtLink(ct, config("sender-id"))
        val server = BtLink(st, config("receiver-id"))
        server.setIncomingTransferHandler { File(dir2, it.name) }
        // 阻断所有 ACK：发送端将超时取消，接收端 temp 文件需清理。
        network.writeInterceptor = { bytes, from ->
            val frame = BtFrame.decode(bytes)
            if (frame.type == BtFrame.Type.ACK) BtError.Io(BtStage.SEND, "ACK blocked") else null
        }
        ct.start()
        st.start()
        assertTrue(client.awaitReady(1_000).isSuccess)
        assertTrue(server.awaitReady(1_000).isSuccess)

        val transfer = client.sendFile(source)
        transfer.cancel()
        val result = transfer.awaitResult(500)
        assertTrue(result.isCanceled)
        // 等接收端处理完可能已到达的首块
        Thread.sleep(100)
        val part = File(dir2, "cancel.bin.part")
        assertFalse(part.exists())
        client.close()
        server.close()
        network.shutdown()
    }

    @Test
    fun shortDeviceIdIsDeterministicAndStable() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        assertEquals(6, cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(id).length)
        assertEquals(
            cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(id),
            cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(id)
        )
        assertNotEquals(
            cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(id),
            cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex("abcdef01-2345-6789-abcd-ef0123456789")
        )
    }
}
