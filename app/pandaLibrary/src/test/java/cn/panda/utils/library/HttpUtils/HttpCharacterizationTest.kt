package cn.panda.utils.library.HttpUtils

import okhttp3.mockwebserver.MockResponse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H0-2 Characterization 测试：把**当前**行为固定下来。
 *
 * 这些用例在 H1/H2 重构后大部分必须继续通过；若某条语义被**故意**改变，
 * 需要连同断言一起改，并在提交信息里写明对应决策（D9 / D10 / H1-x）。
 *
 * 覆盖：GET 200、GET 404（丢 body）、header/query 透传、cancel、
 * json(Map) 请求体、单线程下载、SSE data 解析。
 */
class HttpCharacterizationTest : HttpTestSupport() {

    // ---------------------------------------------------------------- GET 200

    @Test(timeout = 15_000)
    fun get200DeliversCodeAndBodyAndCompletesExactlyOnce() {
        enqueue(code = 200, body = """{"ok":true}""", contentType = "application/json; charset=utf-8")

        val probe = CallbackProbe()
        http.get(url("/api/user"))
            .header("X-Trace", "t-1")
            .query("id", "42")
            .query("lang", "zh")
            .record(probe)
            .execute()
        probe.requireComplete()

        assertEquals(200, probe.successCode)
        assertEquals("""{"ok":true}""", probe.successBody)
        assertFalse(probe.failed)
        assertEquals("onComplete 必须恰好一次", 1, probe.completedTimes)
        assertTrue("onStart 必须先于成功回调", probe.wasStarted)

        val recorded = takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/api/user?id=42&lang=zh", recorded.path)
        assertEquals("t-1", recorded.getHeader("X-Trace"))
    }

    // ---------------------------------------------------------------- GET 404

    /**
     * 现状：非 2xx 走 onFailure，且只拿到 `response.message`，服务端 body 被丢弃。
     * H2-1（D3）会新增带 errorBody 的重载，届时本断言改为「能读到 not-found」。
     */
    @Test(timeout = 15_000)
    fun get404GoesToFailureAndLosesServerBody() {
        enqueue(code = 404, body = """{"error":"not-found"}""", contentType = "application/json")

        val probe = CallbackProbe()
        http.get(url("/api/missing")).record(probe).execute()
        probe.requireComplete()

        assertEquals(404, probe.failureCode)
        assertFalse(probe.succeeded)
        // 当前实现把 `response.message`（HTTP reason phrase）当作错误信息，
        // 服务端返回的 {"error":"not-found"} 完全丢弃 —— 这是 H2-1 要修的点。
        assertEquals("Client Error", probe.failureMessage)
        assertFalse(
            "错误体不应出现在 message 里（现状就是拿不到）",
            (probe.failureMessage ?: "").contains("not-found")
        )
        assertEquals(1, probe.completedTimes)
    }

    // ---------------------------------------------------------------- cancel

    /**
     * 现状（D10 要改的点）：没有 `onCancel`，取消会伪装成 `onFailure(-1, "Canceled")`，
     * 调用方无法区分「网络错误」和「用户主动取消」。
     */
    @Test(timeout = 20_000)
    fun cancelIsReportedAsFailureWithMinusOne() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("slow")
                .setBodyDelay(3, TimeUnit.SECONDS)
        )

        val probe = CallbackProbe()
        val request = http.get(url("/slow")).record(probe)
        request.execute()

        takeRequest() // 请求已到达服务端 → Call 一定已建立
        request.cancel()
        probe.requireComplete(10)

        assertEquals(-1, probe.failureCode)
        // 消息可能是 "Canceled" 或 "Socket closed"（取决于 OkHttp 取消时机），
        // 关键语义是：取消被伪装成 onFailure(-1)，调用方无法区分。
        assertFalse(probe.failureMessage.isNullOrBlank())
        assertFalse(probe.succeeded)
        assertEquals(1, probe.completedTimes)
    }

    // ---------------------------------------------------------------- json(Map)

    @Test(timeout = 15_000)
    fun postJsonMapSendsJsonBodyWithJsonContentType() {
        enqueue(code = 201, body = """{"id":7}""", contentType = "application/json")

        val probe = CallbackProbe()
        http.post(url("/api/user"))
            .json(mapOf("name" to "panda", "age" to 3))
            .record(probe)
            .execute()
        probe.requireComplete()

        // 现状：201 视为成功（OkHttp isSuccessful 覆盖 200..299），D9 保留该默认。
        assertEquals(201, probe.successCode)

        val recorded = takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("application/json; charset=utf-8", recorded.getHeader("Content-Type"))
        val body = JSONObject(recorded.body.readUtf8())
        assertEquals("panda", body.getString("name"))
        assertEquals(3, body.getInt("age"))
    }

    // ---------------------------------------------------------------- download

    @Test(timeout = 20_000)
    fun singleThreadDownloadWritesExactBytes() {
        val payload = "download-payload-".repeat(64)
        enqueue(code = 200, body = payload, contentType = "application/octet-stream")

        val target = File(tempDir, "payload.bin")
        val probe = CallbackProbe()
        val progress = CopyOnWriteArrayList<Pair<Long, Boolean>>()

        http.download(url("/file.bin"))
            .multiThread(1)
            .to(target)
            .onProgress { done, _, finished -> progress.add(done to finished) }
            .record(probe)
            .execute()
        probe.requireComplete(15)

        assertEquals(200, probe.successCode)
        assertTrue("下载文件不存在", target.exists())
        assertEquals(payload, target.readText())
        assertTrue("下载进度回调从未触发", progress.isNotEmpty())
        assertTrue("最后一次进度必须是 finished=true", progress.last().second)
    }

    // ---------------------------------------------------------------- SSE

    @Test(timeout = 20_000)
    fun sseDeliversDataLinesThenClosesOnce() {
        enqueue(
            code = 200,
            body = "data: hello\n\ndata: world\n\n",
            contentType = "text/event-stream"
        )

        val events = CopyOnWriteArrayList<String>()
        val closed = AtomicInteger(0)
        val closedLatch = CountDownLatch(1)
        val probe = CallbackProbe()

        http.sse(url("/events"))
            .onEvent { events.add(it) }
            .onClosed {
                closed.incrementAndGet()
                closedLatch.countDown()
            }
            .record(probe)
            .execute()

        assertTrue("SSE 未在 10s 内关闭", closedLatch.await(10, TimeUnit.SECONDS))
        probe.requireComplete(10)

        assertEquals(listOf("hello", "world"), events.toList())
        assertEquals("onClosed 必须恰好一次", 1, closed.get())
        assertEquals("onComplete 必须恰好一次", 1, probe.completedTimes)

        val recorded = takeRequest()
        assertEquals("text/event-stream", recorded.getHeader("Accept"))
    }

    // ---------------------------------------------------------------- SSE [DONE]

    @Test(timeout = 20_000)
    fun sseStopsAtDoneSentinel() {
        enqueue(
            code = 200,
            body = "data: a\n\ndata: [DONE]\n\ndata: never\n\n",
            contentType = "text/event-stream"
        )

        val events = CopyOnWriteArrayList<String>()
        val probe = CallbackProbe()
        http.sse(url("/events"))
            .onEvent { events.add(it) }
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals("收到 [DONE] 后必须停止派发", listOf("a"), events.toList())
    }

    // ---------------------------------------------------------------- 防御性断言

    @Test(timeout = 15_000)
    fun failureCallbackReceivesNonNullMessage() {
        enqueue(code = 500, body = "boom")

        val probe = CallbackProbe()
        http.get(url("/boom")).record(probe).execute()
        probe.requireComplete()

        assertEquals(500, probe.failureCode)
        assertNotNull(probe.failureMessage)
    }
}
