package cn.panda.utils.app

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 测试台内置的本地回环 HTTP 服务（127.0.0.1 随机端口）。
 *
 * 只用于演示 HttpUtils 交互测试：支持 /echo、/download（Range/HEAD）、/upload、
 * /stream（chunked）、/sse、/slow、/redirect、/status、/cookie/set。
 * 不依赖任何第三方 Web 框架，不监听外网地址。
 */
class LocalHttpServer {

    private data class LocalRequest(
        val method: String,
        val target: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, List<String>>,
        val body: ByteArray
    )

    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    @Volatile
    private var running = false
    @Volatile
    private var boundPort = 0

    val port: Int get() = boundPort
    val isRunning: Boolean get() = running
    val baseUrl: String get() = if (boundPort > 0) "http://127.0.0.1:$boundPort" else ""

    fun start(): Int = synchronized(lock) {
        if (running) return boundPort
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        boundPort = socket.localPort
        serverSocket = socket
        running = true
        val pool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "LocalHttp-${THREAD_SEQ.incrementAndGet()}").apply { isDaemon = true }
        }
        executor = pool
        pool.execute { acceptLoop(socket) }
        boundPort
    }

    fun stop() = synchronized(lock) {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: SocketException) {
                break
            } catch (e: IOException) {
                if (!running) break
                continue
            }
            runCatching { executor?.execute { handle(client) } }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 20_000
            socket.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                val output = BufferedOutputStream(s.getOutputStream())
                val request = readRequest(input) ?: return
                try {
                    route(request, output, s)
                    output.flush()
                } catch (e: SocketException) {
                    // 客户端主动取消 / 断开
                } catch (e: IOException) {
                    // 连接已断开
                } catch (e: Throwable) {
                    runCatching {
                        writeResponse(
                            output,
                            500,
                            listOf("Content-Type" to "text/plain; charset=utf-8"),
                            "本地服务处理失败：${e.javaClass.simpleName}: ${e.message}".toByteArray(Charsets.UTF_8)
                        )
                    }
                }
            }
        } catch (_: Throwable) {
            runCatching { socket.close() }
        }
    }

    private fun readRequest(input: InputStream): LocalRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase()
        var target = parts[1]
        if (target.startsWith("http://") || target.startsWith("https://")) {
            // 兼容绝对形式请求行
            val schemeEnd = target.indexOf("://") + 3
            val slash = target.indexOf('/', schemeEnd)
            target = if (slash >= 0) target.substring(slash) else "/"
        }
        val headers = LinkedHashMap<String, MutableList<String>>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            headers.getOrPut(name) { mutableListOf() }.add(value)
        }
        val headerSnapshot = headers.mapValues { it.value.toList() }
        val body = when {
            headerSnapshot["transfer-encoding"]?.any { it.contains("chunked", ignoreCase = true) } == true ->
                readChunkedBody(input)
            else -> {
                val length = headerSnapshot["content-length"]?.firstOrNull()?.trim()?.toLongOrNull() ?: 0L
                readExact(input, length.coerceIn(0L, MAX_BODY_BYTES.toLong()).toInt())
            }
        }
        val rawPath = target.substringBefore('?').ifBlank { "/" }
        val rawQuery = target.substringAfter('?', "")
        return LocalRequest(
            method = method,
            target = target,
            path = rawPath,
            query = parseQuery(rawQuery),
            headers = headerSnapshot,
            body = body
        )
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString("UTF-8")
            }
            if (b == '\n'.code) break
            if (b == '\r'.code) continue
            out.write(b)
        }
        return out.toString("UTF-8")
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(out, offset, count - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == count) out else out.copyOf(offset)
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: break
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size == 0) {
                // 读走 trailer 直到空行
                while (true) {
                    val trailer = readLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            val total = out.size() + size
            if (total > MAX_BODY_BYTES) break
            val chunk = readExact(input, size)
            out.write(chunk)
            // 吃掉 chunk 后的 CRLF
            readLine(input)
        }
        return out.toByteArray()
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        raw.split('&').forEach { part ->
            if (part.isEmpty()) return@forEach
            val index = part.indexOf('=')
            val key = decode(if (index >= 0) part.substring(0, index) else part)
            val value = decode(if (index >= 0) part.substring(index + 1) else "")
            result[key] = value
        }
        return result
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun route(req: LocalRequest, out: OutputStream, socket: Socket) {
        when (req.path) {
            "/echo" -> handleEcho(req, out)
            "/status" -> handleStatus(req, out)
            "/redirect" -> handleRedirect(req, out)
            "/slow" -> handleSlow(req, out)
            "/download" -> handleDownload(req, out, socket)
            "/stream" -> handleStream(req, out)
            "/sse" -> handleSse(req, out)
            "/upload" -> handleEcho(req, out)
            "/cookie/set" -> handleCookieSet(req, out)
            else -> {
                val body = buildString {
                    appendLine("404 - 本地测试服务没有该路径：${req.path}")
                    appendLine("可用路径：/echo /status /redirect /slow /download /stream /sse /upload /cookie/set")
                }
                writeResponse(
                    out,
                    404,
                    listOf("Content-Type" to "text/plain; charset=utf-8"),
                    body.toByteArray(Charsets.UTF_8),
                    headOnly = req.method == "HEAD"
                )
            }
        }
    }

    private fun handleEcho(req: LocalRequest, out: OutputStream) {
        val code = req.query["status"]?.toIntOrNull()?.coerceIn(100, 599) ?: 200
        val obj = JSONObject()
        obj.put("method", req.method)
        obj.put("target", req.target)
        obj.put("path", req.path)
        obj.put("query", JSONObject(req.query))
        val headersJson = JSONObject()
        req.headers.forEach { (name, values) ->
            headersJson.put(name, values.joinToString(", "))
        }
        obj.put("headers", headersJson)
        obj.put("bodyBytes", req.body.size)
        val preview = String(req.body, Charsets.UTF_8)
        obj.put(
            "bodyPreview",
            if (preview.length > 2000) preview.take(2000) + "\n...[truncated ${preview.length - 2000} chars]" else preview
        )
        obj.put("serverTime", System.currentTimeMillis())
        val headers = mutableListOf(
            "Content-Type" to "application/json; charset=utf-8",
            "X-Echo-Method" to req.method,
            "X-Local-Server" to "PandaTest/1.0"
        )
        if (req.query["setCookie"] == "1") {
            headers += "Set-Cookie" to "panda_session=abc123; Path=/; Max-Age=3600; HttpOnly"
        }
        val body = obj.toString(2).toByteArray(Charsets.UTF_8)
        writeResponse(out, code, headers, body, headOnly = req.method == "HEAD")
    }

    private fun handleStatus(req: LocalRequest, out: OutputStream) {
        val code = req.query["code"]?.toIntOrNull()?.coerceIn(100, 599) ?: 404
        val body = req.query["body"] ?: "模拟错误响应：$code ${reasonPhrase(code)}"
        val headers = listOf(
            "Content-Type" to (req.query["type"] ?: "text/plain; charset=utf-8"),
            "X-Simulated-Status" to code.toString()
        )
        writeResponse(out, code, headers, body.toByteArray(Charsets.UTF_8), headOnly = req.method == "HEAD")
    }

    private fun handleRedirect(req: LocalRequest, out: OutputStream) {
        val code = req.query["code"]?.toIntOrNull()
            ?.takeIf { it in listOf(301, 302, 303, 307, 308) } ?: 302
        val to = req.query["to"] ?: "/echo"
        val body = "重定向：$code -> $to".toByteArray(Charsets.UTF_8)
        writeResponse(
            out,
            code,
            listOf(
                "Location" to to,
                "Content-Type" to "text/plain; charset=utf-8",
                "X-Redirect-From" to "local-loopback"
            ),
            body,
            headOnly = req.method == "HEAD"
        )
    }

    private fun handleSlow(req: LocalRequest, out: OutputStream) {
        val ms = (req.query["ms"]?.toLongOrNull() ?: 3000L).coerceIn(0L, 60_000L)
        val deadline = System.currentTimeMillis() + ms
        while (running && System.currentTimeMillis() < deadline) {
            val remain = deadline - System.currentTimeMillis()
            if (remain <= 0) break
            try {
                Thread.sleep(minOf(100L, remain))
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        val body = JSONObject()
            .put("slow", true)
            .put("requestedMs", ms)
            .put("method", req.method)
            .put("path", req.path)
            .put("serverTime", System.currentTimeMillis())
            .toString(2)
            .toByteArray(Charsets.UTF_8)
        writeResponse(
            out,
            200,
            listOf("Content-Type" to "application/json; charset=utf-8", "X-Slow-Ms" to ms.toString()),
            body,
            headOnly = req.method == "HEAD"
        )
    }

    private fun handleDownload(req: LocalRequest, out: OutputStream, socket: Socket) {
        val size = (req.query["size"]?.toLongOrNull() ?: 1_048_576L).coerceIn(1L, MAX_DOWNLOAD_BYTES)
        val seed = req.query["seed"]?.toIntOrNull() ?: 7
        val rangeHeader = req.headers["range"]?.firstOrNull()
        val range = parseRange(rangeHeader, size)
        if (rangeHeader != null && range == null) {
            writeResponse(
                out,
                416,
                listOf(
                    "Content-Range" to "bytes */$size",
                    "Accept-Ranges" to "bytes",
                    "Content-Type" to "text/plain; charset=utf-8"
                ),
                "Range 不合法".toByteArray(Charsets.UTF_8),
                headOnly = req.method == "HEAD"
            )
            return
        }
        if (req.method == "HEAD") {
            val headers = mutableListOf(
                "Content-Type" to "application/octet-stream",
                "Accept-Ranges" to "bytes",
                "Content-Disposition" to "attachment; filename=\"panda-test-$size.bin\""
            )
            if (range != null) {
                headers += "Content-Range" to "bytes ${range.first}-${range.last}/$size"
            }
            writeHead(out, if (range != null) 206 else 200, headers, contentLength = size)
            return
        }
        val start: Long
        val end: Long
        val code: Int
        if (range != null) {
            start = range.first
            end = range.last
            code = 206
        } else {
            start = 0
            end = size - 1
            code = 200
        }
        val length = end - start + 1
        val headers = mutableListOf(
            "Content-Type" to "application/octet-stream",
            "Accept-Ranges" to "bytes",
            "Content-Disposition" to "attachment; filename=\"panda-test-$size.bin\""
        )
        if (code == 206) headers += "Content-Range" to "bytes $start-$end/$size"
        writeHead(out, code, headers, contentLength = length)
        val buffer = ByteArray(8192)
        var pos = start
        while (pos <= end) {
            if (!running || socket.isClosed) return
            val count = minOf(buffer.size.toLong(), end - pos + 1).toInt()
            for (i in 0 until count) {
                val index = pos + i
                buffer[i] = (((index * 31L + seed) % 251L).toInt()).toByte()
            }
            out.write(buffer, 0, count)
            pos += count
        }
        out.flush()
    }

    private fun parseRange(header: String?, size: Long): LongRange? {
        if (header == null) return null
        val value = header.trim()
        if (!value.startsWith("bytes=")) return null
        val spec = value.removePrefix("bytes=").substringBefore(',')
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startText = spec.substring(0, dash).trim()
        val endText = spec.substring(dash + 1).trim()
        if (startText.isEmpty() && endText.isEmpty()) return null
        if (startText.isEmpty()) {
            val suffix = endText.toLongOrNull() ?: return null
            if (suffix <= 0) return null
            val start = (size - suffix).coerceAtLeast(0L)
            return start..(size - 1)
        }
        val start = startText.toLongOrNull() ?: return null
        if (start < 0 || start >= size) return null
        val end = if (endText.isEmpty()) size - 1 else (endText.toLongOrNull() ?: return null)
        if (end < start) return null
        return start..end.coerceAtMost(size - 1)
    }

    private fun handleStream(req: LocalRequest, out: OutputStream) {
        val chunks = (req.query["chunks"]?.toIntOrNull() ?: 5).coerceIn(1, 1000)
        val chunkSize = (req.query["size"]?.toIntOrNull() ?: 1024).coerceIn(1, MAX_STREAM_CHUNK)
        val intervalMs = (req.query["intervalMs"]?.toLongOrNull() ?: 120L).coerceIn(0L, 10_000L)
        writeHead(
            out,
            200,
            listOf(
                "Content-Type" to "text/plain; charset=utf-8",
                "Transfer-Encoding" to "chunked",
                "X-Stream-Chunks" to chunks.toString(),
                "X-Stream-Chunk-Size" to chunkSize.toString()
            ),
            contentLength = null
        )
        out.flush()
        for (index in 0 until chunks) {
            if (!running) return
            val marker = "chunk#$index|"
            val payload = ByteArray(chunkSize)
            val markerBytes = marker.toByteArray(Charsets.UTF_8)
            for (i in 0 until chunkSize) {
                payload[i] = if (i < markerBytes.size) markerBytes[i]
                else ('a' + (index % 26)).code.toByte()
            }
            out.write("${chunkSize.toString(16)}\r\n".toByteArray(Charsets.UTF_8))
            out.write(payload)
            out.write("\r\n".toByteArray(Charsets.UTF_8))
            out.flush()
            if (intervalMs > 0 && index < chunks - 1) {
                try {
                    Thread.sleep(intervalMs)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
        out.write("0\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun handleSse(req: LocalRequest, out: OutputStream) {
        val count = (req.query["count"]?.toIntOrNull() ?: 5).coerceIn(1, 1000)
        val intervalMs = (req.query["intervalMs"]?.toLongOrNull() ?: 400L).coerceIn(0L, 10_000L)
        val sendDone = req.query["done"] != "0"
        val prefix = req.query["prefix"] ?: "hello panda"
        val lastEventId = req.headers["last-event-id"]?.firstOrNull()?.toIntOrNull() ?: 0
        writeHead(
            out,
            200,
            listOf(
                "Content-Type" to "text/event-stream; charset=utf-8",
                "Cache-Control" to "no-cache",
                "X-Accel-Buffering" to "no",
                "X-SSE-Count" to count.toString()
            ),
            contentLength = null
        )
        out.flush()
        for (index in 1..count) {
            if (!running) return
            val seq = lastEventId + index
            val data = JSONObject()
                .put("seq", seq)
                .put("message", "$prefix #$seq")
                .put("time", System.currentTimeMillis())
                .toString()
            val frame = buildString {
                append("id: ").append(seq).append('\n')
                append("event: message\n")
                append("data: ").append(data).append('\n')
                append("retry: 1500\n\n")
            }
            out.write(frame.toByteArray(Charsets.UTF_8))
            out.flush()
            if (intervalMs > 0 && index < count) {
                try {
                    Thread.sleep(intervalMs)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
        if (sendDone) {
            out.write("data: [DONE]\n\n".toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }

    private fun handleCookieSet(req: LocalRequest, out: OutputStream) {
        val headers = listOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Set-Cookie" to "panda_session=token-${System.currentTimeMillis() % 100000}; Path=/; Max-Age=3600"
        )
        val body = JSONObject()
            .put("cookieSet", true)
            .put("hint", "再次请求 /echo，服务端回显的 headers.cookie 会带上该 Cookie")
            .toString(2)
            .toByteArray(Charsets.UTF_8)
        writeResponse(out, 200, headers, body, headOnly = req.method == "HEAD")
    }

    private fun writeResponse(
        out: OutputStream,
        code: Int,
        headers: List<Pair<String, String>>,
        body: ByteArray,
        headOnly: Boolean = false
    ) {
        val hasLengthHeader = headers.any { it.first.equals("Content-Length", ignoreCase = true) }
        val hasTransferEncoding = headers.any { it.first.equals("Transfer-Encoding", ignoreCase = true) }
        val contentLength = if (hasLengthHeader || hasTransferEncoding) null else body.size.toLong()
        writeHead(out, code, headers, contentLength)
        if (!headOnly) {
            out.write(body)
            out.flush()
        }
    }

    private fun writeHead(
        out: OutputStream,
        code: Int,
        headers: List<Pair<String, String>>,
        contentLength: Long?
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reasonPhrase(code)).append("\r\n")
        if (contentLength != null) {
            sb.append("Content-Length: ").append(contentLength).append("\r\n")
        }
        headers.forEach { (name, value) ->
            sb.append(name).append(": ").append(value).append("\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun reasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        206 -> "Partial Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        303 -> "See Other"
        304 -> "Not Modified"
        307 -> "Temporary Redirect"
        308 -> "Permanent Redirect"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        416 -> "Range Not Satisfiable"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        else -> "Status"
    }

    companion object {
        private const val MAX_BODY_BYTES = 16 * 1024 * 1024
        private const val MAX_DOWNLOAD_BYTES = 32L * 1024 * 1024
        private const val MAX_STREAM_CHUNK = 1024 * 1024
        private val THREAD_SEQ = AtomicInteger(0)
    }
}
