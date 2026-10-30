package cn.panda.utils.library.HttpUtils

import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * H1-6 验收：请求构建与传输细节。
 *
 * 覆盖：
 * 1. `Connection: close` 对所有方法（不只 GET）都真正写进请求头；
 * 2. `asSse()` 派生时回调配置一起转发；
 * 3. 流式读取按块交付、字节无损、`onSuccess` / `onComplete` 各一次。
 */
class HttpTransportTest : HttpTestSupport() {

    @Test(timeout = 15_000)
    fun postCloseConnectionSendsHeader() {
        enqueue(code = 200, body = "ok")

        val probe = CallbackProbe()
        http.post(url("/post-keep"))
            .json("""{"a":1}""")
            .closeConnection(true)
            .record(probe)
            .execute()
        probe.requireComplete()

        val recorded = takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("close", recorded.getHeader("Connection"))
    }

    @Test(timeout = 15_000)
    fun asSseForwardsCallbacks() {
        enqueue(code = 200, body = "data: one\n\n", contentType = "text/event-stream")

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()

        val sse = http.get(url("/derived"))
            .header("X-From", "get")
            .query("t", "1")
            .asSse()
            .onEvent { events.add(it) }
        sse.record(probe).execute()

        probe.requireComplete(10)
        assertEquals("asSse() 必须保留 onEvent 之外的通用回调", 1, probe.completedTimes)
        assertEquals(listOf("one"), events.toList())

        val recorded = takeRequest()
        assertEquals("get", recorded.getHeader("X-From"))
        assertEquals("/derived?t=1", recorded.path)
    }

    @Test(timeout = 20_000)
    fun streamDeliversExactBytesAndCompletesOnce() {
        val payload = ByteArray(20_000) { (it % 251).toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(okio.Buffer().write(payload))
        )

        val chunks = CopyOnWriteArrayList<ByteArray>()
        val lastFlags = CopyOnWriteArrayList<Boolean>()
        val completions = CopyOnWriteArrayList<String>()
        val done = CountDownLatch(1)

        http.get(url("/exact"))
            .stream(true)
            .onDataChunk { data, isLast ->
                chunks.add(data)
                lastFlags.add(isLast)
            }
            .onSuccess { _, _ -> completions.add("success") }
            .onComplete {
                completions.add("complete")
                done.countDown()
            }
            .execute()

        assertTrue("流式读取未完成", done.await(15, TimeUnit.SECONDS))

        val actual = chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        assertTrue("流式读取内容不一致（size=${actual.size}）", payload.contentEquals(actual))
        assertEquals("只有最后一块可以标记 isLast", 1, lastFlags.count { it })
        assertTrue("最后一块必须是 isLast", lastFlags.last())
        assertEquals("回调顺序应为 success → complete", listOf("success", "complete"), completions.toList())
    }

    @Test(timeout = 15_000)
    fun streamOnNon2xxFallsBackToFailure() {
        enqueue(code = 503, body = "maintenance")

        val probe = CallbackProbe()
        http.get(url("/broken"))
            .stream(true)
            .onDataChunk { _, _ -> }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(503, probe.failureCode)
        assertEquals(1, probe.completedTimes)
    }
}
