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
import cn.panda.utils.library.BluetoothUtils.scan.ScanFilter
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
 * 用法：两台设备打开本页，填入相同 PSK（或选择相同认证模式），先后点「开始双机测试」。
 * 两端各自 startServer() 广播 + start() 扫描，由 BluetoothClient 按短 ID 仲裁建立
 * 唯一 BtLink；填写 PSK 时库自动完成 HMAC 双向认证 + AES-GCM 会话密钥安装。
 *
 * 必须后台线程调用（有 awaitLink / awaitResult 等阻塞等待）。
 */
object BtDualDeviceTest {

    private const val TAG = "BtDualTest"
    private const val MAX_FILE_SIZE_BYTES = 8 * 1024 * 1024

    /** 可编辑的双机测试参数；默认值保持原测试行为。 */
    data class Options @JvmOverloads constructor(
        val secret: String = "",
        val authMode: AuthMode = if (secret.isNotBlank()) AuthMode.PRE_SHARED_KEY else AuthMode.NONE,
        val requestMtu: Int = 185,
        val ackTimeoutMs: Long = 3_000L,
        val maxRetries: Int = 2,
        val headerName: String = "x-app",
        val headerValue: String = "bt-dual-test",
        /** 留空则使用 MODEL-随机短 ID。支持 {tag} 占位符。 */
        val nickname: String = "",
        val awaitLinkTimeoutMs: Long = 25_000L,
        val sendTimeoutMs: Long = 3_000L,
        val messageWaitTimeoutMs: Long = 5_000L,
        val requestTimeoutMs: Long = 6_000L,
        val fileTimeoutMs: Long = 15_000L,
        /** 文本模板，支持 {tag} / {ts} 占位符。 */
        val textTemplate: String = "HELLO:{tag}",
        /** JSON 模板，支持 {tag} / {ts} 占位符。 */
        val jsonTemplate: String = "{\"from\":\"{tag}\",\"ts\":{ts}}",
        /** 原始字节 Hex 字符串。 */
        val rawBytesHex: String = "0001027fff",
        val requestPrefix: String = "REQ:",
        val replyPrefix: String = "REP:",
        val fileSizeBytes: Int = 1024,
        /** 扫描过滤：Service UUID（留空使用默认 GATT Service UUID）。 */
        val scanServiceUuid: String? = null,
        /** 扫描过滤：AppId（留空使用默认 0x5041）。 */
        val scanAppId: Int? = null,
        val minRssi: Int = -100
    )

    @JvmStatic
    @JvmOverloads
    fun run(
        context: Context,
        secret: String,
        onProgress: (String) -> Unit = {}
    ): String = run(context, Options(secret = secret), onProgress)

    @JvmStatic
    @JvmOverloads
    fun run(
        context: Context,
        options: Options,
        onProgress: (String) -> Unit = {}
    ): String {
        val app = context.applicationContext
        val startedAt = System.currentTimeMillis()
        val authMode = options.authMode
        val useAuth = authMode != AuthMode.NONE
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

        fun render(template: String): String = template
            .replace("{tag}", localTag)
            .replace("{ts}", System.currentTimeMillis().toString())

        fun matchPrefix(template: String): String {
            val placeholders = listOf(template.indexOf("{tag}"), template.indexOf("{ts}"))
                .filter { it >= 0 }
            return if (placeholders.isEmpty()) template else template.substring(0, placeholders.min())
        }

        val rawBytesResult = runCatching { parseHex(options.rawBytesHex) }
        val rawBytes = rawBytesResult.getOrNull() ?: byteArrayOf(0, 1, 2, 127, -1)
        val rawBytesError = rawBytesResult.exceptionOrNull()
        val textOut = render(options.textTemplate)
        val jsonOut = render(options.jsonTemplate)
        val textPrefix = matchPrefix(options.textTemplate)
        val jsonPrefix = matchPrefix(options.jsonTemplate)
        val requestOut = options.requestPrefix + localTag
        val fileSize = options.fileSizeBytes.coerceIn(1, MAX_FILE_SIZE_BYTES)

        var client: BluetoothClient? = null
        var scanner: BtScanner? = null
        var link: BtLink? = null

        try {
            log(
                "开始双机测试 localTag=$localTag model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} " +
                    "authMode=$authMode mtu=${options.requestMtu} awaitLink=${options.awaitLinkTimeoutMs}ms"
            )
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
                if (options.secret.isNotBlank()) authSecret(options.secret)
                requestMtu(options.requestMtu)
                ackTimeoutMs(options.ackTimeoutMs)
                maxRetries(options.maxRetries)
                if (options.headerName.isNotBlank()) {
                    defaultHeader(options.headerName, options.headerValue)
                }
                val nickname = options.nickname.takeIf { it.isNotBlank() }
                    ?.replace("{tag}", localTag)
                    ?: localTag
                deviceNickname(nickname)
            }
            cases.add(runCase("gatt_server_advertise", ::log) {
                val r = client!!.startServer()
                if (r.isFailure) fail(r.error.toString())
                val shortId = cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager.shortIdHex(client!!.deviceId)
                "deviceId=${client!!.deviceId.take(8)}..., shortId=$shortId"
            })

            log("启动扫描，等待对端（请在另一台设备同时点开始）...")
            val filterUuid = options.scanServiceUuid
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw ->
                    runCatching { UUID.fromString(raw) }.getOrElse {
                        log("扫描过滤 Service UUID 非法（$raw），已回退默认 UUID")
                        null
                    }
                }
            val scanFilter = ScanFilter(
                serviceUuid = filterUuid,
                appId = options.scanAppId,
                minRssi = options.minRssi
            )
            scanner = client.scanner(scanFilter)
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

            log("等待仲裁建连 / MTU / CCCD / 认证（最多 ${options.awaitLinkTimeoutMs}ms）...")
            val linkResult: BtResult<BtLink> = client.awaitLink(options.awaitLinkTimeoutMs)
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
                if (!useAuth) skip("认证模式 NONE，明文链路")
                if (link == null) fail("链路未就绪，无法确认认证")
                if (authMode != AuthMode.BONDING && options.secret.isBlank()) {
                    fail("认证模式 $authMode 需要共享密钥")
                }
                "认证模式 $authMode 握手通过"
            })
            if (link == null) return buildResult(startedAt, app, authMode, linkInfo, cases).also { logJson(it); log("测试结束（链路未建立）") }

            val active = link!!
            val mailbox = Mailbox()
            val recvDir = File(app.cacheDir, "bt-dual-recv").apply { mkdirs() }
            val srcDir = File(app.cacheDir, "bt-dual-src").apply { mkdirs() }
            val srcFile = File(srcDir, "dual-${localTag.replace(':', '_')}.bin")
            val content = ByteArray(fileSize) { (it * 17 + 3).toByte() }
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
                    if (msg.asString().startsWith(options.requestPrefix)) {
                        runCatching {
                            active.reply(
                                msg,
                                BtBody.text(options.replyPrefix + msg.asString() + ":" + localTag)
                            )
                        }.onFailure { log("回复失败: ${it.message}") }
                    }
                }

                override fun onError(error: BtError) {
                    log("链路错误: $error")
                }
            })

            log("双向互发文本 / JSON / 字节...")
            cases.add(runCase("bidirectional_text_json_bytes", ::log) {
                if (rawBytesError != null) fail("原始字节 Hex 非法：${rawBytesError.message}")
                val textSend = active.sendString(textOut).awaitResult(options.sendTimeoutMs)
                checkOk(textSend.isSuccess, "文本发送失败: ${textSend.error}")
                val jsonSend = active.sendJson(jsonOut).awaitResult(options.sendTimeoutMs)
                checkOk(jsonSend.isSuccess, "JSON 发送失败: ${jsonSend.error}")
                val bytesSend = active.send(rawBytes).awaitResult(options.sendTimeoutMs)
                checkOk(bytesSend.isSuccess, "字节发送失败: ${bytesSend.error}")
                val gotText = mailbox.awaitWhere(options.messageWaitTimeoutMs) {
                    val value = it.asString()
                    value == textOut || (textPrefix.isNotEmpty() && value.startsWith(textPrefix))
                } ?: fail("未收到对端文本")
                val gotJson = mailbox.awaitWhere(options.messageWaitTimeoutMs) {
                    val value = it.asString()
                    value == jsonOut || (jsonPrefix.isNotEmpty() && value.startsWith(jsonPrefix))
                } ?: fail("未收到对端 JSON")
                val gotRaw = mailbox.awaitWhere(options.messageWaitTimeoutMs) {
                    it.payload.contentEquals(rawBytes)
                } ?: fail("未收到对端字节")
                "tx=$textOut; rx=${gotText.asString()}, json=${gotJson.asString().take(48)}..., bytes=${rawBytes.size}B"
            })

            log("双向请求-应答...")
            cases.add(runCase("bidirectional_request_reply", ::log) {
                val result = active.request(BtBody.text(requestOut), timeoutMs = options.requestTimeoutMs)
                if (result.isFailure) fail(result.error.toString())
                val reply = result.getOrThrow().asString()
                val expectedPrefix = options.replyPrefix + options.requestPrefix
                checkOk(
                    reply.startsWith(expectedPrefix) && !reply.endsWith(":$localTag"),
                    "应答不符合预期: $reply"
                )
                "reply=$reply"
            })

            log("文件传输 + SHA-256 校验（由 Client 端发送，Server 端验证，${fileSize}B）...")
            cases.add(runCase("file_transfer_sha256", ::log) {
                // BtTransferSession 为单会话槽位：两端同时互发文件会在 transferId=1 冲突，
                // 因此按仲裁角色单向发送，另一端校验落盘内容与 SHA-256。
                if (active.localRole == BtRole.CLIENT) {
                    val result = active.sendFile(srcFile).awaitResult(options.fileTimeoutMs)
                    if (result.isFailure) fail(result.error.toString())
                    val info = result.getOrThrow()
                    "sent ${info.size}B, sha256=${info.sha256.take(16)}..."
                } else {
                    val deadline = System.currentTimeMillis() + options.fileTimeoutMs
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

    private fun parseHex(text: String): ByteArray {
        val normalized = text.trim()
        require(normalized.isNotEmpty()) { "Hex 不能为空" }
        require(normalized.length % 2 == 0) { "Hex 长度必须为偶数" }
        return ByteArray(normalized.length / 2) { index ->
            normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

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
