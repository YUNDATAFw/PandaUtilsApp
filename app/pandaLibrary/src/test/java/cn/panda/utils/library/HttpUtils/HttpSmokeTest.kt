package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.download.DownloadConfig
import cn.panda.utils.library.HttpUtils.download.DownloadState
import cn.panda.utils.library.HttpUtils.sse.SseConfig
import cn.panda.utils.library.HttpUtils.sse.SseState
import cn.panda.utils.library.HttpUtils.websocket.WebSocketConfig
import cn.panda.utils.library.HttpUtils.websocket.WsState
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * H4-4 性能 / 稳定性冒烟。
 *
 * 与常规用例的区别：这里只验证「大吞吐 / 高频事件 / 断线重连」在真实网络栈下不会
 * 卡死、泄漏或内存爆炸，不断言具体耗时（CI 机器性能差异太大）。
 *
 * - 100MB 下载：不使用 `MockWebServer.setBody`（那需要把 100MB 放进堆内 `Buffer`），
 *   改用裸 `ServerSocket` 流式写出，客户端边收边落盘；
 * - SSE 1000 事件：验证解析器在长事件流下顺序与计数正确；
 * - WebSocket 断网重连：首次连接直接断链，会话自动退避重连并恢复。
 */
class HttpSmokeTest : HttpTestSupport() {

    // ------------------------------------------------------------ 100MB 下载

    @Test(timeout = 180_000)
    fun downloadsHundredMegabytesWithoutBufferingInMemory() {
        val payloadSize = 100L * 1024 * 1024
        val fill = 0x5A.toByte()
        val target = File(tempDir, "smoke-100mb.bin")

        StreamingDownloadServer(payloadSize, fill).use { local ->
            val startedAt = System.currentTimeMillis()
            val task = http.downloadTask(
                "http://127.0.0.1:${local.port}/big.bin",
                target,
                DownloadConfig(threadCount = 1, timeoutMinutes = 3)
            )

            assertTrue("100MB 下载应成功（state=${task.state}, error=${task.lastError}）", task.execute())
            val elapsedMs = System.currentTimeMillis() - startedAt

            assertEquals(DownloadState.COMPLETED, task.state)
            assertEquals("文件长度必须等于 Content-Length", payloadSize, target.length())
            assertEquals("进度应到总长度", payloadSize, task.downloadedSize)

            assertEquals("整文件 MD5 必须与期望一致", expectedMd5(payloadSize, fill), md5Of(target))

            val mbPerSecond = if (elapsedMs > 0) {
                payloadSize.toDouble() / 1024.0 / 1024.0 / (elapsedMs / 1000.0)
            } else {
                Double.MAX_VALUE
            }
            println("[smoke] 100MB download: ${elapsedMs}ms, %.1f MB/s".format(mbPerSecond))

            task.shutdown()
        }
    }

    // ------------------------------------------------------------ SSE 1000 事件

    @Test(timeout = 60_000)
    fun parsesThousandSseEventsInOrder() {
        val eventCount = 1000
        val body = buildString {
            for (index in 0 until eventCount) {
                append("id: $index\n")
                append("event: tick\n")
                append("data: event-$index\n")
                append("\n")
            }
        }
        enqueue(code = 200, body = body, contentType = "text/event-stream")

        val events = CopyOnWriteArrayList<String>()
        val ids = CopyOnWriteArrayList<String>()
        val closedCount = AtomicInteger(0)
        val closed = CountDownLatch(1)

        val client = http.sseClient(url("/sse-1000"), SseConfig(maxRetries = 0))
            .onEvent {
                events.add(it.data)
                it.id?.let(ids::add)
            }
            .onClosed {
                closedCount.incrementAndGet()
                closed.countDown()
            }

        client.connect()
        assertTrue("SSE 未在 20s 内关闭", client.awaitClosed(20, TimeUnit.SECONDS))
        assertTrue("onClosed 未触发", closed.await(5, TimeUnit.SECONDS))

        assertEquals("事件数量", eventCount, events.size)
        assertEquals("首个事件", "event-0", events.first())
        assertEquals("末个事件", "event-${eventCount - 1}", events.last())
        assertEquals("事件必须严格有序", (0 until eventCount).map { "event-$it" }, events.toList())
        assertEquals("id 数量", eventCount, ids.size)
        assertEquals("最后一个 id", "${eventCount - 1}", ids.last())
        assertEquals("onClosed 应恰好一次", 1, closedCount.get())
        assertEquals(SseState.CLOSED, client.state)
        assertEquals("正常 EOF 不应重连", 1, server.requestCount)
    }

    // ------------------------------------------------------------ WebSocket 断网重连

    @Test(timeout = 60_000)
    fun webSocketReconnectsAfterNetworkDrop() {
        val serverListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                webSocket.send("welcome-back")
            }
        }

        // 第一次请求直接断开（模拟断网）：OkHttp 拿不到 101，触发 onFailure → 退避重连
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().withWebSocketUpgrade(serverListener))

        val opened = CountDownLatch(1)
        val received = CountDownLatch(1)
        val sawReconnecting = AtomicBoolean(false)
        val message = CopyOnWriteArrayList<String>()

        val session = http.webSocketSession(
            wsUrl("/reconnect"),
            WebSocketConfig(maxRetries = 3, retryIntervalMs = 50L)
        )
            .onOpen { opened.countDown() }
            .onMessage {
                message.add(it)
                received.countDown()
            }
            .onStateChange { _, new ->
                if (new == WsState.RECONNECTING) sawReconnecting.set(true)
            }

        session.connect()
        assertTrue("重连后应建立连接", opened.await(20, TimeUnit.SECONDS))
        assertTrue("断网后应观察到 RECONNECTING", sawReconnecting.get())
        assertTrue("重连后应收到服务端消息", received.await(10, TimeUnit.SECONDS))
        assertEquals("welcome-back", message.first())
        assertEquals(WsState.CONNECTED, session.state)
        assertTrue("应至少发起两次握手", server.requestCount >= 2)

        session.shutdown()
        assertTrue(session.awaitClosed(5, TimeUnit.SECONDS))
        assertEquals(WsState.CLOSED, session.state)
    }

    private fun wsUrl(path: String): String = url(path).replaceFirst("http", "ws")

    // ------------------------------------------------------------ 工具

    private fun md5Of(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun expectedMd5(size: Long, fill: Byte): String {
        val digest = MessageDigest.getInstance("MD5")
        val chunk = ByteArray(64 * 1024) { fill }
        var remaining = size
        while (remaining > 0L) {
            val count = minOf(remaining, chunk.size.toLong()).toInt()
            digest.update(chunk, 0, count)
            remaining -= count
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 裸 HTTP/1.1 流式响应服务器：边写边发，不在服务端堆里攒 100MB。 */
    private class StreamingDownloadServer(
        private val totalBytes: Long,
        private val fill: Byte
    ) : Closeable {

        private val serverSocket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        private val thread = Thread({ serve() }, "smoke-http-server").apply {
            isDaemon = true
            start()
        }

        val port: Int get() = serverSocket.localPort

        private fun serve() {
            try {
                serverSocket.accept().use { socket ->
                    socket.soTimeout = 10_000
                    skipRequestHeaders(socket.getInputStream())
                    val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
                    out.write(
                        (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/octet-stream\r\n" +
                                "Content-Length: $totalBytes\r\n" +
                                "Connection: close\r\n" +
                                "\r\n"
                            ).toByteArray(Charsets.ISO_8859_1)
                    )
                    val chunk = ByteArray(64 * 1024) { fill }
                    var remaining = totalBytes
                    while (remaining > 0L) {
                        val count = minOf(remaining, chunk.size.toLong()).toInt()
                        out.write(chunk, 0, count)
                        remaining -= count
                    }
                    out.flush()
                }
            } catch (_: Exception) {
                // 客户端取消 / 关闭属于正常路径
            }
        }

        private fun skipRequestHeaders(input: InputStream) {
            var matched = 0
            while (matched < 4) {
                val value = input.read()
                if (value < 0) return
                matched = when {
                    matched == 0 && value == '\r'.code -> 1
                    matched == 1 && value == '\n'.code -> 2
                    matched == 2 && value == '\r'.code -> 3
                    matched == 3 && value == '\n'.code -> 4
                    value == '\r'.code -> 1
                    else -> 0
                }
            }
        }

        override fun close() {
            runCatching { serverSocket.close() }
            thread.join(3_000L)
        }
    }
}
