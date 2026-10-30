package cn.panda.utils.library.HttpUtils.interceptor

import okhttp3.*
import okio.Buffer
import org.json.JSONException
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * HttpUtils 专属日志工具类
 *
 * 特性：链式配置、`LogSink` 输出（默认 `android.util.Log`）、org.json 格式化、日志回调、敏感数据脱敏
 *
 * 安全性约束（H1-1）：
 * 1. 只对**文本类**响应体取样，二进制 / `text/event-stream` / 未知长度（chunked）直接跳过；
 * 2. 取样走 [Response.peekBody]，**不消费**原始 body，也不重建 Response；
 * 3. 取样上限 [maxBodyBytes]（默认 256KB），超出截断并标记；
 * 4. 不再手动解 gzip（OkHttp 的 BridgeInterceptor 已透明解压，二次解压只会损坏内容）；
 * 5. `SimpleDateFormat` 改为 `ThreadLocal`，并发调用不会产生错乱时间；
 * 6. 日志出口可替换（[LogSink]），JVM 单测无需依赖 `android.util.Log`。
 */
class LogCat private constructor() {

    enum class LogLevel {
        VERBOSE, DEBUG, INFO, WARN, ERROR, ASSERT, NONE
    }

    enum class InterceptorType {
        BASIC,          // 基础日志拦截器
        DETAILED,       // 详细日志拦截器（含性能统计）
        FILE_TRANSFER   // 文件传输拦截器
    }

    // ==================== 配置参数 ====================
    private var logLevel: LogLevel = LogLevel.DEBUG
    private var logTag: String = "HttpUtils-LogCat"
    private var isFormatJson: Boolean = true
    private var isShowThreadInfo: Boolean = true
    private var isSensitiveDataMask: Boolean = true
    private var urlWhitelist: List<String> = emptyList()
    private var urlBlacklist: List<String> = emptyList()
    private var statusCodeFilter: List<Int> = emptyList()
    private var logCallback: ((level: LogLevel, tag: String, message: String) -> Unit)? = null
    private var sinkOverride: LogSink? = null

    /** 响应体取样上限，默认 256KB。负数表示不限制（不建议）。 */
    private var maxBodyBytes: Long = 256L * 1024L

    // 敏感字段正则
    private val sensitivePatterns = mapOf(
        "phone" to Pattern.compile("1[3-9]\\d{9}"),
        "idCard" to Pattern.compile("\\d{17}[0-9Xx]"),
        "token" to Pattern.compile("(?i)(token|authorization|bearer)\\s*[:=]\\s*([^\\s,]+)"),
        "password" to Pattern.compile("(?i)(password|pwd)\\s*[:=]\\s*([^\\s,]+)"),
        "cardNo" to Pattern.compile("\\d{16,19}")
    )

    private val dateFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.CHINA)
    }

    /** 线程安全的时间戳（`SimpleDateFormat` 不是线程安全的）。 */
    private fun timestamp(): String = dateFormat.get()!!.format(Date())

    // ==================== 链式配置方法 ====================
    fun logLevel(level: LogLevel) = apply { this.logLevel = level }
    fun logTag(tag: String) = apply { this.logTag = tag }
    fun formatJson(enable: Boolean) = apply { this.isFormatJson = enable }
    fun showThreadInfo(enable: Boolean) = apply { this.isShowThreadInfo = enable }
    fun maskSensitiveData(enable: Boolean) = apply { this.isSensitiveDataMask = enable }
    fun urlWhitelist(vararg urls: String) = apply { this.urlWhitelist = urls.toList() }
    fun urlBlacklist(vararg urls: String) = apply { this.urlBlacklist = urls.toList() }
    fun statusCodeFilter(vararg codes: Int) = apply { this.statusCodeFilter = codes.toList() }
    fun logCallback(callback: (level: LogLevel, tag: String, message: String) -> Unit) = apply {
        this.logCallback = callback
    }

    /** 覆盖全局 [LogSinks.default]。 */
    fun sink(sink: LogSink) = apply { this.sinkOverride = sink }

    /** 响应体取样上限（字节），默认 256KB。 */
    fun maxBodyBytes(bytes: Long) = apply { this.maxBodyBytes = bytes }

    // ==================== 日志输出方法 ====================
    fun v(message: String) = log(LogLevel.VERBOSE, message)
    fun d(message: String) = log(LogLevel.DEBUG, message)
    fun i(message: String) = log(LogLevel.INFO, message)
    fun w(message: String) = log(LogLevel.WARN, message)
    fun e(message: String) = log(LogLevel.ERROR, message)
    fun a(message: String) = log(LogLevel.ASSERT, message)

    private fun log(level: LogLevel, message: String) {
        if (logLevel == LogLevel.NONE || level.ordinal < logLevel.ordinal) return

        val logContent = buildString {
            append("[${timestamp()}] ")
            if (isShowThreadInfo) append("[${Thread.currentThread().name}] ")
            append(message)
        }

        // 日志本身永不抛异常：任何 sink / callback 的失败都不能影响请求流程。
        try {
            (sinkOverride ?: LogSinks.default).log(level, logTag, logContent)
        } catch (t: Throwable) {
            // ignore
        }

        try {
            logCallback?.invoke(level, logTag, logContent)
        } catch (t: Throwable) {
            // ignore
        }
    }

    // ==================== 敏感数据脱敏 ====================
    private fun maskSensitiveData(data: String): String {
        if (!isSensitiveDataMask) return data
        var result = data

        sensitivePatterns.forEach { (type, pattern) ->
            val matcher = pattern.matcher(result)
            val sb = StringBuffer()

            while (matcher.find()) {
                val group = matcher.group()
                val masked = when (type) {
                    "phone" -> "${group.take(3)}****${group.takeLast(4)}"
                    "idCard" -> "${group.take(6)}********${group.takeLast(4)}"
                    "token", "password" -> {
                        val sepIdx = group.indexOfFirst { it == ':' || it == '=' } + 1
                        if (sepIdx > 0) "${group.take(sepIdx)}****" else "****"
                    }
                    "cardNo" -> "${group.take(4)} **** **** ${group.takeLast(4)}"
                    else -> "****"
                }
                matcher.appendReplacement(sb, Matcher.quoteReplacement(masked))
            }
            matcher.appendTail(sb)
            result = sb.toString()
        }
        return result
    }

    // ==================== JSON格式化 ====================
    private fun formatJson(jsonStr: String): String {
        if (!isFormatJson) return jsonStr
        val trimmed = jsonStr.trim()
        return try {
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed).toString(4)
                trimmed.startsWith("[") -> org.json.JSONArray(trimmed).toString(4)
                else -> jsonStr
            }
        } catch (e: JSONException) {
            jsonStr
        }
    }

    // ==================== 拦截器工厂 ====================
    fun getInterceptor(type: InterceptorType): Interceptor = when (type) {
        InterceptorType.BASIC -> getBasicInterceptor()
        InterceptorType.DETAILED -> getDetailedInterceptor()
        InterceptorType.FILE_TRANSFER -> getFileTransferInterceptor()
    }

    // ==================== 基础拦截器（修复版） ====================
    private fun getBasicInterceptor(): Interceptor {
        return Interceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()

            // URL过滤检查
            if (!shouldLogUrl(url)) {
                return@Interceptor chain.proceed(request)
            }

            val startTime = System.nanoTime()

            // 记录请求（安全读取，不消费原请求体）
            logRequest(request)

            // 执行请求
            val response = try {
                chain.proceed(request)
            } catch (e: Exception) {
                e("[ERROR] 请求执行异常: ${e.message}")
                throw e
            }

            // 状态码过滤
            if (statusCodeFilter.isNotEmpty() && !statusCodeFilter.contains(response.code)) {
                return@Interceptor response
            }

            val durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime)

            // 只做「取样」：不消费原始 body、不重建 Response（二进制/SSE/未知长度直接跳过）
            val bodyString = describeResponseBody(response)

            // 记录响应
            logResponse(response, bodyString, durationMs)

            response
        }
    }

    // ==================== 详细拦截器（修复版） ====================
    private fun getDetailedInterceptor(): Interceptor {
        return Interceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()

            if (!shouldLogUrl(url)) {
                return@Interceptor chain.proceed(request)
            }

            val callStartTime = System.nanoTime()

            // 记录请求详情
            val requestBodyStr = getRequestBodySafely(request)
            val requestLog = buildString {
                append("\n+------------------------------------------------------------------+\n")
                append("|                        REQUEST DETAIL                            |\n")
                append("+------------------------------------------------------------------+\n")
                append("Time: ${timestamp()}\n")
                append("Method: ${request.method}\n")
                append("URL: $url\n")
                append("Protocol: ${request.url.scheme}\n")
                append("Host: ${request.url.host}:${request.url.port}\n")
                append("Headers:\n${maskSensitiveData(request.headers.toString()).prependIndent("  ")}\n")
                append("Body:\n${maskSensitiveData(formatJson(requestBodyStr)).prependIndent("  ")}\n")
                append("+------------------------------------------------------------------+")
            }
            i(requestLog)

            // 执行请求
            val response: Response
            val connectStartTime = System.nanoTime()
            try {
                response = chain.proceed(request)
            } catch (e: Exception) {
                e("[ERROR] 请求失败: ${e.message}\n${e.stackTraceToString()}")
                throw e
            }
            val connectEndTime = System.nanoTime()

            // 处理响应（只取样，不消费 body）
            val bodyString = describeResponseBody(response)
            val callEndTime = System.nanoTime()
            // 计算性能指标
            val totalTimeMs = TimeUnit.NANOSECONDS.toMillis(callEndTime - callStartTime)
            val connectTimeMs = TimeUnit.NANOSECONDS.toMillis(connectEndTime - connectStartTime)
            val responseBodySize = response.body?.contentLength() ?: 0
            val speed = if (totalTimeMs > 0) "${responseBodySize * 1000 / totalTimeMs} B/s" else "N/A"

            val responseLog = buildString {
                append("\n+------------------------------------------------------------------+\n")
                append("|                        RESPONSE DETAIL                           |\n")
                append("+------------------------------------------------------------------+\n")
                append("Total Time: ${totalTimeMs}ms (Connect: ${connectTimeMs}ms)\n")
                append("Status: ${response.code} ${response.message}\n")
                append("Size: ${formatFileSize(responseBodySize)}\n")
                append("Speed: $speed\n")
                append("Headers:\n${response.headers.toString().prependIndent("  ")}\n")
                append("Body:\n${maskSensitiveData(formatJson(bodyString)).prependIndent("  ")}\n")
                append("+------------------------------------------------------------------+")
            }
            i(responseLog)

            response
        }
    }

    // ==================== 文件传输拦截器（修复版） ====================
    private fun getFileTransferInterceptor(): Interceptor {
        return Interceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()

            if (!shouldLogUrl(url)) {
                return@Interceptor chain.proceed(request)
            }

            val startTime = System.nanoTime()
            val isUpload = request.method == "POST" && request.body is MultipartBody

            // 记录上传信息
            if (isUpload) {
                val uploadSize = request.body?.contentLength() ?: 0
                i("[UPLOAD] Start: ${formatFileSize(uploadSize)} -> $url")
            }

            val response = chain.proceed(request)
            val durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime)

            // 判断传输类型
            val hasBody = response.body != null && response.body!!.contentLength() != 0L
            val transferType = when {
                isUpload -> "UPLOAD"
                hasBody && response.body?.contentType()?.type != "text" -> "DOWNLOAD"
                else -> "NORMAL"
            }

            val transferSize = if (isUpload) {
                request.body?.contentLength() ?: 0
            } else {
                response.body?.contentLength() ?: 0
            }

            val speed = if (durationMs > 0 && transferSize > 0) {
                val speedBps = transferSize * 1000 / durationMs
                "${formatFileSize(speedBps)}/s"
            } else "N/A"

            val transferLog = buildString {
                append("\n+------------------------------------------------------------------+\n")
                append("|                     $transferType TRANSFER LOG                     |\n")
                append("+------------------------------------------------------------------+\n")
                append("URL: $url\n")
                append("Size: ${formatFileSize(transferSize)}\n")
                append("Duration: ${durationMs}ms\n")
                append("Speed: $speed\n")
                append("Status: ${response.code}\n")
                append("+------------------------------------------------------------------+")
            }
            i(transferLog)

            // 文件传输不读取body，直接返回原response
            response
        }
    }

    // ==================== 核心修复方法 ====================

    /**
     * 安全取样响应体，**绝不消费**原始 [Response]。
     *
     * - 二进制 / 未知 Content-Type / `text/event-stream` / 未知长度（chunked、SSE）→ 直接跳过；
     * - 文本类 → `peekBody(maxBodyBytes)`，不阻塞流式响应，也不会破坏后续读取；
     * - 不手动解 gzip：应用拦截器看到的 body 已被 OkHttp 透明解压。
     */
    private fun describeResponseBody(response: Response): String {
        val responseBody = response.body ?: return "[EMPTY BODY]"

        val contentType = responseBody.contentType()
        if (!isLoggableContentType(contentType)) {
            return "[SKIPPED] content-type=${contentType ?: "unknown"} (binary/stream)"
        }

        val contentLength = responseBody.contentLength()
        if (contentLength < 0L) {
            // 未知长度意味着可能是 chunked 长连接（SSE 就是这种），peek 会一直阻塞。
            return "[SKIPPED] unknown content-length (streaming)"
        }
        if (contentLength == 0L) {
            return "[EMPTY BODY]"
        }

        return try {
            val peeked = response.peekBody(maxBodyBytes)
            val charset = peeked.contentType()?.charset(StandardCharsets.UTF_8) ?: StandardCharsets.UTF_8
            val text = peeked.bytes().toString(charset)
            if (contentLength > maxBodyBytes) {
                "$text\n[TRUNCATED: $contentLength bytes total, only first $maxBodyBytes bytes shown]"
            } else {
                text
            }
        } catch (e: Exception) {
            e("[WARNING] 读取响应体失败: ${e.message}")
            "[READ FAILED: ${e.message}]"
        }
    }

    /** 只对文本类媒体类型取样；`text/event-stream` 永远跳过。 */
    private fun isLoggableContentType(type: MediaType?): Boolean {
        if (type == null) return false
        if (type.type == "text") {
            return type.subtype != "event-stream"
        }
        if (type.type != "application") return false
        val subtype = type.subtype
        return subtype == "json" ||
            subtype == "xml" ||
            subtype == "javascript" ||
            subtype == "x-www-form-urlencoded" ||
            subtype.endsWith("+json") ||
            subtype.endsWith("+xml")
    }

    /**
     * 安全获取请求体（不消费原body，支持重复读取）
     */
    private fun getRequestBodySafely(request: Request): String {
        val body = request.body ?: return ""

        // 对于文件上传，只返回描述信息
        if (body is MultipartBody) {
            return buildString {
                append("[Multipart Data]\n")
                body.parts.forEachIndexed { index, part ->
                    val headers = part.headers?.toString() ?: ""
                    val bodySize = part.body.contentLength()
                    append("  Part[$index]: ${headers.trim()} (Size: ${formatFileSize(bodySize)})\n")
                }
            }.trim()
        }

        // 对于二进制数据，不读取内容
        val contentType = body.contentType()
        if (contentType?.type == "application" &&
            (contentType.subtype == "octet-stream" || contentType.subtype.contains("protobuf"))) {
            return "[Binary Data: ${formatFileSize(body.contentLength())}]"
        }

        // 对于普通文本/JSON，安全读取（受 maxBodyBytes 约束，未知长度直接跳过）
        val length = body.contentLength()
        if (length < 0L) {
            return "[SKIPPED] unknown content-length"
        }
        if (length > maxBodyBytes) {
            return "[SKIPPED] body too large: ${formatFileSize(length)}"
        }
        return try {
            val buffer = Buffer()
            body.writeTo(buffer)
            buffer.readString(StandardCharsets.UTF_8)
        } catch (e: Exception) {
            "[READ FAILED: ${e.message}]"
        }
    }

    // ==================== 辅助方法 ====================

    private fun shouldLogUrl(url: String): Boolean {
        if (urlWhitelist.isNotEmpty() && !urlWhitelist.any { url.contains(it) }) return false
        if (urlBlacklist.isNotEmpty() && urlBlacklist.any { url.contains(it) }) return false
        return true
    }

    private fun logRequest(request: Request) {
        val bodyStr = getRequestBodySafely(request)
        val log = buildString {
            append("\n================== REQUEST START ==================\n")
            append("${request.method} ${request.url}\n")
            append("${maskSensitiveData(request.headers.toString())}\n")
            if (bodyStr.isNotEmpty()) {
                append("${maskSensitiveData(formatJson(bodyStr))}\n")
            }
            append("================== REQUEST END ==================")
        }
        d(log)
    }

    private fun logResponse(response: Response, bodyString: String, durationMs: Long) {
        val log = buildString {
            append("\n================== RESPONSE START ==================\n")
            append("${durationMs}ms | Status: ${response.code}\n")
            append("${response.headers}\n")
            append("${maskSensitiveData(formatJson(bodyString))}\n")
            append("================== RESPONSE END ==================")
        }
        d(log)
    }

    private fun formatFileSize(size: Long): String {
        if (size < 0) return "Unknown"
        return when {
            size < 1024 -> "$size B"
            size < 1024 * 1024 -> String.format("%.2f KB", size / 1024.0)
            size < 1024 * 1024 * 1024 -> String.format("%.2f MB", size / (1024.0 * 1024))
            else -> String.format("%.2f GB", size / (1024.0 * 1024 * 1024))
        }
    }

    // ==================== 构建器 ====================
    companion object {
        @JvmStatic
        fun builder(): LogCat = LogCat()
    }
}