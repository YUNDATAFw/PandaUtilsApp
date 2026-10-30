package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.response.HttpResponse
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * H2-1 验收：完整响应模型 + 成功判定（D3 / D9）。
 *
 * 覆盖：
 * 1. `onResponse` 能拿到响应头 / contentType / body / 耗时；
 * 2. 非 2xx 的错误体（errorBody）可读，最多 1MB；
 * 3. 默认 200..299 成功，`strictSuccess()` / `successCodes()` / `successWhen{}` 可自定义；
 * 4. 旧回调（`onSuccess(code, body)` / `onFailure(code, error)`）行为不变。
 */
class HttpResponseTest : HttpTestSupport() {

    @Test(timeout = 15_000)
    fun onResponseExposesHeadersAndBody() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json; charset=utf-8")
                .setHeader("X-Trace", "abc")
                .setBody("""{"ok":true}""")
        )

        val snapshot = AtomicReference<HttpResponse?>()
        val done = CountDownLatch(1)
        val probe = CallbackProbe()

        http.get(url("/resp"))
            .onResponse { response ->
                snapshot.set(response)
                done.countDown()
            }
            .record(probe)
            .execute()

        assertTrue("onResponse 未触发", done.await(10, TimeUnit.SECONDS))
        probe.requireComplete(10)

        val response = snapshot.get()
        assertNotNull(response)
        assertEquals(200, response!!.code)
        assertTrue(response.isSuccessful)
        assertEquals("abc", response.header("X-Trace"))
        assertEquals("响应头查询应大小写不敏感", "abc", response.header("x-trace"))
        assertEquals("application/json; charset=utf-8", response.contentType)
        assertEquals("""{"ok":true}""", response.string)
        assertNotNull(response.bytes)
        assertTrue(response.bytes!!.isNotEmpty())
        assertNull(response.errorBody)
        assertTrue("耗时应为非负", response.elapsedMs >= 0)
        assertEquals(200, probe.successCode)
    }

    @Test(timeout = 15_000)
    fun failureCarriesErrorBody() {
        enqueue(code = 404, body = """{"error":"not-found"}""", contentType = "application/json")

        val failureCode = AtomicInteger(Int.MIN_VALUE)
        val failureBody = AtomicReference<String?>()
        val failureMessage = AtomicReference<String?>()
        val snapshot = AtomicReference<HttpResponse?>()
        val done = CountDownLatch(1)

        http.get(url("/missing"))
            .onFailure { code, error, body, _ ->
                failureCode.set(code)
                failureMessage.set(error)
                failureBody.set(body)
            }
            .onResponse { response -> snapshot.set(response) }
            .onComplete { done.countDown() }
            .execute()

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(404, failureCode.get())
        assertNotNull(failureMessage.get())
        assertTrue("错误体必须透传给失败回调", failureBody.get()!!.contains("not-found"))

        val response = snapshot.get()
        assertNotNull("失败也必须派发 onResponse", response)
        assertEquals(404, response!!.code)
        assertFalse(response.isSuccessful)
        assertTrue(response.errorBody!!.contains("not-found"))
        assertEquals(response.errorBody, response.string)
    }

    @Test(timeout = 15_000)
    fun defaultSuccessRangeAccepts2xx() {
        enqueue(code = 201, body = "created")
        enqueue(code = 204)

        val first = CallbackProbe()
        http.get(url("/created")).record(first).execute()
        first.requireComplete(10)

        val second = CallbackProbe()
        http.get(url("/nocontent")).record(second).execute()
        second.requireComplete(10)

        assertTrue("201 属于 2xx，应算成功", first.succeeded)
        assertEquals(201, first.successCode)
        assertTrue("204 属于 2xx，应算成功", second.succeeded)
        assertEquals(204, second.successCode)
    }

    @Test(timeout = 15_000)
    fun strictSuccessOnlyAccepts200() {
        enqueue(code = 201, body = "created")

        val probe = CallbackProbe()
        http.get(url("/created")).strictSuccess().record(probe).execute()
        probe.requireComplete(10)

        assertTrue("strictSuccess() 下 201 应算失败", probe.failed)
        assertFalse(probe.succeeded)
        assertEquals(201, probe.failureCode)
    }

    @Test(timeout = 15_000)
    fun successCodesAcceptsCustomSet() {
        enqueue(code = 202, body = "accepted")

        val probe = CallbackProbe()
        http.get(url("/accepted")).successCodes(200, 202).record(probe).execute()
        probe.requireComplete(10)

        assertTrue(probe.succeeded)
        assertEquals(202, probe.successCode)
    }

    @Test(timeout = 15_000)
    fun successWhenUsesCustomPredicate() {
        enqueue(code = 404, body = "missing")

        val probe = CallbackProbe()
        http.get(url("/missing")).successWhen { code -> code == 404 }.record(probe).execute()
        probe.requireComplete(10)

        assertTrue("自定义判定命中时应算成功", probe.succeeded)
        assertEquals(404, probe.successCode)
    }

    @Test(timeout = 20_000)
    fun errorBodyIsTruncatedAtOneMegabyte() {
        val big = "x".repeat(2 * 1024 * 1024)
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setHeader("Content-Type", "text/plain; charset=utf-8")
                .setBody(big)
        )

        val failureBody = AtomicReference<String?>()
        val done = CountDownLatch(1)

        http.get(url("/boom"))
            .onFailure { _, _, body, _ -> failureBody.set(body) }
            .onComplete { done.countDown() }
            .execute()

        assertTrue(done.await(15, TimeUnit.SECONDS))
        val text = failureBody.get()
        assertNotNull(text)
        assertTrue(
            "错误体应被截断到 1MB 左右（实际 ${text!!.length}）",
            text.length <= 1024 * 1024 + 64
        )
        assertTrue("截断后应带标记", text.contains("[truncated]"))
    }

    @Test(timeout = 15_000)
    fun responseEventIsDispatchedOnce() {
        enqueue(code = 200, body = "ok")

        val counter = AtomicInteger(0)
        val done = CountDownLatch(1)

        http.get(url("/once"))
            .onResponse { counter.incrementAndGet() }
            .onComplete { done.countDown() }
            .execute()

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals("onResponse 必须恰好一次", 1, counter.get())
    }
}
