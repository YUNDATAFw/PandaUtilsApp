package cn.panda.utils.app

import android.content.Context
import android.os.Build
import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.interceptor.BtCryptoInterceptor
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 真实 BLE 双机握手与消息互发测试。
 *
 * 用法：两台设备打开本页，填入相同 PSK（留空则明文），先后点「开始双机测试」。
 * 两端各自 startServer() 广播并 start() 扫描，由 BluetoothClient 按短 ID 仲裁建立
 * 唯一 BtLink；填写 PSK 时库自动完成 HMAC 双向认证与 AES-GCM 会话密钥安装。
 *
 * 必须在后台线程调用（含 awaitLink / awaitResult 等阻塞等待）。
 */
object BtDualDeviceTest {

    @JvmStatic
    fun run(
        context: Context,
        secret: String,
        onProgress: (String) -> Unit = {}
    ): String {
        val app = context.applicationContext
        val startedAt = System.currentTimeMillis()
        val useAuth = secret.isNotBlank()
        val authMode = if (useAuth) AuthMode.PRE_SHARED_KEY else AuthMode.NONE
        val localTag = "${Build.MODEL}-${UUID.randomUUID().toString().take(8)}"
        val cases = ArrayList<CaseResult>()
        val linkInfo = JSONObject()
        val discovered = AtomicInteger(0)
        val scanErrors = Collections.synchronizedList(mutableListOf<String>())

        var client: BluetoothClient? = null
        var scanner: BtScanner? = null
        var link: BtLink? = null

        try {
            onProgress("检查蓝牙权限…")
            val perm = runCase("permissions_check") {
                val check = BtPermissions.check(app)
                if (check.isFailure) fail(check.error.toString())
                "bluetoothEnabled=true, missing=${BtPermissions.missing(app).size}"
            }
            cases.add(perm)
            if (perm.status != "PASS") return buildResult(startedAt, app, authMode, linkInfo, cases)

            onProgress("启动 GATT Server 与广播…")
            client = BluetoothClient.create(app) {
                authMode(authMode)
                if (useAuth) authSecret(secret)
                requestMtu(185)
                ackTimeoutMs(3_000L)
                maxRetries(2)
                defaultHeader("x-app", "bt-dual-test")
                deviceNickname(localTag)
            }
            cases.add(runCase("gatt_server_advertise") {
                val r = client!!.startServer()
                if (r.isFailure) fail(r.error.toString())
                "deviceId=${client!!.deviceId.take(8)}, shortId=${cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(client!!.deviceId)}"
            })

            onProgress("启动扫描，等待对端（请在另一台设备同时点开始）…")
            scanner = client.scanner()
            cases.add(runCase("ble_scan_start") {
                val r = scanner!!.start(
                    onFound = { discovered.incrementAndGet() },
                    onError = { scanErrors.add(it.toString()) }
                )
                if (r.isFailure) fail(r.error.toString())
                "scanning, waiting for peer arbitration"
            })

            onProgress("等待仲裁建连 / MTU / CCCD / 认证（最长 25 秒）…")
            val linkResult: BtResult<BtLink> = client.awaitLink(25_000L)
            cases.add(runCase("link_arbitration_ready") {
                linkInfo.put("discovered", discovered.get())
                    .put("rawScans", scanner!!.rawScanCount)
                    .put("rawSample", scanner!!.rawScanSummary)
                    .put("scanErrors", JSONArray(scanErrors.toList()))
                client?.let { c ->
                    val s = c.serverStats()
                    linkInfo.put("server", JSONObject()
                        .put("open", s.open)
                        .put("serviceAdded", s.serviceAdded)
                        .put("advertising", s.advertising)
                        .put("connectionEvents", s.connectionEvents)
                        .put("connected", s.connectedCount)
                        .put("descriptorWriteRequests", s.descriptorWriteRequests)
                        .put("characteristicWriteRequests", s.characteristicWriteRequests)
                        .putOpt("lastError", s.lastError))
                }
                if (linkResult.isFailure) {
                    fail("awaitLink: ${linkResult.error}; discovered=${discovered.get()}, rawScans=${scanner!!.rawScanCount}, rawSample=${scanner!!.rawScanSummary}, scanErrors=$scanErrors")
                }
                val ready = linkResult.getOrThrow()
                link = ready
                val diag = ready.diagnostics()
                linkInfo.put("role", ready.localRole.name)
                    .put("peerAddress", ready.peerAddress)
                    .put("mtu", ready.mtu)
                    .put("deviceId", diag.deviceId)
                    .put("authMode", authMode.name)
                "role=${ready.localRole}, mtu=${ready.mtu}, discovered=${discovered.get()}, state=${diag.state}"
            })

            cases.add(runCase("psk_handshake") {
                if (!useAuth) skip("未填写 PSK，明文链路")
                if (link == null) fail("链路未就绪，无法确认认证")
                "HMAC 双向认证通过，AES-GCM 会话密钥已安装"
            })
            if (link == null) return buildResult(startedAt, app, authMode, linkInfo, cases)

            val active = link!!
            val mailbox = Mailbox()
            val recvDir = File(app.cacheDir, "bt-dual-recv").apply { mkdirs() }
            val srcDir = File(app.cacheDir, "bt-dual-src").apply { mkdirs() }
            val srcFile = File(srcDir, "dual-${localTag.replace(':', '_')}.bin")
            val content = ByteArray(1_024) { (it * 17 + 3).toByte() }
            srcFile.writeBytes(content)
            val targetFile = File(recvDir, srcFile.name)

            active.setIncomingTransferHandler { info -> File(recvDir, info.name) }
            active.addCallback(object : BtCallback {
                override fun onMessage(msg: BtMessage) {
                    if (msg.headers[BtCryptoInterceptor.AUTH_HEADER]?.firstOrNull() == "1") return
                    mailbox.offer(msg)
                    if (msg.asString().startsWith("REQ:")) {
                        active.reply(msg, BtBody.text("REP:" + msg.asString() + ":" + localTag))
                    }
                }
            })

            onProgress("双向互发文本 / JSON / 字节…")
            cases.add(runCase("bidirectional_text_json_bytes") {
                val hello = "HELLO:$localTag"
                val json = """{"from":"$localTag","ts":${System.currentTimeMillis()}}"""
                val raw = byteArrayOf(0, 1, 2, 127, -1)
                checkOk(active.sendString(hello).awaitResult(3_000L).isSuccess, "文本发送失败")
                checkOk(active.sendJson(json).awaitResult(3_000L).isSuccess, "JSON 发送失败")
                checkOk(active.send(raw).awaitResult(3_000L).isSuccess, "字节发送失败")
                val gotText = mailbox.awaitWhere(5_000L) { it.asString().startsWith("HELLO:") }
                    ?: fail("未收到对端文本")
                val gotJson = mailbox.awaitWhere(5_000L) { it.asString().startsWith("{\"from\":") }
                    ?: fail("未收到对端 JSON")
                val gotRaw = mailbox.awaitWhere(5_000L) { it.payload.contentEquals(raw) }
                    ?: fail("未收到对端字节")
                "tx=$hello; rx=${gotText.asString()}, json=${gotJson.asString().take(48)}…, bytes=5B"
            })

            onProgress("双向请求-应答…")
            cases.add(runCase("bidirectional_request_reply") {
                val result = active.request(BtBody.text("REQ:$localTag"), timeoutMs = 6_000L)
                if (result.isFailure) fail(result.error.toString())
                val reply = result.getOrThrow().asString()
                checkOk(reply.startsWith("REP:REQ:") && !reply.endsWith(":$localTag"),
                    "应答不符合预期: $reply")
                "reply=$reply"
            })

            onProgress("文件传输与 SHA-256 校验（由 Client 端发送，Server 端验证）…")
            cases.add(runCase("file_transfer_sha256") {
                // BtTransferSession 为单会话槽位：两端同时互发文件会撞 transferId，
                // 因此按仲裁角色单向发送，另一端校验落盘内容与 SHA-256。
                if (active.localRole == BtRole.CLIENT) {
                    val result = active.sendFile(srcFile).awaitResult(15_000L)
                    if (result.isFailure) fail(result.error.toString())
                    val info = result.getOrThrow()
                    "sent ${info.size}B, sha256=${info.sha256.take(16)}..."
                } else {
                    val deadline = System.currentTimeMillis() + 15_000L
                    while (System.currentTimeMillis() < deadline) {
                        if (targetFile.isFile && targetFile.length() == content.size.toLong() &&
                            runCatching { targetFile.readBytes().contentEquals(content) }.getOrDefault(false)
                        ) {
                            return@runCase "received ${content.size}B, content verified"
                        }
                        Thread.sleep(100L)
                    }
                    fail("等待对端文件超时")
                }
            })
        } finally {
            scanner?.close()
            client?.close()
        }
        return buildResult(startedAt, app, authMode, linkInfo, cases)
    }

    // ------------------------------------------------------------ 辅助

    private data class CaseResult(val name: String, val status: String, val ms: Long, val detail: String)

    private class SkipException(message: String) : RuntimeException(message)

    private fun skip(reason: String): Nothing = throw SkipException(reason)

    private fun fail(message: String): Nothing = throw IllegalStateException(message)

    private fun checkOk(condition: Boolean, message: String) {
        if (!condition) throw IllegalStateException(message)
    }

    private fun runCase(name: String, block: () -> String): CaseResult {
        val start = System.currentTimeMillis()
        return try {
            CaseResult(name, "PASS", System.currentTimeMillis() - start, block())
        } catch (e: SkipException) {
            CaseResult(name, "SKIP", System.currentTimeMillis() - start, e.message ?: "skipped")
        } catch (t: Throwable) {
            CaseResult(name, "FAIL", System.currentTimeMillis() - start,
                t.message?.take(200) ?: t.javaClass.simpleName)
        }
    }

    private class Mailbox {
        private val lock = java.lang.Object()
        private val messages = CopyOnWriteArrayList<BtMessage>()

        fun offer(msg: BtMessage) {
            synchronized(lock) {
                messages.add(msg)
                lock.notifyAll()
            }
        }

        fun awaitWhere(timeoutMs: Long, predicate: (BtMessage) -> Boolean): BtMessage? {
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(lock) {
                while (true) {
                    val match = messages.firstOrNull(predicate)
                    if (match != null) return match
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0L) return null
                    lock.wait(remaining)
                }
            }
        }
    }

    private fun buildResult(
        startedAt: Long,
        context: Context,
        authMode: AuthMode,
        linkInfo: JSONObject,
        cases: List<CaseResult>
    ): String {
        val root = JSONObject()
        root.put("summary", JSONObject()
            .put("pass", cases.count { it.status == "PASS" })
            .put("fail", cases.count { it.status == "FAIL" })
            .put("skip", cases.count { it.status == "SKIP" })
            .put("total", cases.size)
            .put("durationMs", System.currentTimeMillis() - startedAt))
        root.put("device", JSONObject()
            .put("model", Build.MODEL)
            .put("android", Build.VERSION.SDK_INT)
            .put("bluetoothEnabled", runCatching { BtPermissions.isBluetoothEnabled(context) }.getOrDefault(false)))
        root.put("link", linkInfo.putOpt("authMode", authMode.name))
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
}
