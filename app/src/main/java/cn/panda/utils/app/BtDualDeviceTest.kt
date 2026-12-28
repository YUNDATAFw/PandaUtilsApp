package cn.panda.utils.app

import android.content.Context
import android.os.Build
import android.util.Log
import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.interceptor.BtCryptoInterceptor
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 真实 BLE 双机握手与消息互发测试。
 *
 * 用法：两台设备打开本页，填入相同 PSK（留空则明文），先后点「开始双机测试」。
 * 两端各自 startServer() 广播 + start() 扫描，由 BluetoothClient 按短 ID 仲裁建立
 * 唯一 BtLink；填写 PSK 时库自动完成 HMAC 双向认证 + AES-GCM 会话密钥安装。
 *
 * 必须在后台线程调用（有 awaitLink / awaitResult 等阻塞等待）。
 */
object BtDualDeviceTest {

    private const val TAG = "BtDualTest"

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

        fun log(msg: String) {
            val line = "${ts()} $msg"
            safeLogI(line)
            runCatching { onProgress(line) }
        }

        fun logJson(json: String) {
            runCatching { File(app.cacheDir, "bt-dual-test-last.json").writeText(json) }
            safeLogI("RESULT_JSON_BEGIN")
            json.chunked(3500).forEachIndexed { index, chunk ->
                safeLogI("RESULT_JSON[$index]: $chunk")
            }
            safeLogI("RESULT_JSON_END")
        }

        var client: BluetoothClient? = null
        var scanner: BtScanner? = null
        var link: BtLink? = null

        try {
            log("开始双机测试 localTag=$localTag model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} authMode=$authMode")
            log("检查蓝牙权限...")
            val perm = runCase("permissions_check", ::log) {
                val check = BtPermissions.check(app)
                if (check.isFailure) fail(check.error.toString())
                "bluetoothEnabled=${BtPermissions.isBluetoothEnabled(app)}, missing=${BtPermissions.missing(app).size}"
            }
            cases.add(perm)
            if (perm.status != "PASS") return buildResult(startedAt, app, authMode, linkInfo, cases).also { logJson(it); log("测试结束（权限未通过）") }

            log("启动 GATT Server 与广播...")
            client = BluetoothClient.create(app) {
                authMode(authMode)
                if (useAuth) authSecret(secret)
                requestMtu(185)
                ackTimeoutMs(3_000L)
                maxRetries(2)
                defaultHeader("x-app", "bt-dual-test")
                deviceNickname(localTag)
            }
            cases.add(runCase("gatt_server_advertise", ::log) {
                val r = client!!.startServer()
                if (r.isFailure) fail(r.error.toString())
                val shortId = cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(client!!.deviceId)
                "deviceId=${client!!.deviceId.take(8)}..., shortId=$shortId"
            })

            log("启动扫描，等待对端（请在另一台设备同时点开始）...")
            scanner = client.scanner()
            cases.add(runCase("ble_scan_start", ::log) {
                val r = scanner!!.start(
                    onFound = { device ->
                        val n = discovered.incrementAndGet()
                        log("发现对端[$n]: name=${device.name} addr=${device.address} shortId=${device.shortDeviceId} rssi=${device.rssi}")
                    },
                    onError = { err ->
                        val msg = err.toString()
                        scanErrors.add(msg)
                        log("扫描错误: $msg")
                    }
                )
                if (r.isFailure) fail(r.error.toString())
                "scanning, waiting for peer arbitration"
            })

            log("等待仲裁建连 / MTU / CCCD / 认证（最多 25 秒）...")
            val linkResult: BtResult<BtLink> = client.awaitLink(25_000L)
            cases.add(runCase("link_arbitration_ready", ::log) {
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
                // 链路就绪后停止扫描：避免对端广播持续触发发现日志与额外功耗。
                runCatching { scanner?.close() }
                log("链路已就绪，停止扫描")
                val diag = ready.diagnostics()
                linkInfo.put("role", ready.localRole.name)
                    .put("peerAddress", ready.peerAddress)
                    .put("mtu", ready.mtu)
                    .put("deviceId", diag.deviceId)
                    .put("authMode", authMode.name)
                "role=${ready.localRole}, mtu=${ready.mtu}, discovered=${discovered.get()}, state=${diag.state}, peer=${ready.peerAddress}"
            })

            cases.add(runCase("psk_handshake", ::log) {
                if (!useAuth) skip("未填写 PSK，明文链路")
                if (link == null) fail("链路未就绪，无法确认认证")
                "HMAC 双向认证通过，AES-GCM 会话密钥已安装"
            })
            if (link == null) return buildResult(startedAt, app, authMode, linkInfo, cases).also { logJson(it); log("测试结束（链路未建立）") }

            val active = link!!
            val mailbox = Mailbox()
            val recvDir = File(app.cacheDir, "bt-dual-recv").apply { mkdirs() }
            val srcDir = File(app.cacheDir, "bt-dual-src").apply { mkdirs() }
            val srcFile = File(srcDir, "dual-${localTag.replace(':', '_')}.bin")
            val content = ByteArray(1_024) { (it * 17 + 3).toByte() }
            srcFile.writeBytes(content)
            // 接收端文件名由发送端决定（发送端 localTag），不能按本端 localTag 推算。
            val receivedFileRef = java.util.concurrent.atomic.AtomicReference<File?>(null)

            active.setIncomingTransferHandler { info ->
                File(recvDir, info.name).also { receivedFileRef.set(it) }
            }
            active.addCallback(object : BtCallback {
                override fun onStateChanged(state: LinkState) {
                    log("链路状态: $state")
                }

                override fun onMessage(msg: BtMessage) {
                    if (msg.headers[BtCryptoInterceptor.AUTH_HEADER]?.firstOrNull() == "1") return
                    val preview = msg.asString().take(80)
                    log("收到消息: type=${msg.type} msgId=${msg.msgId} bytes=${msg.payload.size} preview=$preview")
                    mailbox.offer(msg)
                    if (msg.asString().startsWith("REQ:")) {
                        runCatching { active.reply(msg, BtBody.text("REP:" + msg.asString() + ":" + localTag)) }
                            .onFailure { log("回复失败: ${it.message}") }
                    }
                }

                override fun onError(error: BtError) {
                    log("链路错误: $error")
                }
            })

            log("双向互发文本 / JSON / 字节...")
            cases.add(runCase("bidirectional_text_json_bytes", ::log) {
                val hello = "HELLO:$localTag"
                val json = """{"from":"$localTag","ts":${System.currentTimeMillis()}}"""
                val raw = byteArrayOf(0, 1, 2, 127, -1)
                val textSend = active.sendString(hello).awaitResult(3_000L)
                checkOk(textSend.isSuccess, "文本发送失败: ${textSend.error}")
                val jsonSend = active.sendJson(json).awaitResult(3_000L)
                checkOk(jsonSend.isSuccess, "JSON 发送失败: ${jsonSend.error}")
                val bytesSend = active.send(raw).awaitResult(3_000L)
                checkOk(bytesSend.isSuccess, "字节发送失败: ${bytesSend.error}")
                val gotText = mailbox.awaitWhere(5_000L) { it.asString().startsWith("HELLO:") }
                    ?: fail("未收到对端文本")
                val gotJson = mailbox.awaitWhere(5_000L) { it.asString().startsWith("{\"from\":") }
                    ?: fail("未收到对端 JSON")
                val gotRaw = mailbox.awaitWhere(5_000L) { it.payload.contentEquals(raw) }
                    ?: fail("未收到对端字节")
                "tx=$hello; rx=${gotText.asString()}, json=${gotJson.asString().take(48)}..., bytes=5B"
            })

            log("双向请求-应答...")
            cases.add(runCase("bidirectional_request_reply", ::log) {
                val result = active.request(BtBody.text("REQ:$localTag"), timeoutMs = 6_000L)
                if (result.isFailure) fail(result.error.toString())
                val reply = result.getOrThrow().asString()
                checkOk(reply.startsWith("REP:REQ:") && !reply.endsWith(":$localTag"),
                    "应答不符合预期: $reply")
                "reply=$reply"
            })

            log("文件传输 + SHA-256 校验（由 Client 端发送，Server 端验证）...")
            cases.add(runCase("file_transfer_sha256", ::log) {
                // BtTransferSession 为单会话槽位：两端同时互发文件会在 transferId=1 冲突，
                // 因此按仲裁角色单向发送，另一端校验落盘内容与 SHA-256。
                if (active.localRole == BtRole.CLIENT) {
                    val result = active.sendFile(srcFile).awaitResult(15_000L)
                    if (result.isFailure) fail(result.error.toString())
                    val info = result.getOrThrow()
                    "sent ${info.size}B, sha256=${info.sha256.take(16)}..."
                } else {
                    val deadline = System.currentTimeMillis() + 15_000L
                    while (System.currentTimeMillis() < deadline) {
                        val target = receivedFileRef.get()
                        if (target != null && target.isFile && target.length() == content.size.toLong() &&
                            runCatching { target.readBytes().contentEquals(content) }.getOrDefault(false)
                        ) {
                            return@runCase "received ${target.name} ${content.size}B, content verified"
                        }
                        Thread.sleep(100L)
                    }
                    val files = recvDir.listFiles()?.joinToString { "${it.name}:${it.length()}B" } ?: "none"
                    fail("等待对端文件超时 (handler=${receivedFileRef.get()?.name}, files=$files)")
                }
            })
        } catch (t: Throwable) {
            safeLogE("双机测试异常", t)
            runCatching { onProgress("${ts()} FATAL: ${t.javaClass.simpleName}: ${t.message}") }
        } finally {
            runCatching { scanner?.close() }.onFailure { safeLogW("close scanner failed", it) }
            runCatching { client?.close() }.onFailure { safeLogW("close client failed", it) }
        }
        return buildResult(startedAt, app, authMode, linkInfo, cases).also { logJson(it); safeLogI("测试完成") }
    }

    // ------------------------------------------------------------ 辅助

    private data class CaseResult(val name: String, val status: String, val ms: Long, val detail: String)

    private class SkipException(message: String) : RuntimeException(message)

    private fun skip(reason: String): Nothing = throw SkipException(reason)

    private fun fail(message: String): Nothing = throw IllegalStateException(message)

    private fun checkOk(condition: Boolean, message: String) {
        if (!condition) throw IllegalStateException(message)
    }

    private fun runCase(name: String, log: (String) -> Unit, block: () -> String): CaseResult {
        val start = System.currentTimeMillis()
        log("CASE $name ...")
        return try {
            val detail = block()
            val result = CaseResult(name, "PASS", System.currentTimeMillis() - start, detail)
            log("CASE $name PASS (${result.ms}ms): $detail")
            result
        } catch (e: SkipException) {
            val result = CaseResult(name, "SKIP", System.currentTimeMillis() - start, e.message ?: "skipped")
            log("CASE $name SKIP (${result.ms}ms): ${result.detail}")
            result
        } catch (t: Throwable) {
            val result = CaseResult(name, "FAIL", System.currentTimeMillis() - start,
                t.message?.take(300) ?: t.javaClass.simpleName)
            log("CASE $name FAIL (${result.ms}ms): ${result.detail}")
            result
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

    private fun ts(): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

    // JVM 单元测试环境未 mock android.util.Log，这里隔离 Log 调用避免影响纯逻辑测试。
    private fun safeLogI(msg: String) { runCatching { Log.i(TAG, msg) } }
    private fun safeLogW(msg: String, t: Throwable? = null) {
        runCatching { if (t == null) Log.w(TAG, msg) else Log.w(TAG, msg, t) }
    }
    private fun safeLogE(msg: String, t: Throwable) { runCatching { Log.e(TAG, msg, t) } }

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
