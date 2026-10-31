package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.sse.SseClient
import cn.panda.utils.library.HttpUtils.sse.SseConfig
import cn.panda.utils.library.HttpUtils.sse.SseEvent
import cn.panda.utils.library.HttpUtils.sse.SseParser
import cn.panda.utils.library.HttpUtils.sse.SseState
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H3-2 验收：SSE 事件模型 / 解析 / 客户端。
 */
class HttpSseClientTest : HttpTestSupport() {

    // ------------------------------------------------------------ 解析器

    @Test
    fun parserHandlesMultilineEventIdAndRetry() {
        val text = buildString {
            append("id: 1\n")
            append("event: greeting\n")
            append("data: hello\n")
            append("data: world\n")
            append("\n")
            append(": heartbeat\n")
            append("retry: 1500\n")
            append("data: second\n")
            append("\n")
        }

        val events = SseParser.parseAll(text)
        assertEquals(2, events.size)

        assertEquals("hello\nworld", events[0].data)
        assertEquals("greeting", events[0].event)
        assertEquals("1", events[0].id)

        assertEquals("second", events[1].data)
        assertEquals("message", events[1].event)
        assertEquals("id 应跨事件保留（Last-Event-ID 语义）", "1", events[1].id)
        assertEquals(1500L, events[1].retryMillis)
    }

    @Test
    fun parserIgnoresCommentsAndDispatchesTailWithoutBlankLine() {
        val events = SseParser.parseAll(": ping\n: ping\ndata: tail")
        assertEquals(1, events.size)
        assertEquals("tail", events.first().data)
    }

    @Test
    fun parserHandlesCrlfAndFieldWithoutColon() {
        val events = SseParser.parseAll("data\r\n\r\ndata\r\n\r\n")
        assertEquals(2, events.size)
        assertEquals("", events[0].data)
        assertEquals("", events[1].data)
    }

    @Test
    fun parserDoesNotDispatchEventWithoutData() {
        val events = SseParser.parseAll("event: only-type\nid: 9\n\n")
        assertTrue(events.isEmpty())
    }

    // ------------------------------------------------------------ 客户端

    @Test(timeout = 30_000)
    fun clientReceivesEventsAndClosesOnceOnEof() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "id: 1\nevent: greeting\ndata: hello\ndata: world\n\n" +
                        ": comment\n" +
                        "data: second\n\n"
                )
        )

        val events = CopyOnWriteArrayList<SseEvent>()
        val closedCount = AtomicInteger(0)
        val closed = CountDownLatch(1)
        val client = http.sseClient(url("/events"), SseConfig(maxRetries = 0))
            .onEvent { events.add(it) }
            .onClosed {
                closedCount.incrementAndGet()
                closed.countDown()
            }

        client.connect()
        assertTrue("SSE 未在 10s 内关闭", client.awaitClosed(10, TimeUnit.SECONDS))
        assertTrue("onClosed 未触发", closed.await(2, TimeUnit.SECONDS))

        assertEquals(2, events.size)
        assertEquals("hello\nworld", events[0].data)
        assertEquals("greeting", events[0].event)
        assertEquals("1", events[0].id)
        assertEquals("second", events[1].data)
        assertEquals("onClosed 应恰好一次", 1, closedCount.get())
        assertEquals(SseState.CLOSED, client.state)
        assertEquals("正常 EOF 不应重连", 1, server.requestCount)
        assertEquals("1", client.lastEventIdValue)
    }

    @Test(timeout = 30_000)
    fun doneSentinelEndsStreamWithoutReconnect() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: one\n\ndata: [DONE]\n\n")
        )

        val events = CopyOnWriteArrayList<SseEvent>()
        val client = http.sseClient(
            url("/done"),
            SseConfig(maxRetries = 5, retryIntervalMs = 10L)
        ).onEvent { events.add(it) }

        client.connect()
        assertTrue(client.awaitClosed(10, TimeUnit.SECONDS))

        assertEquals(1, events.size)
        assertEquals("one", events.first().data)
        assertEquals(1, server.requestCount)
        assertEquals(SseState.CLOSED, client.state)
    }

    @Test(timeout = 30_000)
    fun reconnectSendsLastEventId() {
        val requests = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (requests.incrementAndGet() == 1) {
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("id: 42\ndata: first\n\n")
                        // 声明的长度远大于实际 body：读完事件后连接中断
                        .setHeader("Content-Length", "4096")
                        .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                } else {
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("data: second\n\n")
                }
            }
        }

        val events = CopyOnWriteArrayList<SseEvent>()
        val client = http.sseClient(
            url("/resume"),
            SseConfig(maxRetries = 2, retryIntervalMs = 10L)
        ).onEvent { events.add(it) }

        client.connect()
        assertTrue("SSE 未在 10s 内关闭", client.awaitClosed(10, TimeUnit.SECONDS))

        assertEquals(2, requests.get())
        assertEquals(listOf("first", "second"), events.map { it.data })
        assertEquals(SseState.CLOSED, client.state)

        val first = takeRequest()
        val second = takeRequest()
        assertEquals(null, first.getHeader("Last-Event-ID"))
        assertEquals("断线重连必须带上 Last-Event-ID", "42", second.getHeader("Last-Event-ID"))
    }

    @Test(timeout = 30_000)
    fun cancelDoesNotReconnectAndClosesOnce() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: one\n\n")
                // 让连接保持打开，确保是“取消”而不是“正常 EOF”结束
                .setHeader("Content-Length", "4096")
                .setSocketPolicy(SocketPolicy.KEEP_OPEN)
        )

        val events = CopyOnWriteArrayList<SseEvent>()
        val closedCount = AtomicInteger(0)
        val client = http.sseClient(
            url("/cancel"),
            SseConfig(maxRetries = 3, retryIntervalMs = 10L)
        )
            .onEvent { events.add(it) }
            .onClosed { closedCount.incrementAndGet() }

        client.connect()
        awaitUntil("收到首个事件") { events.isNotEmpty() }
        client.cancel()

        assertTrue(client.awaitClosed(10, TimeUnit.SECONDS))
        assertEquals(SseState.CLOSED, client.state)
        assertEquals(1, closedCount.get())
        assertEquals("取消不应重连", 1, server.requestCount)
        assertEquals(listOf("one"), events.map { it.data })
    }

    @Test(timeout = 30_000)
    fun heartbeatTimeoutTriggersReconnect() {
        val requests = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (requests.incrementAndGet() == 1) {
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("data: one\n\n")
                        // 保持连接不结束：客户端会一直等后续数据，由心跳超时打断
                        .setHeader("Content-Length", "4096")
                        .setSocketPolicy(SocketPolicy.KEEP_OPEN)
                } else {
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("data: two\n\n")
                }
            }
        }

        val events = CopyOnWriteArrayList<SseEvent>()
        val client = http.sseClient(
            url("/heartbeat"),
            SseConfig(
                maxRetries = 3,
                retryIntervalMs = 10L,
                heartbeatTimeoutMs = 300L
            )
        ).onEvent { events.add(it) }

        client.connect()
        assertTrue(client.awaitClosed(10, TimeUnit.SECONDS))

        assertEquals(2, requests.get())
        assertEquals(listOf("one", "two"), events.map { it.data })
        assertEquals(SseState.CLOSED, client.state)
    }

    @Test(timeout = 30_000)
    fun nonSuccessResponseIsReportedAndRetried() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: recovered\n\n")
        )

        val events = CopyOnWriteArrayList<SseEvent>()
        val errors = CopyOnWriteArrayList<Throwable>()
        val client = http.sseClient(
            url("/retry"),
            SseConfig(maxRetries = 2, retryIntervalMs = 10L)
        )
            .onEvent { events.add(it) }
            .onError { error, _ -> errors.add(error) }

        client.connect()
        assertTrue(client.awaitClosed(10, TimeUnit.SECONDS))

        assertEquals(1, errors.size)
        assertNotNull(errors.first())
        assertEquals(listOf("recovered"), events.map { it.data })
        assertEquals(SseState.CLOSED, client.state)
    }

    private fun awaitUntil(message: String, timeoutMs: Long = 5000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20L)
        }
        throw AssertionError("等待超时：$message")
    }
}
