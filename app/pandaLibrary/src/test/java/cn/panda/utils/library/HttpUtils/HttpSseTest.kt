package cn.panda.utils.library.HttpUtils

import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H1-4 验收：SSE 解析与重连语义。
 */
class HttpSseTest : HttpTestSupport() {

    private fun sseResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body)

    @Test(timeout = 20_000)
    fun multilineDataIsJoinedWithNewline() {
        server.enqueue(
            sseResponse(
                """
                data: line1
                data: line2

                data: single

                """.trimIndent()
            )
        )

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()
        http.sse(url("/multi"))
            .onEvent { events.add(it) }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(listOf("line1\nline2", "single"), events.toList())
        assertEquals(1, probe.completedTimes)
    }

    @Test(timeout = 20_000)
    fun commentsAndUnknownFieldsAreIgnored() {
        server.enqueue(
            sseResponse(
                ": keep-alive\n" +
                    "id: 42\n" +
                    "event: message\n" +
                    "retry: 100\n" +
                    "data: payload\n\n"
            )
        )

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()
        http.sse(url("/fields"))
            .onEvent { events.add(it) }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(listOf("payload"), events.toList())
    }

    @Test(timeout = 20_000)
    fun crlfStreamIsParsed() {
        server.enqueue(sseResponse("data: a\r\n\r\ndata: b\r\n\r\n"))

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()
        http.sse(url("/crlf"))
            .onEvent { events.add(it) }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(listOf("a", "b"), events.toList())
    }

    @Test(timeout = 20_000)
    fun eventCallbackExceptionDoesNotBreakStream() {
        server.enqueue(sseResponse("data: first\n\ndata: second\n\n"))

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()
        http.sse(url("/boom"))
            .onEvent {
                events.add(it)
                if (it == "first") throw IllegalStateException("bad listener")
            }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(listOf("first", "second"), events.toList())
        assertFalse("事件回调异常不得让流失败", probe.failed)
    }

    @Test(timeout = 20_000)
    fun cancelReportsOnCancelAndNeverReconnects() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: first\n\n")
                .setBodyDelay(5, TimeUnit.SECONDS)
        )

        val cancels = AtomicInteger(0)
        val done = CountDownLatch(1)

        val request = http.sse(url("/slow-sse"))
            .reconnect(3, 50)
            .onCancel { cancels.incrementAndGet() }
            .onComplete { done.countDown() }
        request.execute()

        takeRequest()
        Thread.sleep(300)
        request.cancel()

        assertTrue("取消后未收尾", done.await(5, TimeUnit.SECONDS))
        Thread.sleep(300)

        assertEquals(1, cancels.get())
        assertEquals("取消不得触发重连", 1, server.requestCount)
    }

    @Test(timeout = 20_000)
    fun connectionErrorIsRetried() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("nope"))
        server.enqueue(sseResponse("data: recovered\n\n"))

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()
        http.sse(url("/retry"))
            .reconnect(2, 50)
            .onEvent { events.add(it) }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(listOf("recovered"), events.toList())
        assertEquals("首次失败后应重连一次", 2, server.requestCount)
    }

    @Test(timeout = 20_000)
    fun retriesExhaustedReportsFailure() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500).setBody("nope")) }

        val probe = CallbackProbe()
        http.sse(url("/dead"))
            .reconnect(2, 20)
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertTrue(probe.failed)
        assertEquals(-1, probe.failureCode)
        assertEquals("1 次初始 + 2 次重试", 3, server.requestCount)
    }
}
