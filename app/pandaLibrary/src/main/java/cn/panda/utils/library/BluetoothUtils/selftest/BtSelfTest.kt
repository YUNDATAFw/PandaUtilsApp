package cn.panda.utils.library.BluetoothUtils.selftest

import android.content.Context
import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.interceptor.BtAuthHandshake
import cn.panda.utils.library.BluetoothUtils.interceptor.BtCryptoInterceptor
import cn.panda.utils.library.BluetoothUtils.message.BtFrame
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtNetwork
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtTransport
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 单设备自检：在不需要第二台手机的情况下，验证平台权限/广播/扫描冒烟，
 * 并通过内存双端网络跑通 BluetoothUtils 的完整业务闭环。
 *
 * 返回格式化 JSON 字符串，便于调试页面直接展示与复制。
 * 应在后台线程调用（含多次阻塞等待）。
 */
object BtSelfTest {

    @JvmStatic
    fun run(context: Context): String {
        val app = context.applicationContext
        val started = System.currentTimeMillis()
        val cases = ArrayList<CaseResult>()

        val platformOk = runCase("permissions_check") {
            val required = BtPermissions.required(app)
            val missing = BtPermissions.missing(app)
            val enabled = BtPermissions.isBluetoothEnabled(app)
            val result = BtPermissions.check(app)
            if (result.isFailure) fail(result.error.toString())
            "bluetoothEnabled=$enabled, required=${required.size}, missing=${missing.size}"
        }.also { cases.add(it) }

        cases.add(runCase("gatt_server_advertise") {
            if (platformOk.status != "PASS") skip("前置权限/蓝牙检查未通过")
            val client = BluetoothClient.create(app)
            try {
                val result = client.startServer()
                if (result.isFailure) fail(result.error.toString())
                Thread.sleep(250L)
                "serverStarted=${client.isServerStarted}"
            } finally {
                client.close()
            }
        })

        cases.add(runCase("ble_scan_start") {
            if (platformOk.status != "PASS") skip("前置权限/蓝牙检查未通过")
            val client = BluetoothClient.create(app)
            try {
                val scanner = client.scanner()
                val result = scanner.start({}, {})
                if (result.isFailure) fail(result.error.toString())
                Thread.sleep(250L)
                scanner.stop()
                scanner.close()
                "scanner started and stopped"
            } finally {
                client.close()
            }
        })

        cases.add(runCase("loopback_bytes_text_json") {
            val rig = Rig(app)
            try {
                val serverMail = Mailbox()
                rig.server.addCallback(serverMail.callback)
                val bytes = byteArrayOf(0, 1, 2, 127, -1)
                checkOk(rig.client.send(bytes).awaitResult(1_500L).isSuccess, "bytes send failed")
                val m1 = serverMail.await(1_500L) ?: fail("bytes receive timeout")
                checkOk(m1.payload.contentEquals(bytes), "bytes mismatch")
                checkOk(m1.header("x-app") == "bt-selftest", "default header missing")

                checkOk(rig.client.sendString("你好 Panda").awaitResult(1_500L).isSuccess, "text send failed")
                val m2 = serverMail.await(1_500L) ?: fail("text receive timeout")
                checkOk(m2.asString() == "你好 Panda", "text mismatch")

                checkOk(rig.client.sendJson("""{"k":1}""").awaitResult(1_500L).isSuccess, "json send failed")
                val m3 = serverMail.await(1_500L) ?: fail("json receive timeout")
                checkOk(m3.asString() == """{"k":1}""", "json mismatch")
                "3/3 payloads + default header ok"
            } finally {
                rig.close()
            }
        })

        cases.add(runCase("request_reply") {
            val rig = Rig(app)
            try {
                rig.server.addCallback(object : BtCallback {
                    override fun onMessage(msg: BtMessage) {
                        rig.server.reply(msg, BtBody.text("pong:" + msg.asString()))
                    }
                })
                val result = rig.client.request(BtBody.text("ping"), timeoutMs = 1_500L)
                if (result.isFailure) fail(result.error.toString())
                val reply = result.getOrThrow().asString()
                checkOk(reply == "pong:ping", "unexpected reply: $reply")
                "reply=$reply"
            } finally {
                rig.close()
            }
        })

        cases.add(runCase("compression_round_trip") {
            val rig = Rig(app)
            try {
                val serverMail = Mailbox()
                rig.server.addCallback(serverMail.callback)
                var compressedFrames = 0
                rig.network.writeInterceptor = { frame, _ ->
                    val decoded = BtFrame.decode(frame)
                    if (decoded.type != BtFrame.Type.ACK &&
                        (decoded.flags and BtFrame.Flags.COMPRESSED) != 0
                    ) {
                        compressedFrames++
                    }
                    null
                }
                val text = "Panda Compression Test ".repeat(20)
                val request = BtSendRequest.Builder()
                    .body(BtBody.text(text))
                    .compress(CompressMode.ALWAYS)
                    .build()
                checkOk(rig.client.send(request).awaitResult(1_500L).isSuccess, "send failed")
                val received = serverMail.await(1_500L) ?: fail("receive timeout")
                checkOk(received.asString() == text, "decompressed mismatch")
                checkOk(compressedFrames > 0, "no compressed frame observed")
                "${text.length}B -> compressed frames=$compressedFrames"
            } finally {
                rig.close()
            }
        })

        cases.add(runCase("pin_auth_aes_gcm") {
            val rig = Rig(app, authMode = AuthMode.PIN, secret = "135790")
            try {
                val serverMail = Mailbox()
                rig.server.addCallback(serverMail.callback)
                rig.client.requireAuthentication()
                rig.server.requireAuthentication()
                val blocked = rig.client.sendString("before-auth").awaitResult(500L)
                checkOk(blocked.error is BtError.AuthFailed, "pre-auth send was not blocked")

                var encryptedFrames = 0
                rig.network.writeInterceptor = { frame, _ ->
                    val decoded = BtFrame.decode(frame)
                    if (decoded.type != BtFrame.Type.ACK &&
                        (decoded.flags and BtFrame.Flags.ENCRYPTED) != 0
                    ) {
                        encryptedFrames++
                    }
                    null
                }
                val initResult = AtomicReference<BtResult<Unit>>()
                val respResult = AtomicReference<BtResult<Unit>>()
                val t1 = Thread {
                    initResult.set(
                        BtAuthHandshake(rig.client, rig.clientConfig, "135790", true, 3_000L).execute()
                    )
                }
                val t2 = Thread {
                    respResult.set(
                        BtAuthHandshake(rig.server, rig.serverConfig, "135790", false, 3_000L).execute()
                    )
                }
                t1.start()
                t2.start()
                t1.join(5_000L)
                t2.join(5_000L)
                checkOk(initResult.get()?.isSuccess == true, "init auth failed: ${initResult.get()}")
                checkOk(respResult.get()?.isSuccess == true, "resp auth failed: ${respResult.get()}")

                val plain = "secret-你好"
                checkOk(rig.client.sendString(plain).awaitResult(1_500L).isSuccess, "encrypted send failed")
                val received = serverMail.await(1_500L) ?: fail("encrypted receive timeout")
                checkOk(received.asString() == plain,
                    "decrypted mismatch: len=${received.payload.size}, text=${received.asString().take(60)}")
                checkOk(encryptedFrames > 0, "no encrypted frame observed")
                "HMAC handshake + AES-GCM ok, encrypted frames=$encryptedFrames"
            } finally {
                rig.close()
            }
        })

        cases.add(runCase("file_transfer_sha256") {
            val srcDir = File(app.cacheDir, "bt-selftest-src").apply { mkdirs() }
            val dstDir = File(app.cacheDir, "bt-selftest-recv").apply { mkdirs() }
            val source = File(srcDir, "selftest.bin")
            val content = ByteArray(3_500) { (it * 31 + 7).toByte() }
            source.writeBytes(content)
            val target = File(dstDir, "selftest.bin")
            val part = File(dstDir, "selftest.bin.part")
            val rig = Rig(app)
            try {
                rig.server.setIncomingTransferHandler { File(dstDir, it.name) }
                val result = rig.client.sendFile(source).awaitResult(8_000L)
                if (result.isFailure) fail(result.error.toString())
                val info = result.getOrThrow()
                checkOk(target.readBytes().contentEquals(content), "file content mismatch")
                checkOk(info.sha256.length == 64, "invalid sha256 length")
                "size=${info.size}B, sha256=${info.sha256.take(16)}..."
            } finally {
                rig.close()
                source.delete()
                target.delete()
                part.delete()
            }
        })

        cases.add(runCase("error_injection_ack_timeout") {
            val rig = Rig(app)
            try {
                rig.network.deliverFrames = false
                val result = rig.client.sendString("blocked").awaitResult(2_000L)
                checkOk(result.error is BtError.Timeout || result.error is BtError.Io,
                    "expected Timeout/Io, got ${result.error}")
                rig.network.deliverFrames = true
                checkOk(rig.client.sendString("recovered").awaitResult(1_500L).isSuccess,
                    "queue did not recover")
                "timeout classified + queue recovered"
            } finally {
                rig.close()
            }
        })

        val pass = cases.count { it.status == "PASS" }
        val fail = cases.count { it.status == "FAIL" }
        val skip = cases.count { it.status == "SKIP" }

        val root = JSONObject()
        root.put("summary", JSONObject()
            .put("pass", pass)
            .put("fail", fail)
            .put("skip", skip)
            .put("total", cases.size)
            .put("durationMs", System.currentTimeMillis() - started))
        root.put("device", JSONObject()
            .put("model", android.os.Build.MODEL)
            .put("android", android.os.Build.VERSION.SDK_INT)
            .put("bluetoothEnabled", runCatching { BtPermissions.isBluetoothEnabled(app) }.getOrDefault(false)))
        val array = JSONArray()
        for (c in cases) {
            array.put(JSONObject()
                .put("name", c.name)
                .put("status", c.status)
                .put("ms", c.ms)
                .put("detail", c.detail))
        }
        root.put("cases", array)
        return root.toString(2)
    }

    // ------------------------------------------------------------ 用例辅助

    private data class CaseResult(val name: String, val status: String, val ms: Long, val detail: String)

    private class SkipException(message: String) : RuntimeException(message)

    private fun skip(reason: String): Nothing = throw SkipException(reason)

    private fun checkOk(condition: Boolean, message: String) {
        if (!condition) throw IllegalStateException(message)
    }

    private fun fail(message: String): Nothing = throw IllegalStateException(message)

    private fun runCase(name: String, block: () -> String): CaseResult {
        val start = System.currentTimeMillis()
        return try {
            CaseResult(name, "PASS", System.currentTimeMillis() - start, block())
        } catch (e: SkipException) {
            CaseResult(name, "SKIP", System.currentTimeMillis() - start, e.message ?: "skipped")
        } catch (t: Throwable) {
            val msg = t.message?.take(200) ?: t.javaClass.simpleName
            CaseResult(name, "FAIL", System.currentTimeMillis() - start, msg)
        }
    }

    private class Mailbox {
        private val queue = LinkedBlockingQueue<BtMessage>()
        val callback = object : BtCallback {
            override fun onMessage(msg: BtMessage) {
                // 认证握手控制帧不视为业务消息。
                if (msg.headers[BtCryptoInterceptor.AUTH_HEADER]?.firstOrNull() == "1") return
                try {
                    queue.put(msg)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }

        fun await(timeoutMs: Long): BtMessage? = queue.poll(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private class Rig(
        context: Context,
        authMode: AuthMode = AuthMode.NONE,
        secret: String? = null
    ) {
        val network = FakeBtNetwork().apply { mtu = 185 }
        val clientTransport = FakeBtTransport(BtRole.CLIENT, "02:00:00:00:00:01", network)
        val serverTransport = FakeBtTransport(BtRole.SERVER, "02:00:00:00:00:02", network)
        val clientConfig: BtConfig = builder(context, "selftest-client", authMode, secret)
        val serverConfig: BtConfig = builder(context, "selftest-server", authMode, secret)
        val client = BtLink(clientTransport, clientConfig)
        val server = BtLink(serverTransport, serverConfig)

        init {
            clientTransport.start()
            serverTransport.start()
        }

        fun close() {
            client.close()
            server.close()
            network.shutdown()
        }

        private fun builder(
            context: Context,
            deviceId: String,
            authMode: AuthMode,
            secret: String?
        ): BtConfig = BtConfig.Builder(context)
            .explicitDeviceId(deviceId)
            .requestMtu(185)
            .ackTimeoutMs(400L)
            .maxRetries(1)
            .authMode(authMode)
            .apply { if (secret != null) authSecret(secret) }
            .defaultHeader("x-app", "bt-selftest")
            .build()
    }
}
