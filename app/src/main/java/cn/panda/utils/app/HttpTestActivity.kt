package cn.panda.utils.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.client.MemoryCookieJar
import cn.panda.utils.library.HttpUtils.download.DownloadConfig
import cn.panda.utils.library.HttpUtils.download.DownloadTask
import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogSink
import cn.panda.utils.library.HttpUtils.request.DownloadRequest
import cn.panda.utils.library.HttpUtils.request.RequestBuilder
import cn.panda.utils.library.HttpUtils.request.SseRequest
import cn.panda.utils.library.HttpUtils.request.WebSocketRequest
import cn.panda.utils.library.HttpUtils.response.HttpResponse
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import cn.panda.utils.library.HttpUtils.sse.SseClient
import cn.panda.utils.library.HttpUtils.sse.SseConfig
import cn.panda.utils.library.HttpUtils.websocket.WebSocketConfig
import cn.panda.utils.library.HttpUtils.websocket.WebSocketSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** HttpUtils 交互测试页：基础请求、上传、下载/Range、SSE/WebSocket、流式/取消、客户端配置。 */
class HttpTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme { HttpTestScreen() }
        }
    }
}

private val httpTabs = listOf("基础请求", "下载", "SSE / WebSocket", "流式 / 超时取消", "客户端配置")

private class HttpTestUiState {
    var status by mutableStateOf("就绪")
    var result by mutableStateOf("")
    var busy by mutableStateOf(false)

    var downloadStatus by mutableStateOf("就绪")
    var downloadResult by mutableStateOf("")
    var downloadProgress by mutableStateOf("")
    var downloadBusy by mutableStateOf(false)

    var sseLog by mutableStateOf("")
    var wsLog by mutableStateOf("")
    var streamLog by mutableStateOf("")
    var slowLog by mutableStateOf("")
    var logcatLog by mutableStateOf("")
    var clientSummary by mutableStateOf("")
}

private class HttpTestSession {
    val server = LocalHttpServer()
    var serverError: String? = null
    var client: HttpClient? = null
    var cookieJar: MemoryCookieJar? = null
    var clientSummary: String = ""

    var activeBasicCancel: (() -> Unit)? = null
    var activeSlowCancel: (() -> Unit)? = null
    var streamCancel: (() -> Unit)? = null
    var downloadTask: DownloadTask? = null
    var downloadRequest: DownloadRequest? = null
    var sseClient: SseClient? = null
    var sseRequest: SseRequest? = null
    var wsSession: WebSocketSession? = null
    var wsRequest: WebSocketRequest? = null

    private val logLock = Any()
    private val sseBuf = StringBuilder()
    private val wsBuf = StringBuilder()
    private val streamBuf = StringBuilder()
    private val slowBuf = StringBuilder()
    private val catBuf = StringBuilder()

    init {
        try {
            server.start()
        } catch (e: Throwable) {
            serverError = formatThrowable(e)
        }
        val jar = MemoryCookieJar()
        cookieJar = jar
        client = HttpClient.create {
            connectTimeout(10)
            readTimeout(10)
            writeTimeout(10)
            maxRequests(64)
            maxRequestsPerHost(5)
            cookieJar(jar)
        }
        clientSummary = "默认客户端：connect/read/write=10s，callTimeout=0，followRedirects=true，cookieJar=true，maxRequests=64/5"
    }

    fun ensureClient(): HttpClient = client ?: HttpClient.create().also { client = it }

    fun baseUrl(path: String): String {
        val normalized = if (path.startsWith("/")) path else "/$path"
        val base = server.baseUrl.ifBlank { "http://127.0.0.1:0" }
        return base + normalized
    }

    private fun append(buf: StringBuilder, line: String) {
        if (buf.isNotEmpty()) buf.append('\n')
        buf.append(line)
        if (buf.length > 24_000) buf.delete(0, buf.length - 24_000)
    }

    fun appendSse(line: String): String = synchronized(logLock) { append(sseBuf, line); sseBuf.toString() }
    fun sseText(): String = synchronized(logLock) { sseBuf.toString() }
    fun appendWs(line: String): String = synchronized(logLock) { append(wsBuf, line); wsBuf.toString() }
    fun wsText(): String = synchronized(logLock) { wsBuf.toString() }
    fun appendStream(line: String): String = synchronized(logLock) { append(streamBuf, line); streamBuf.toString() }
    fun appendSlow(line: String): String = synchronized(logLock) { append(slowBuf, line); slowBuf.toString() }
    fun appendCat(line: String): String = synchronized(logLock) { append(catBuf, line); catBuf.toString() }
    fun clearCat(): String = synchronized(logLock) { catBuf.setLength(0); "" }
}

private fun postUi(scope: CoroutineScope, block: () -> Unit) {
    scope.launch(Dispatchers.Main.immediate) { block() }
}

private fun traceTime(): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

private class RequestTrace(
    private val scope: CoroutineScope,
    private val onText: (String) -> Unit,
    private val onFinished: () -> Unit
) {
    private val lock = Any()
    private val sb = StringBuilder()

    fun emit(line: String) {
        val snapshot = synchronized(lock) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append('[').append(traceTime()).append("] ").append(line)
            if (sb.length > 32_000) sb.delete(0, sb.length - 32_000)
            sb.toString()
        }
        postUi(scope) { onText(snapshot) }
    }

    fun finish() {
        emit("onComplete")
        postUi(scope) { onFinished() }
    }
}

private fun formatHttpResponse(resp: HttpResponse): String {
    val body = resp.string ?: ""
    val preview = if (body.length > 4000) {
        body.take(4000) + "\n...[已截断，共 ${body.length} 字符]"
    } else {
        body
    }
    return buildString {
        appendLine(
            "onResponse: HTTP ${resp.code} ${resp.message} isSuccessful=${resp.isSuccessful} elapsed=${resp.elapsedMs}ms"
        )
        appendLine("contentType=${resp.contentType} bodyBytes=${resp.bytes?.size ?: 0} errorBody=${resp.errorBody?.length ?: 0}")
        resp.headers.forEach { (name, values) ->
            appendLine("$name: ${values.joinToString(", ")}")
        }
        append("body:\n").append(preview.ifEmpty { "(empty)" })
    }
}

private fun parseQueryText(text: String): List<Pair<String, String>> {
    val result = mutableListOf<Pair<String, String>>()
    text.split('&', '\n').forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach
        val index = line.indexOf('=')
        if (index >= 0) {
            result += line.substring(0, index).trim() to line.substring(index + 1).trim()
        } else {
            result += line to ""
        }
    }
    return result
}

private fun parseKeyValueLines(text: String, delimiter: Char): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    text.lines().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val index = line.indexOf(delimiter)
        if (index > 0) {
            result[line.substring(0, index).trim()] = line.substring(index + 1).trim()
        }
    }
    return result
}

private fun parseSuccessCodes(text: String): List<Int> =
    text.split(',', ' ', '\n').mapNotNull { it.trim().toIntOrNull() }

private fun <T : RequestBuilder<T>> T.track(trace: RequestTrace): T {
    onStart { trace.emit("onStart") }
    onResponse { resp -> trace.emit(formatHttpResponse(resp)) }
    onSuccess { code, body -> trace.emit("onSuccess code=$code bodyChars=${body.length}") }
    onFailure { code, message -> trace.emit("onFailure code=$code message=$message") }
    onCancel { trace.emit("onCancel") }
    onComplete { trace.finish() }
    return this
}

private fun <T : RequestBuilder<T>> T.applyRequestOptions(
    queries: List<Pair<String, String>>,
    headers: Map<String, String>,
    callTimeoutSeconds: Long,
    closeConnection: Boolean,
    strictSuccess: Boolean,
    successCodes: List<Int>,
    trace: RequestTrace
): T {
    queries.forEach { (key, value) -> query(key, value) }
    headers.forEach { (key, value) -> addHeader(key, value) }
    if (callTimeoutSeconds > 0L) callTimeout(callTimeoutSeconds)
    if (closeConnection) closeConnection(true)
    if (strictSuccess) strictSuccess()
    if (successCodes.isNotEmpty()) successCodes(*successCodes.toIntArray())
    return track(trace)
}

private data class BasicRequestParams(
    val method: String,
    val url: String,
    val queryText: String,
    val headersText: String,
    val bodyMode: String,
    val jsonText: String,
    val formText: String,
    val uploadField: String,
    val uploadFilePath: String,
    val callTimeoutSeconds: Long,
    val closeConnection: Boolean,
    val strictSuccess: Boolean,
    val successCodesText: String
)

private fun HttpTestSession.startBasicRequest(
    params: BasicRequestParams,
    ui: HttpTestUiState,
    scope: CoroutineScope
) {
    val http = ensureClient()
    ui.result = ""
    ui.status = "请求中…"
    ui.busy = true
    val trace = RequestTrace(
        scope = scope,
        onText = { ui.result = it },
        onFinished = {
            ui.busy = false
            ui.status = "请求完成"
            activeBasicCancel = null
        }
    )
    val queries = parseQueryText(params.queryText)
    val headers = parseKeyValueLines(params.headersText, ':')
    val codes = parseSuccessCodes(params.successCodesText)
    val url = params.url.trim()
    if (url.isEmpty()) {
        trace.emit("启动失败：URL 不能为空")
        trace.finish()
        return
    }
    fun <T : RequestBuilder<T>> configure(builder: T): T =
        builder.applyRequestOptions(
            queries = queries,
            headers = headers,
            callTimeoutSeconds = params.callTimeoutSeconds,
            closeConnection = params.closeConnection,
            strictSuccess = params.strictSuccess,
            successCodes = codes,
            trace = trace
        )

    try {
        when (params.method) {
            "GET" -> {
                val builder = configure(http.get(url))
                activeBasicCancel = { builder.cancel() }
                builder.execute()
            }
            "HEAD" -> {
                val builder = configure(http.head(url))
                activeBasicCancel = { builder.cancel() }
                builder.execute()
            }
            "OPTIONS" -> {
                val builder = configure(http.options(url))
                activeBasicCancel = { builder.cancel() }
                builder.execute()
            }
            "POST" -> {
                val builder = http.post(url)
                when (params.bodyMode) {
                    "JSON" -> builder.json(params.jsonText)
                    "FORM" -> {
                        val fields = parseKeyValueLines(params.formText, '=')
                        fields.forEach { (key, value) -> builder.field(key, value) }
                    }
                    "FILE" -> {
                        val file = File(params.uploadFilePath)
                        if (!file.exists()) error("上传文件不存在：${file.absolutePath}")
                        val listener = ProgressListener.create { current, total, done ->
                            trace.emit("uploadProgress: $current / ${if (total > 0) total else "?"} done=$done")
                        }
                        parseKeyValueLines(params.formText, '=').forEach { (key, value) -> builder.field(key, value) }
                        builder.fileWithProgress(params.uploadField.ifBlank { "file" }, file, listener)
                    }
                    else -> Unit
                }
                val configured = configure(builder)
                activeBasicCancel = { configured.cancel() }
                configured.execute()
            }
            "PUT" -> {
                val builder = http.put(url)
                when (params.bodyMode) {
                    "JSON" -> builder.json(params.jsonText)
                    "FORM" -> {
                        val fields = parseKeyValueLines(params.formText, '=')
                        fields.forEach { (key, value) -> builder.field(key, value) }
                    }
                    "FILE" -> error("PUT 构建器不支持 multipart 文件上传，请用 POST/PATCH")
                    else -> Unit
                }
                val configured = configure(builder)
                activeBasicCancel = { configured.cancel() }
                configured.execute()
            }
            "PATCH" -> {
                val builder = http.patch(url)
                when (params.bodyMode) {
                    "JSON" -> builder.json(params.jsonText)
                    "FORM" -> {
                        val fields = parseKeyValueLines(params.formText, '=')
                        fields.forEach { (key, value) -> builder.field(key, value) }
                    }
                    "FILE" -> {
                        val file = File(params.uploadFilePath)
                        if (!file.exists()) error("上传文件不存在：${file.absolutePath}")
                        val listener = ProgressListener.create { current, total, done ->
                            trace.emit("uploadProgress: $current / ${if (total > 0) total else "?"} done=$done")
                        }
                        builder.fileWithProgress(params.uploadField.ifBlank { "file" }, file, listener)
                    }
                    else -> Unit
                }
                val configured = configure(builder)
                activeBasicCancel = { configured.cancel() }
                configured.execute()
            }
            "DELETE" -> {
                val builder = http.delete(url)
                when (params.bodyMode) {
                    "JSON" -> builder.json(params.jsonText)
                    "FORM" -> builder.json(JSONObject(parseKeyValueLines(params.formText, '=')).toString())
                    "FILE" -> error("DELETE 构建器不支持 multipart 文件上传")
                    else -> Unit
                }
                val configured = configure(builder)
                activeBasicCancel = { configured.cancel() }
                configured.execute()
            }
            else -> error("不支持的方法：${params.method}")
        }
    } catch (e: Throwable) {
        activeBasicCancel = null
        trace.emit("启动失败：${formatThrowable(e)}")
        trace.finish()
    }
}

private fun Context.uploadTestFile(size: Int): File {
    require(size in 1..(16 * 1024 * 1024)) { "上传文件大小需在 1~16MB 之间" }
    val file = File(cacheDir, "http-upload/upload-test.bin")
    file.parentFile?.mkdirs()
    file.writeBytes(ByteArray(size) { index -> ((index * 13 + 7) % 251).toByte() })
    return file
}

private fun md5Hex(file: File): String {
    val digest = MessageDigest.getInstance("MD5")
    file.inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

@Composable
private fun ToggleButton(label: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SecondaryButton(
        text = "$label=${if (value) "true" else "false"}",
        onClick = { onChange(!value) },
        enabled = enabled
    )
}

@Composable
private fun HttpTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { HttpTestSession() }
    val ui = remember { HttpTestUiState().also { it.clientSummary = session.clientSummary } }
    var tab by remember { mutableStateOf(0) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { session.activeBasicCancel?.invoke() }
            runCatching { session.activeSlowCancel?.invoke() }
            runCatching { session.streamCancel?.invoke() }
            runCatching { session.downloadTask?.cancel() }
            runCatching { session.downloadTask?.shutdown() }
            runCatching { session.downloadRequest?.cancel() }
            runCatching { session.sseClient?.close() }
            runCatching { session.sseRequest?.cancel() }
            runCatching { session.wsSession?.shutdown() }
            runCatching { session.wsRequest?.cancel() }
            runCatching { session.client?.shutdown() }
            runCatching { session.server.stop() }
        }
    }

    TestScaffold(
        title = "HTTP / 网络测试",
        tabs = httpTabs,
        selectedTab = tab,
        onTabSelected = { if (tab != it) tab = it }
    ) {
        StatusPanel(
            status = ui.status,
            resultText = ui.result,
            busy = ui.busy,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        ScrollableContent {
            when (tab) {
                0 -> HttpBasicTab(context, session, ui, scope)
                1 -> HttpDownloadTab(context, session, ui, scope)
                2 -> HttpSseWsTab(session, ui, scope)
                3 -> HttpStreamSlowTab(session, ui, scope)
                4 -> HttpClientConfigTab(session, ui, scope)
            }
        }
    }
}

@Composable
private fun HttpBasicTab(
    context: Context,
    session: HttpTestSession,
    ui: HttpTestUiState,
    scope: CoroutineScope
) {
    var method by remember { mutableStateOf("GET") }
    var url by remember { mutableStateOf(session.baseUrl("/echo?hello=world")) }
    var queryText by remember { mutableStateOf("from=panda&count=1") }
    var headersText by remember { mutableStateOf("X-Demo: panda") }
    var bodyMode by remember { mutableStateOf("NONE") }
    var jsonText by remember { mutableStateOf("{\n  \"name\": \"panda\",\n  \"age\": 3\n}") }
    var formText by remember { mutableStateOf("name=panda\nrole=admin") }
    var uploadField by remember { mutableStateOf("file") }
    var uploadFilePath by remember { mutableStateOf(File(context.cacheDir, "http-upload/upload-test.bin").absolutePath) }
    var uploadSizeText by remember { mutableStateOf("8192") }
    var callTimeoutSeconds by remember { mutableStateOf("0") }
    var closeConnection by remember { mutableStateOf(false) }
    var strictSuccess by remember { mutableStateOf(false) }
    var successCodesText by remember { mutableStateOf("") }

    fun launchRequest() {
        if (ui.busy) return
        val timeout = callTimeoutSeconds.trim().toLongOrNull() ?: 0L
        val params = BasicRequestParams(
            method = method,
            url = url,
            queryText = queryText,
            headersText = headersText,
            bodyMode = bodyMode,
            jsonText = jsonText,
            formText = formText,
            uploadField = uploadField,
            uploadFilePath = uploadFilePath,
            callTimeoutSeconds = timeout,
            closeConnection = closeConnection,
            strictSuccess = strictSuccess,
            successCodesText = successCodesText
        )
        if (params.method in listOf("POST", "PATCH") && params.bodyMode == "FILE") {
            ui.busy = true
            ui.status = "准备上传文件…"
            ui.result = ""
            val size = uploadSizeText.trim().toIntOrNull()
            scope.launch(Dispatchers.IO) {
                try {
                    requireNotNull(size) { "上传文件大小必须是整数" }
                    val file = context.uploadTestFile(size)
                    postUi(scope) {
                        uploadFilePath = file.absolutePath
                        val updated = params.copy(uploadFilePath = file.absolutePath)
                        session.startBasicRequest(updated, ui, scope)
                    }
                } catch (e: Throwable) {
                    postUi(scope) {
                        ui.busy = false
                        ui.status = "准备上传文件失败"
                        ui.result = formatThrowable(e)
                    }
                }
            }
        } else {
            session.startBasicRequest(params, ui, scope)
        }
    }

    SectionCard("本地回环 HTTP 服务") {
        if (session.serverError != null) {
            Text("启动失败：${session.serverError}", color = MaterialTheme.colorScheme.error)
        } else {
            Text(
                "地址：${session.server.baseUrl}（仅 127.0.0.1，随机端口，跟随页面关闭）",
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            "路径：/echo（任意方法回显）、/download（Range/HEAD）、/stream（chunked）、/sse、/slow、/redirect、/status、/cookie/set",
            style = MaterialTheme.typography.bodySmall
        )
        ActionRow {
            SecondaryButton("填入本地 GET", {
                method = "GET"
                url = session.baseUrl("/echo?hello=world")
                bodyMode = "NONE"
            })
            SecondaryButton("填入本地 POST JSON", {
                method = "POST"
                url = session.baseUrl("/echo")
                bodyMode = "JSON"
            })
            SecondaryButton("填入本地上传", {
                method = "POST"
                url = session.baseUrl("/upload")
                bodyMode = "FILE"
            })
        }
        ActionRow {
            SecondaryButton("404 错误体", {
                method = "GET"
                url = session.baseUrl("/status?code=404&body=not-found-demo")
                bodyMode = "NONE"
            })
            SecondaryButton("302 重定向", {
                method = "GET"
                url = session.baseUrl("/redirect?code=302&to=/echo")
                bodyMode = "NONE"
            })
            SecondaryButton("慢响应 3s", {
                method = "GET"
                url = session.baseUrl("/slow?ms=3000")
                bodyMode = "NONE"
            })
        }
    }

    SectionCard("请求参数") {
        LabeledField(url, { url = it }, "URL（可编辑任意 http/https 地址）", singleLine = false, maxLines = 3)
        Text("方法：$method    请求体：${if (bodyMode == "NONE") "无" else bodyMode}", style = MaterialTheme.typography.bodySmall)
        listOf(listOf("GET", "POST", "PUT"), listOf("PATCH", "DELETE", "HEAD"), listOf("OPTIONS")).forEach { row ->
            ActionRow {
                row.forEach { item ->
                    SecondaryButton(
                        text = item,
                        onClick = {
                            method = item
                            if (item in listOf("GET", "HEAD", "OPTIONS")) bodyMode = "NONE"
                            else if (bodyMode == "NONE") bodyMode = "JSON"
                        },
                        enabled = item != method
                    )
                }
            }
        }
        LabeledField(
            queryText,
            { queryText = it },
            "附加 query（k=v&k2=v2，每行或 & 分隔）",
            singleLine = false,
            maxLines = 2
        )
        LabeledField(
            headersText,
            { headersText = it },
            "请求头（每行 Name: Value，# 开头忽略）",
            singleLine = false,
            maxLines = 4
        )
    }

    SectionCard("请求体（POST / PUT / PATCH / DELETE）") {
        val modes = listOf("NONE", "JSON", "FORM", "FILE")
        ActionRow {
            modes.forEach { mode ->
                SecondaryButton(mode, { bodyMode = mode }, enabled = mode != bodyMode)
            }
        }
        if (bodyMode == "JSON") {
            LabeledField(jsonText, { jsonText = it }, "JSON body（应为对象 {...}）", singleLine = false, maxLines = 8)
        }
        if (bodyMode == "FORM" || bodyMode == "FILE") {
            LabeledField(formText, { formText = it }, "表单字段（每行 k=v；FILE 模式作为 multipart 普通字段）", singleLine = false, maxLines = 4)
        }
        if (bodyMode == "FILE") {
            LabeledField(uploadField, { uploadField = it }, "multipart 文件字段名（默认 file）")
            LabeledField(uploadFilePath, { uploadFilePath = it }, "上传文件路径", singleLine = false, maxLines = 2)
            LabeledField(uploadSizeText, { uploadSizeText = it }, "POST/PATCH 点击执行时自动生成的测试文件大小（字节）")
            ActionRow {
                SecondaryButton("立即生成测试文件", {
                    val size = uploadSizeText.trim().toIntOrNull()
                    scope.launch(Dispatchers.IO) {
                        try {
                            requireNotNull(size) { "文件大小必须是整数" }
                            val file = context.uploadTestFile(size)
                            postUi(scope) {
                                uploadFilePath = file.absolutePath
                                ui.status = "测试文件已生成：${file.absolutePath} (${file.length()} B)"
                            }
                        } catch (e: Throwable) {
                            postUi(scope) { ui.status = "生成失败：${formatThrowable(e)}" }
                        }
                    }
                })
                SecondaryButton("仅支持 POST/PATCH", {})
            }
        }
    }

    SectionCard("执行选项") {
        LabeledField(callTimeoutSeconds, { callTimeoutSeconds = it }, "请求级 callTimeout 秒（0=沿用客户端配置）")
        ActionRow {
            ToggleButton("closeConnection", closeConnection) { closeConnection = it }
            ToggleButton("strictSuccess", strictSuccess) { strictSuccess = it }
        }
        LabeledField(successCodesText, { successCodesText = it }, "自定义成功码（逗号分隔，如 302,404；留空按默认 200..299）")
        ActionRow {
            ActionButton("执行请求", { launchRequest() }, enabled = !ui.busy)
            SecondaryButton("取消当前请求", {
                session.activeBasicCancel?.invoke()
                ui.status = "已调用 cancel()"
            }, enabled = ui.busy)
            SecondaryButton("清空输出", {
                if (!ui.busy) {
                    ui.result = ""
                    ui.status = "就绪"
                }
            }, enabled = !ui.busy)
        }
        Text(
            "提示：先到“客户端配置”页修改超时、重定向、Cookie、默认 Header、拦截器/LogCat，再回来执行请求。",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun HttpDownloadTab(
    context: Context,
    session: HttpTestSession,
    ui: HttpTestUiState,
    scope: CoroutineScope
) {
    var url by remember { mutableStateOf(session.baseUrl("/download?size=1048576&seed=7")) }
    var targetPath by remember {
        mutableStateOf(File(context.cacheDir, "http-download/panda-download.bin").absolutePath)
    }
    var sizeText by remember { mutableStateOf("1048576") }
    var threadCountText by remember { mutableStateOf("1") }
    var resume by remember { mutableStateOf(false) }
    var overwrite by remember { mutableStateOf(true) }
    var speedLimitText by remember { mutableStateOf("0") }
    var expectedMd5 by remember { mutableStateOf("") }
    var bufferSizeText by remember { mutableStateOf("8192") }
    var timeoutMinutesText by remember { mutableStateOf("10") }

    fun parseCommon(): Triple<Long, Boolean, Boolean> {
        val speed = speedLimitText.trim().toLongOrNull() ?: 0L
        require(speed >= 0L) { "speedLimit 需 >= 0" }
        return Triple(speed, resume, overwrite)
    }

    fun startDownloadTask() {
        if (ui.downloadBusy) return
        try {
            val threadCount = threadCountText.trim().toIntOrNull() ?: 1
            require(threadCount >= 1) { "threadCount 需 >= 1" }
            val (speed, resumeValue, overwriteValue) = parseCommon()
            val bufferSize = bufferSizeText.trim().toIntOrNull() ?: 8192
            require(bufferSize > 0) { "bufferSize 需 > 0" }
            val timeoutMinutes = timeoutMinutesText.trim().toLongOrNull() ?: 10L
            val file = File(targetPath.trim())
            val config = DownloadConfig(
                threadCount = threadCount,
                resume = resumeValue,
                overwrite = overwriteValue,
                speedLimitBytesPerSecond = speed,
                expectedFileSize = -1L,
                expectedMd5 = expectedMd5.trim().ifBlank { null },
                bufferSize = bufferSize,
                timeoutMinutes = timeoutMinutes
            )
            session.downloadTask?.shutdown()
            val task = session.ensureClient().downloadTask(url.trim(), file, config)
            session.downloadTask = task
            ui.downloadBusy = true
            ui.downloadStatus = "DownloadTask 运行中…"
            ui.downloadResult = ""
            ui.downloadProgress = ""
            val stateLog = StringBuilder()
            task.onProgress { downloaded, total, done ->
                val text = buildString {
                    append("进度：$downloaded")
                    if (total > 0L) append(" / $total (${"%.1f".format(downloaded * 100.0 / total)}%)") else append(" / ?")
                    append(" done=$done")
                }
                postUi(scope) { ui.downloadProgress = text }
            }.onStateChange { oldState, newState ->
                synchronized(stateLog) { stateLog.append("state: $oldState -> $newState\n") }
            }.onFinished { state, error ->
                postUi(scope) {
                    ui.downloadBusy = false
                    ui.downloadStatus = "DownloadTask 结束：$state"
                    val base = buildString {
                        append("config=$config\n")
                        synchronized(stateLog) { append(stateLog) }
                        appendLine("state=$state")
                        appendLine("error=${error?.let { formatThrowable(it) } ?: "无"}")
                        appendLine("file=${file.absolutePath}")
                        appendLine("exists=${file.exists()} size=${if (file.exists()) file.length() else -1L}")
                        appendLine("downloadedSize=${task.downloadedSize} totalSize=${task.totalSize}")
                        append("metadataFile=${task.metadataFile().absolutePath} (exists=${task.metadataFile().exists()})")
                    }
                    ui.downloadResult = base
                    scope.launch {
                        val md5 = withContext(Dispatchers.IO) {
                            if (file.exists()) md5Hex(file) else ""
                        }
                        if (md5.isNotEmpty()) {
                            ui.downloadResult = base + "\nmd5=$md5"
                        }
                    }
                }
            }
            task.start()
        } catch (e: Throwable) {
            ui.downloadBusy = false
            ui.downloadStatus = "DownloadTask 启动失败"
            ui.downloadResult = formatThrowable(e)
        }
    }

    fun startDownloadRequest() {
        if (ui.downloadBusy) return
        try {
            val threadCount = threadCountText.trim().toIntOrNull() ?: 1
            require(threadCount >= 1) { "threadCount 需 >= 1" }
            val (speed, resumeValue, overwriteValue) = parseCommon()
            val file = File(targetPath.trim())
            val trace = RequestTrace(
                scope = scope,
                onText = { ui.downloadResult = it },
                onFinished = {
                    ui.downloadBusy = false
                    ui.downloadStatus = "DownloadRequest 结束"
                    session.downloadRequest = null
                }
            )
            ui.downloadBusy = true
            ui.downloadStatus = "DownloadRequest 运行中…"
            ui.downloadResult = ""
            ui.downloadProgress = ""
            val builder = session.ensureClient().download(url.trim())
            builder.to(file)
            builder.resume(resumeValue)
            builder.overwrite(overwriteValue)
            if (threadCount > 1) builder.multiThread(threadCount)
            if (speed > 0L) builder.speedLimit(speed)
            val md5 = expectedMd5.trim()
            if (md5.isNotEmpty()) builder.verifyMd5(md5)
            builder.onProgress { current, total, done ->
                val text = buildString {
                    append("进度：$current")
                    if (total > 0L) append(" / $total (${"%.1f".format(current * 100.0 / total)}%)") else append(" / ?")
                    append(" done=$done")
                }
                postUi(scope) { ui.downloadProgress = text }
            }
            val configured = builder.track(trace)
            session.downloadRequest = configured
            configured.execute()
        } catch (e: Throwable) {
            ui.downloadBusy = false
            ui.downloadStatus = "DownloadRequest 启动失败"
            ui.downloadResult = formatThrowable(e)
        }
    }

    SectionCard("下载地址与目标文件") {
        LabeledField(url, { url = it }, "下载 URL（本地 /download 支持 Range / HEAD）", singleLine = false, maxLines = 3)
        LabeledField(sizeText, { sizeText = it }, "本地文件大小（字节，供快速填入 URL 使用）")
        ActionRow {
            SecondaryButton("填入本地 1MB 下载地址", {
                url = session.baseUrl("/download?size=1048576&seed=7")
            })
            SecondaryButton("填入本地 5MB 下载地址", {
                url = session.baseUrl("/download?size=5242880&seed=7")
            })
            SecondaryButton("填入本地 256KB 下载地址", {
                url = session.baseUrl("/download?size=262144&seed=7")
            })
        }
        LabeledField(targetPath, { targetPath = it }, "目标文件绝对路径", singleLine = false, maxLines = 2)
    }

    SectionCard("DownloadTask（独立任务）参数") {
        LabeledField(threadCountText, { threadCountText = it }, "threadCount（1=单连接；>1=Range 分片）")
        LabeledField(speedLimitText, { speedLimitText = it }, "speedLimitBytesPerSecond（0=不限速）")
        LabeledField(expectedMd5, { expectedMd5 = it }, "expectedMd5（留空不校验）")
        LabeledField(bufferSizeText, { bufferSizeText = it }, "bufferSize（字节）")
        LabeledField(timeoutMinutesText, { timeoutMinutesText = it }, "timeoutMinutes（单次等待超时）")
        ActionRow {
            ToggleButton("resume", resume) { resume = it }
            ToggleButton("overwrite", overwrite) { overwrite = it }
        }
        ActionRow {
            ActionButton("启动 DownloadTask（异步）", { startDownloadTask() }, enabled = !ui.downloadBusy)
            SecondaryButton("启动 DownloadRequest（构建器）", { startDownloadRequest() }, enabled = !ui.downloadBusy)
        }
        ActionRow {
            SecondaryButton("取消下载", {
                val task = session.downloadTask
                if (task != null && !task.state.isTerminal) task.cancel()
                val request = session.downloadRequest
                if (request != null && ui.downloadBusy) request.cancel()
                ui.downloadStatus = "已调用 cancel()"
            }, enabled = ui.downloadBusy)
            SecondaryButton("查询 DownloadTask 状态", {
                val task = session.downloadTask
                ui.downloadResult = if (task == null) {
                    "还没有创建 DownloadTask"
                } else {
                    buildString {
                        appendLine("state=${task.state}")
                        appendLine("downloadedSize=${task.downloadedSize}")
                        appendLine("totalSize=${task.totalSize}")
                        appendLine("lastError=${task.lastError?.let { formatThrowable(it) } ?: "null"}")
                        append("metadataFile=${task.metadataFile().absolutePath} exists=${task.metadataFile().exists()}")
                    }
                }
            })
            SecondaryButton("查看目标文件 / MD5", {
                val file = File(targetPath.trim())
                scope.launch {
                    val info = withContext(Dispatchers.IO) {
                        if (!file.exists()) {
                            "文件不存在：${file.absolutePath}"
                        } else {
                            "path=${file.absolutePath}\nsize=${file.length()}\nmd5=${md5Hex(file)}"
                        }
                    }
                    ui.downloadResult = info
                }
            })
        }
        ActionRow {
            SecondaryButton("删除目标文件与续传元数据", {
                val file = File(targetPath.trim())
                scope.launch {
                    val message = withContext(Dispatchers.IO) {
                        val meta = File(file.parentFile, file.name + ".downloadmeta")
                        val a = file.exists() && file.delete()
                        val b = meta.exists() && meta.delete()
                        "删除结果：file=$a metadata=$b\n${file.absolutePath}"
                    }
                    ui.downloadResult = message
                }
            })
        }
        Text(
            "续传测试：保持 resume=true 启动后中途“取消下载”，再点启动会带 Range 从已有字节继续；" +
                "overwrite=false 且文件已存在时会直接失败，用于验证覆盖保护。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("下载状态与进度") {
        Text(ui.downloadStatus, style = MaterialTheme.typography.bodySmall)
        Text(ui.downloadProgress.ifBlank { "暂无进度" }, style = MaterialTheme.typography.bodySmall)
        ResultCard("下载输出（可选中复制）", ui.downloadResult, emptyHint = "启动下载或查询后显示结果")
    }
}

@Composable
private fun HttpSseWsTab(
    session: HttpTestSession,
    ui: HttpTestUiState,
    scope: CoroutineScope
) {
    var category by remember { mutableStateOf("SSE") }
    var sseUrl by remember { mutableStateOf(session.baseUrl("/sse?count=5&intervalMs=400")) }
    var sseMaxRetries by remember { mutableStateOf("3") }
    var sseRetryInterval by remember { mutableStateOf("1000") }
    var sseMaxRetryInterval by remember { mutableStateOf("10000") }
    var sseHeartbeatTimeout by remember { mutableStateOf("0") }
    var sseLastEventId by remember { mutableStateOf("") }
    var sseReqUrl by remember { mutableStateOf(session.baseUrl("/sse?count=3&intervalMs=300")) }
    var sseReqMaxRetries by remember { mutableStateOf("1") }
    var sseReqRetryInterval by remember { mutableStateOf("1000") }

    var wsUrl by remember { mutableStateOf("wss://echo.websocket.org") }
    var wsMaxRetries by remember { mutableStateOf("-1") }
    var wsRetryIntervalMs by remember { mutableStateOf("2000") }
    var wsMaxRetryIntervalMs by remember { mutableStateOf("30000") }
    var wsPingIntervalMs by remember { mutableStateOf("0") }
    var wsPingPayload by remember { mutableStateOf("ping") }
    var wsQueueCapacity by remember { mutableStateOf("1024") }
    var wsHeadersText by remember { mutableStateOf("X-WS-Test: panda") }
    var message by remember { mutableStateOf("hello panda") }

    var wsReqUrl by remember { mutableStateOf("wss://echo.websocket.org") }
    var wsReqMaxRetries by remember { mutableStateOf("0") }
    var wsReqRetryInterval by remember { mutableStateOf("2000") }

    fun sseLog(line: String) {
        val text = session.appendSse(line)
        postUi(scope) { ui.sseLog = text }
    }

    fun wsLog(line: String) {
        val text = session.appendWs(line)
        postUi(scope) { ui.wsLog = text }
    }

    ActionRow {
        SecondaryButton("SSE", { category = "SSE" }, enabled = category != "SSE")
        SecondaryButton("WebSocket", { category = "WebSocket" }, enabled = category != "WebSocket")
        SecondaryButton("清空 SSE 日志", { scope.launch { ui.sseLog = session.appendSse("---- 日志已清空 ----") } })
        SecondaryButton("清空 WS 日志", { scope.launch { ui.wsLog = session.appendWs("---- 日志已清空 ----") } })
    }

    if (category == "SSE") {
        SectionCard("SseClient（H3，事件模型 / 心跳 / Last-Event-ID）") {
            LabeledField(sseUrl, { sseUrl = it }, "SSE URL（本地 /sse 可编辑 count/intervalMs）", singleLine = false, maxLines = 3)
            ActionRow {
                SecondaryButton("填入本地 SSE 5 条", { sseUrl = session.baseUrl("/sse?count=5&intervalMs=400") })
                SecondaryButton("填入本地 SSE 持续 20 条", { sseUrl = session.baseUrl("/sse?count=20&intervalMs=300&done=0") })
                SecondaryButton("填入本地 SSE 3 条", { sseUrl = session.baseUrl("/sse?count=3&intervalMs=250") })
            }
            LabeledField(sseMaxRetries, { sseMaxRetries = it }, "maxRetries（-1=无限重试）")
            LabeledField(sseRetryInterval, { sseRetryInterval = it }, "retryIntervalMs")
            LabeledField(sseMaxRetryInterval, { sseMaxRetryInterval = it }, "maxRetryIntervalMs")
            LabeledField(sseHeartbeatTimeout, { sseHeartbeatTimeout = it }, "heartbeatTimeoutMs（0=关闭心跳检测）")
            LabeledField(sseLastEventId, { sseLastEventId = it }, "lastEventId（可空）")
            ActionRow {
                ActionButton("connect()", {
                    try {
                        val config = SseConfig(
                            maxRetries = sseMaxRetries.trim().toIntOrNull() ?: 3,
                            retryIntervalMs = sseRetryInterval.trim().toLongOrNull() ?: 1000L,
                            maxRetryIntervalMs = sseMaxRetryInterval.trim().toLongOrNull() ?: 10000L,
                            heartbeatTimeoutMs = sseHeartbeatTimeout.trim().toLongOrNull() ?: 0L,
                            lastEventId = sseLastEventId.trim().ifBlank { null }
                        )
                        session.sseClient?.close()
                        val client = session.ensureClient().sseClient(sseUrl.trim(), config)
                        session.sseClient = client
                        sseLog("---- SseClient connect ${sseUrl.trim()} config=$config ----")
                        client
                            .onEvent { event ->
                                sseLog(
                                    "onEvent id=${event.id} event=${event.event} retry=${event.retryMillis} " +
                                        "done=${event.isDone()} data=${event.data}"
                                )
                            }
                            .onStateChange { oldState, newState -> sseLog("onStateChange: $oldState -> $newState") }
                            .onError { error, attempt -> sseLog("onError attempt=$attempt ${formatThrowable(error)}") }
                            .onClosed { sseLog("onClosed") }
                        client.connect()
                    } catch (e: Throwable) {
                        sseLog("SseClient 启动失败：${formatThrowable(e)}")
                    }
                })
                SecondaryButton("cancel()", {
                    session.sseClient?.cancel()
                    sseLog("调用 cancel()")
                })
                SecondaryButton("close()", {
                    session.sseClient?.close()
                    sseLog("调用 close()")
                })
                SecondaryButton("状态", {
                    val client = session.sseClient
                    sseLog(
                        if (client == null) "SseClient 尚未创建" else
                            "state=${client.state} lastEventId=${client.lastEventIdValue}"
                    )
                })
            }
        }

        SectionCard("SseRequest（构建器回调 onEvent / onClosed）") {
            LabeledField(sseReqUrl, { sseReqUrl = it }, "SSE URL", singleLine = false, maxLines = 2)
            LabeledField(sseReqMaxRetries, { sseReqMaxRetries = it }, "reconnect maxRetries")
            LabeledField(sseReqRetryInterval, { sseReqRetryInterval = it }, "reconnect retryIntervalMs")
            ActionRow {
                ActionButton("execute()", {
                    try {
                        session.sseRequest?.cancel()
                        val request = session.ensureClient().sse(sseReqUrl.trim())
                            .reconnect(
                                maxRetries = sseReqMaxRetries.trim().toIntOrNull() ?: 1,
                                retryInterval = sseReqRetryInterval.trim().toLongOrNull() ?: 1000L
                            )
                        session.sseRequest = request
                        sseLog("---- SseRequest execute ${sseReqUrl.trim()} ----")
                        request
                            .onEvent { payload -> sseLog("builder.onEvent: $payload") }
                            .onClosed { sseLog("builder.onClosed") }
                            .onFailure { code, message -> sseLog("builder.onFailure code=$code message=$message") }
                            .onCancel { sseLog("builder.onCancel") }
                            .onComplete { sseLog("builder.onComplete") }
                        request.execute()
                    } catch (e: Throwable) {
                        sseLog("SseRequest 启动失败：${formatThrowable(e)}")
                    }
                })
                SecondaryButton("cancel()", {
                    session.sseRequest?.cancel()
                    sseLog("builder.cancel() 已调用")
                })
            }
        }

        ResultCard("SSE 事件日志（可选中复制）", ui.sseLog, emptyHint = "点击 connect() 查看事件流")
    } else {
        SectionCard("WebSocketSession（H3，状态机 / 重连 / 队列 / 心跳）") {
            LabeledField(wsUrl, { wsUrl = it }, "WebSocket URL（预设公共 echo，可编辑任意 ws/wss 地址）", singleLine = false, maxLines = 2)
            ActionRow {
                SecondaryButton("echo.websocket.org", { wsUrl = "wss://echo.websocket.org"; wsReqUrl = wsUrl }, enabled = wsUrl != "wss://echo.websocket.org")
                SecondaryButton("echo.websocket.events", { wsUrl = "wss://echo.websocket.events"; wsReqUrl = wsUrl }, enabled = wsUrl != "wss://echo.websocket.events")
            }
            LabeledField(wsMaxRetries, { wsMaxRetries = it }, "maxRetries（-1=无限重连）")
            LabeledField(wsRetryIntervalMs, { wsRetryIntervalMs = it }, "retryIntervalMs")
            LabeledField(wsMaxRetryIntervalMs, { wsMaxRetryIntervalMs = it }, "maxRetryIntervalMs")
            LabeledField(wsPingIntervalMs, { wsPingIntervalMs = it }, "pingIntervalMs（应用层心跳，0=关闭）")
            LabeledField(wsPingPayload, { wsPingPayload = it }, "pingPayload")
            LabeledField(wsQueueCapacity, { wsQueueCapacity = it }, "queueCapacity")
            LabeledField(wsHeadersText, { wsHeadersText = it }, "连接请求头（每行 Name: Value）", singleLine = false, maxLines = 3)
            ActionRow {
                ActionButton("connect()", {
                    try {
                        val config = WebSocketConfig(
                            maxRetries = wsMaxRetries.trim().toIntOrNull() ?: -1,
                            retryIntervalMs = wsRetryIntervalMs.trim().toLongOrNull() ?: 2000L,
                            maxRetryIntervalMs = wsMaxRetryIntervalMs.trim().toLongOrNull() ?: 30000L,
                            pingIntervalMs = wsPingIntervalMs.trim().toLongOrNull() ?: 0L,
                            pingPayload = wsPingPayload,
                            queueCapacity = wsQueueCapacity.trim().toIntOrNull() ?: 1024
                        )
                        session.wsSession?.shutdown()
                        val ws = session.ensureClient().webSocketSession(wsUrl.trim(), config)
                        session.wsSession = ws
                        parseKeyValueLines(wsHeadersText, ':').forEach { (key, value) -> ws.header(key, value) }
                        wsLog("---- WebSocketSession connect ${wsUrl.trim()} config=$config ----")
                        ws.onOpen { wsLog("onOpen") }
                            .onMessage { text -> wsLog("onMessage: $text") }
                            .onMessageBytes { bytes -> wsLog("onMessageBytes(${bytes.size}): ${bytes.hex()}") }
                            .onClosing { code, reason -> wsLog("onClosing code=$code reason=$reason") }
                            .onClosed { code, reason -> wsLog("onClosed code=$code reason=$reason") }
                            .onFailure { error, response -> wsLog("onFailure ${formatThrowable(error)} http=${response?.code}") }
                            .onStateChange { oldState, newState -> wsLog("onStateChange: $oldState -> $newState") }
                        ws.connect()
                    } catch (e: Throwable) {
                        wsLog("WebSocketSession 启动失败：${formatThrowable(e)}")
                    }
                })
                SecondaryButton("状态", {
                    val ws = session.wsSession
                    wsLog(if (ws == null) "WebSocketSession 尚未创建" else "state=${ws.state} isConnected=${ws.isConnected} retryCount=${ws.retryCount}")
                })
                SecondaryButton("shutdown()", {
                    session.wsSession?.shutdown()
                    wsLog("调用 shutdown()")
                })
            }
            LabeledField(message, { message = it }, "发送内容（文本 / 二进制 UTF-8）", singleLine = false, maxLines = 3)
            ActionRow {
                SecondaryButton("send(text)", {
                    val ok = session.wsSession?.send(message)
                    wsLog("send(text)=$ok content=$message")
                })
                SecondaryButton("send(bytes)", {
                    val ok = session.wsSession?.send(message.toByteArray(Charsets.UTF_8).toByteString())
                    wsLog("send(bytes)=$ok bytes=${message.toByteArray(Charsets.UTF_8).size}")
                })
                SecondaryButton("close(1000)", {
                    val ok = session.wsSession?.close(1000, "Normal closure")
                    wsLog("close(1000)=$ok")
                })
                SecondaryButton("cancel()", {
                    session.wsSession?.cancel()
                    wsLog("调用 cancel()")
                })
            }
        }

        SectionCard("WebSocketRequest（构建器回调）") {
            LabeledField(wsReqUrl, { wsReqUrl = it }, "WebSocket URL", singleLine = false, maxLines = 2)
            ActionRow {
                SecondaryButton("echo.websocket.org", { wsReqUrl = "wss://echo.websocket.org" }, enabled = wsReqUrl != "wss://echo.websocket.org")
                SecondaryButton("echo.websocket.events", { wsReqUrl = "wss://echo.websocket.events" }, enabled = wsReqUrl != "wss://echo.websocket.events")
            }
            LabeledField(wsReqMaxRetries, { wsReqMaxRetries = it }, "maxRetries（0=不重连，-1=无限）")
            LabeledField(wsReqRetryInterval, { wsReqRetryInterval = it }, "retryIntervalMs")
            ActionRow {
                ActionButton("connect()", {
                    try {
                        session.wsRequest?.cancel()
                        val request = session.ensureClient().webSocket(wsReqUrl.trim())
                        session.wsRequest = request
                        wsLog("---- WebSocketRequest connect ${wsReqUrl.trim()} ----")
                        request
                            .onOpen { wsLog("builder.onOpen") }
                            .onMessage { text -> wsLog("builder.onMessage: $text") }
                            .onMessageBytes { bytes -> wsLog("builder.onMessageBytes(${bytes.size}): ${bytes.hex()}") }
                            .onClosing { code, reason -> wsLog("builder.onClosing code=$code reason=$reason") }
                            .onClosed { code, reason -> wsLog("builder.onClosed code=$code reason=$reason") }
                            .onFailure { error, response -> wsLog("builder.onFailure ${formatThrowable(error)} http=${response?.code}") }
                        val maxRetries = wsReqMaxRetries.trim().toIntOrNull() ?: 0
                        val retryInterval = wsReqRetryInterval.trim().toLongOrNull() ?: 2000L
                        if (maxRetries != 0 || retryInterval != 5000L) {
                            request.reconnect(maxRetries, retryInterval)
                        }
                        request.connect()
                    } catch (e: Throwable) {
                        wsLog("WebSocketRequest 启动失败：${formatThrowable(e)}")
                    }
                })
                SecondaryButton("send(text)", {
                    val ok = session.wsRequest?.send(message)
                    wsLog("builder.send(text)=$ok content=$message")
                })
                SecondaryButton("send(bytes)", {
                    val ok = session.wsRequest?.send(message.toByteArray(Charsets.UTF_8).toByteString())
                    wsLog("builder.send(bytes)=$ok")
                })
                SecondaryButton("isConnected()", {
                    wsLog("builder.isConnected=${session.wsRequest?.isConnected()}")
                })
            }
            ActionRow {
                SecondaryButton("close(1000)", {
                    val ok = session.wsRequest?.close(1000, "Normal closure")
                    wsLog("builder.close(1000)=$ok")
                })
                SecondaryButton("cancel()", {
                    session.wsRequest?.cancel()
                    wsLog("builder.cancel()")
                })
            }
        }

        ResultCard("WebSocket 日志（可选中复制）", ui.wsLog, emptyHint = "点击 connect() 后发送消息查看回显")
    }
}

@Composable
private fun HttpStreamSlowTab(
    session: HttpTestSession,
    ui: HttpTestUiState,
    scope: CoroutineScope
) {
    var streamUrl by remember { mutableStateOf(session.baseUrl("/stream?chunks=6&size=1024&intervalMs=120")) }
    var slowUrl by remember { mutableStateOf(session.baseUrl("/slow?ms=5000")) }
    var slowTimeout by remember { mutableStateOf("0") }

    fun appendUiLog(current: String, line: String): String {
        val combined = buildString {
            if (current.isNotBlank()) append(current).append('\n')
            append('[').append(traceTime()).append("] ").append(line)
        }
        return if (combined.length > 32_000) combined.takeLast(32_000) else combined
    }

    SectionCard("GET stream() 流式读取（onDataChunk）") {
        LabeledField(streamUrl, { streamUrl = it }, "流式 URL（本地 /stream 支持 chunks/size/intervalMs）", singleLine = false, maxLines = 3)
        ActionRow {
            SecondaryButton("填入本地 6 块流", { streamUrl = session.baseUrl("/stream?chunks=6&size=1024&intervalMs=120") })
            SecondaryButton("填入本地 3 块流", { streamUrl = session.baseUrl("/stream?chunks=3&size=256&intervalMs=200") })
        }
        ActionRow {
            ActionButton("开始流式读取", {
                try {
                    val trace = RequestTrace(
                        scope = scope,
                        onText = { ui.streamLog = it },
                        onFinished = { session.streamCancel = null }
                    )
                    val chunkIndex = AtomicInteger(0)
                    val totalBytes = AtomicLong(0L)
                    ui.streamLog = ""
                    trace.emit("---- GET stream() ${streamUrl.trim()} ----")
                    val builder = session.ensureClient().get(streamUrl.trim())
                        .stream(true)
                        .onDataChunk { bytes, isLast ->
                            val index = chunkIndex.incrementAndGet()
                            val total = totalBytes.addAndGet(bytes.size.toLong())
                            val head = String(bytes, 0, minOf(bytes.size, 24), Charsets.UTF_8)
                                .replace("\r", "\\r").replace("\n", "\\n")
                            trace.emit("onDataChunk #$index size=${bytes.size} isLast=$isLast totalBytes=$total head=$head")
                        }
                    val configured = builder.track(trace)
                    session.streamCancel = { configured.cancel() }
                    configured.execute()
                } catch (e: Throwable) {
                    ui.streamLog = appendUiLog(ui.streamLog, "stream 启动失败：${formatThrowable(e)}")
                }
            })
            SecondaryButton("cancel()", {
                session.streamCancel?.invoke()
                ui.streamLog = appendUiLog(ui.streamLog, "调用 cancel()")
            })
        }
    }

    SectionCard("慢响应 / 超时 / 取消（/slow）") {
        LabeledField(slowUrl, { slowUrl = it }, "慢响应 URL（/slow?ms=5000）", singleLine = false, maxLines = 2)
        LabeledField(slowTimeout, { slowTimeout = it }, "请求级 callTimeout 秒（0=沿用客户端；填 1 可触发超时）")
        ActionRow {
            SecondaryButton("填入 5 秒慢响应", { slowUrl = session.baseUrl("/slow?ms=5000") })
            SecondaryButton("填入 3 秒慢响应", { slowUrl = session.baseUrl("/slow?ms=3000") })
            SecondaryButton("设置 1 秒超时", { slowTimeout = "1" })
        }
        ActionRow {
            ActionButton("发起慢请求", {
                try {
                    val trace = RequestTrace(
                        scope = scope,
                        onText = { ui.slowLog = it },
                        onFinished = { session.activeSlowCancel = null }
                    )
                    ui.slowLog = ""
                    trace.emit("---- GET slow ${slowUrl.trim()} callTimeout=${slowTimeout.trim()}s ----")
                    val builder = session.ensureClient().get(slowUrl.trim())
                    val timeout = slowTimeout.trim().toLongOrNull() ?: 0L
                    if (timeout > 0L) builder.callTimeout(timeout)
                    val configured = builder.track(trace)
                    session.activeSlowCancel = { configured.cancel() }
                    configured.execute()
                } catch (e: Throwable) {
                    ui.slowLog = appendUiLog(ui.slowLog, "慢请求启动失败：${formatThrowable(e)}")
                }
            })
            SecondaryButton("cancel()", {
                session.activeSlowCancel?.invoke()
                ui.slowLog = appendUiLog(ui.slowLog, "调用 cancel()")
            })
            SecondaryButton("清空日志", { ui.slowLog = "" })
        }
        Text(
            "取消：点击“cancel()”触发 onCancel（未设置 cancelAsFailure 时不会进入 onFailure）。" +
                "超时：请求级 callTimeout 或客户端配置页的 connect/read/write timeout 触发 onFailure。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("流式输出") {
        ResultCard("onDataChunk / 回调输出", ui.streamLog, emptyHint = "点击“开始流式读取”查看分块与 isLast")
    }

    SectionCard("慢请求输出") {
        ResultCard("慢请求回调输出", ui.slowLog, emptyHint = "点击“发起慢请求”后观察超时或取消")
    }
}

@Composable
private fun HttpClientConfigTab(
    session: HttpTestSession,
    ui: HttpTestUiState,
    scope: CoroutineScope
) {
    var baseUrl by remember { mutableStateOf(session.server.baseUrl.ifBlank { "http://127.0.0.1:0" }) }
    var connectTimeout by remember { mutableStateOf("10") }
    var readTimeout by remember { mutableStateOf("10") }
    var writeTimeout by remember { mutableStateOf("10") }
    var callTimeout by remember { mutableStateOf("0") }
    var followRedirects by remember { mutableStateOf(true) }
    var retryOnConnectionFailure by remember { mutableStateOf(true) }
    var maxRequests by remember { mutableStateOf("64") }
    var maxRequestsPerHost by remember { mutableStateOf("5") }
    var pingInterval by remember { mutableStateOf("0") }
    var trustAll by remember { mutableStateOf(false) }
    var cookieEnabled by remember { mutableStateOf(true) }
    var defaultHeadersEnabled by remember { mutableStateOf(true) }
    var defaultHeadersText by remember { mutableStateOf("X-Client-Default: panda-client") }
    var interceptorEnabled by remember { mutableStateOf(true) }
    var logCatEnabled by remember { mutableStateOf(false) }
    var logCatType by remember { mutableStateOf(LogCat.InterceptorType.BASIC) }
    var logCatLevel by remember { mutableStateOf(LogCat.LogLevel.VERBOSE) }
    var logCatTag by remember { mutableStateOf("PandaHttpTest") }
    var logCatFormatJson by remember { mutableStateOf(true) }
    var logCatThreadInfo by remember { mutableStateOf(true) }
    var logCatMask by remember { mutableStateOf(false) }
    var logCatMaxBodyBytes by remember { mutableStateOf("65536") }
    var verifyUrl by remember { mutableStateOf(session.baseUrl("/echo")) }
    var cookieSizeText by remember { mutableStateOf("0") }

    fun appendCat(line: String) {
        val text = session.appendCat(line)
        postUi(scope) { ui.logcatLog = text }
    }

    fun rebuildClient() {
        try {
            val connect = connectTimeout.trim().toLongOrNull() ?: 10L
            val read = readTimeout.trim().toLongOrNull() ?: 10L
            val write = writeTimeout.trim().toLongOrNull() ?: 10L
            val call = callTimeout.trim().toLongOrNull() ?: 0L
            require(connect >= 0L && read >= 0L && write >= 0L && call >= 0L) { "超时时间不能为负" }
            val maxReq = maxRequests.trim().toIntOrNull() ?: 64
            val maxPerHost = maxRequestsPerHost.trim().toIntOrNull() ?: 5
            require(maxReq > 0 && maxPerHost > 0) { "并发上限需 > 0" }
            val ping = pingInterval.trim().toLongOrNull() ?: 0L
            val headers = parseKeyValueLines(defaultHeadersText, ':')
            val jar = MemoryCookieJar()
            val logCat = if (logCatEnabled) {
                LogCat.builder()
                    .logLevel(logCatLevel)
                    .logTag(logCatTag)
                    .formatJson(logCatFormatJson)
                    .showThreadInfo(logCatThreadInfo)
                    .maskSensitiveData(logCatMask)
                    .maxBodyBytes(logCatMaxBodyBytes.trim().toLongOrNull() ?: 65536L)
                    .sink(LogSink { level, tag, message -> appendCat("[$level][$tag] $message") })
            } else {
                null
            }
            val newClient = HttpClient.create {
                connectTimeout(connect)
                readTimeout(read)
                writeTimeout(write)
                if (call > 0L) callTimeout(call)
                followRedirects(followRedirects)
                retryOnConnectionFailure(retryOnConnectionFailure)
                maxRequests(maxReq)
                maxRequestsPerHost(maxPerHost)
                if (ping > 0L) pingInterval(ping)
                if (baseUrl.isNotBlank()) baseUrl(baseUrl.trim())
                if (trustAll) trustAllCertificates()
                if (cookieEnabled) cookieJar(jar)
                if (defaultHeadersEnabled && headers.isNotEmpty()) defaultHeaders(headers)
                if (interceptorEnabled) {
                    addInterceptor { chain ->
                        val request = chain.request().newBuilder()
                            .header("X-Interceptor", "panda")
                            .build()
                        chain.proceed(request)
                    }
                }
                if (logCat != null) addInterceptor(logCat.getInterceptor(logCatType))
            }
            session.client?.shutdown()
            session.client = newClient
            session.cookieJar = jar
            ui.logcatLog = session.clearCat()
            cookieSizeText = jar.size().toString()
            val summary = buildString {
                appendLine("客户端已重建：")
                appendLine("connect/read/write=${connect}/${read}/${write}s callTimeout=${call}s")
                appendLine("followRedirects=$followRedirects retryOnConnectionFailure=$retryOnConnectionFailure")
                appendLine("maxRequests=$maxReq maxRequestsPerHost=$maxPerHost pingInterval=${ping}s")
                appendLine("baseUrl=${baseUrl.trim().ifBlank { "(未设置)" }} trustAll=$trustAll")
                appendLine("cookieJar=$cookieEnabled (MemoryCookieJar, size=${jar.size()})")
                appendLine("defaultHeaders=$defaultHeadersEnabled ${headers}")
                append("interceptor=$interceptorEnabled (X-Interceptor: panda) logCat=${logCat?.let { "$logCatType/$logCatLevel" } ?: "关闭"}")
            }
            session.clientSummary = summary
            ui.clientSummary = summary
            ui.status = "客户端重建完成"
        } catch (e: Throwable) {
            ui.status = "客户端重建失败"
            ui.result = formatThrowable(e)
        }
    }

    fun sendVerify() {
        try {
            val trace = RequestTrace(
                scope = scope,
                onText = { ui.result = it },
                onFinished = { ui.status = "验证请求完成" }
            )
            ui.result = ""
            ui.status = "验证请求中…"
            val builder = session.ensureClient().get(verifyUrl.trim()).track(trace)
            builder.execute()
        } catch (e: Throwable) {
            ui.status = "验证请求启动失败"
            ui.result = formatThrowable(e)
        }
    }

    SectionCard("HttpClient.Builder 参数") {
        LabeledField(baseUrl, { baseUrl = it }, "baseUrl（相对路径会拼接；留空不设置）")
        LabeledField(connectTimeout, { connectTimeout = it }, "connectTimeout（秒）")
        LabeledField(readTimeout, { readTimeout = it }, "readTimeout（秒）")
        LabeledField(writeTimeout, { writeTimeout = it }, "writeTimeout（秒）")
        LabeledField(callTimeout, { callTimeout = it }, "callTimeout（秒，0=关闭整次调用超时）")
        LabeledField(maxRequests, { maxRequests = it }, "maxRequests")
        LabeledField(maxRequestsPerHost, { maxRequestsPerHost = it }, "maxRequestsPerHost")
        LabeledField(pingInterval, { pingInterval = it }, "pingInterval（秒，0=关闭 WebSocket 协议层心跳）")
        listOf(
            listOf<Pair<String, Boolean>>("followRedirects" to followRedirects, "retryOnConnectionFailure" to retryOnConnectionFailure),
            listOf<Pair<String, Boolean>>("trustAllCertificates" to trustAll, "cookieJar" to cookieEnabled),
            listOf<Pair<String, Boolean>>("defaultHeaders" to defaultHeadersEnabled, "customInterceptor" to interceptorEnabled),
            listOf<Pair<String, Boolean>>("LogCat 拦截器" to logCatEnabled)
        ).forEach { row ->
            ActionRow {
                row.forEach { (label, value) ->
                    ToggleButton(label, value) { next ->
                        when (label) {
                            "followRedirects" -> followRedirects = next
                            "retryOnConnectionFailure" -> retryOnConnectionFailure = next
                            "trustAllCertificates" -> trustAll = next
                            "cookieJar" -> cookieEnabled = next
                            "defaultHeaders" -> defaultHeadersEnabled = next
                            "customInterceptor" -> interceptorEnabled = next
                            "LogCat 拦截器" -> logCatEnabled = next
                        }
                    }
                }
            }
        }
        LabeledField(
            defaultHeadersText,
            { defaultHeadersText = it },
            "defaultHeaders（每行 Name: Value，仅当请求未设置同名头时生效）",
            singleLine = false,
            maxLines = 4
        )
        ActionRow {
            ActionButton("重建客户端", { rebuildClient() })
            SecondaryButton("清空 Cookie", {
                session.cookieJar?.clear()
                cookieSizeText = "0"
                ui.status = "Cookie 已清空"
            })
            SecondaryButton("刷新 Cookie 数量", {
                cookieSizeText = (session.cookieJar?.size() ?: 0).toString()
                ui.status = "Cookie 数量：$cookieSizeText"
            })
        }
        ResultCard("当前客户端", ui.clientSummary.ifBlank { "尚未构建" })
    }

    SectionCard("LogCat 拦截器选项") {
        ActionRow {
            LogCat.InterceptorType.values().forEach { type ->
                SecondaryButton(type.name, { logCatType = type }, enabled = logCatType != type)
            }
        }
        Text("LogLevel：${logCatLevel.name}（点击切换）", style = MaterialTheme.typography.bodySmall)
        LogCat.LogLevel.values().toList().chunked(4).forEach { chunk ->
            ActionRow {
                chunk.forEach { level ->
                    SecondaryButton(level.name, { logCatLevel = level }, enabled = logCatLevel != level)
                }
            }
        }
        LabeledField(logCatTag, { logCatTag = it }, "logTag")
        LabeledField(logCatMaxBodyBytes, { logCatMaxBodyBytes = it }, "maxBodyBytes（日志截断上限）")
        ActionRow {
            ToggleButton("formatJson", logCatFormatJson) { logCatFormatJson = it }
            ToggleButton("showThreadInfo", logCatThreadInfo) { logCatThreadInfo = it }
            ToggleButton("maskSensitiveData", logCatMask) { logCatMask = it }
        }
        ActionRow {
            SecondaryButton("清空 LogCat 输出", {
                ui.logcatLog = session.clearCat()
            })
        }
        ResultCard("LogCat 输出（sink 捕获）", ui.logcatLog, emptyHint = "启用 LogCat 拦截器并重建客户端后发送请求")
    }

    SectionCard("Cookie / 默认 Header / 拦截器 验证") {
        Text("Cookie 数量：$cookieSizeText", style = MaterialTheme.typography.bodySmall)
        LabeledField(verifyUrl, { verifyUrl = it }, "验证请求 URL", singleLine = false, maxLines = 3)
        ActionRow {
            SecondaryButton("设为 /cookie/set", { verifyUrl = session.baseUrl("/cookie/set") }, enabled = verifyUrl != session.baseUrl("/cookie/set"))
            SecondaryButton("设为 /echo", { verifyUrl = session.baseUrl("/echo") }, enabled = verifyUrl != session.baseUrl("/echo"))
            ActionButton("发送验证请求", { sendVerify() })
        }
        Text(
            "验证步骤：开启 cookieJar 并重建客户端 → 验证 /cookie/set（写入 Set-Cookie）→ 切到 /echo 再次发送，" +
                "响应头回显中应出现 cookie、x-client-default、x-interceptor。",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
