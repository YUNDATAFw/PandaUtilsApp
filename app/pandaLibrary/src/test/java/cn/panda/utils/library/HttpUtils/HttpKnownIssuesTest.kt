package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogCat.InterceptorType
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H0-3 已知缺陷登记表。
 *
 * 这里每一条 `@Ignore` 用例都对应审计报告里的一个 P0/P1 缺陷，
 * **断言写的是「修好之后应该成立的行为」**：
 * - 现在跑会失败，所以先 `@Ignore`；
 * - H1/H2 修完后删掉 `@Ignore`，用例即为验收；
 * - 若修复方式改变，只改这一个文件即可，不会散落在各处。
 *
 * 未写成用例的缺陷（难以确定性复现，仅记录）：
 * - **P0 / H1-1** `SimpleDateFormat` 实例被多线程共享（`LogCat.dateFormat`），并发格式化会错乱；
 * - **P0 / H1-2** 静态 `newCachedThreadPool()` 无上限、绕过 Dispatcher，无法限流；
 * - **P1 / H1-6** `stream()` 读完不关闭 `Response`（连接泄漏）：已随 H1-6 修复，靠 `response.close()` 保证；
 * - **P2 / H2-4** 反射组 JSON 会把 Kotlin 合成字段（如 `$stable`）写进请求体；
 * - **P2 / H4-3** `trustAllCertificates()` 无 debug 限制。
 */
class HttpKnownIssuesTest : HttpTestSupport() {

    // ============================================================ P0 · H1-1

    @Test(timeout = 10_000)
    fun sseMustNotBeBlockedByDetailedLogInterceptor() {
        enqueue(
            code = 200,
            body = "data: tick\n\n",
            contentType = "text/event-stream"
        )

        val loggingClient = HttpClient.create {
            addInterceptor(LogCat.builder().getInterceptor(InterceptorType.DETAILED))
        }
        val events = CopyOnWriteArrayList<String>()
        val done = CountDownLatch(1)
        val errors = AtomicInteger(0)

        loggingClient.sse(url("/events"))
            .onEvent { events.add(it) }
            .onComplete { done.countDown() }
            .onFailure { _, _ -> errors.incrementAndGet() }
            .execute()

        assertTrue("SSE 被日志拦截器阻塞（3s 未完成）", done.await(3, TimeUnit.SECONDS))
        assertEquals(listOf("tick"), events.toList())
        assertEquals(0, errors.get())
    }

    @Test(timeout = 15_000)
    fun binaryBodyMustSurviveLogInterceptor() {
        val payload = ByteArray(64 * 1024) { (it % 251).toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(okio.Buffer().write(payload))
        )

        val loggingClient = HttpClient.create {
            addInterceptor(LogCat.builder().getInterceptor(InterceptorType.BASIC))
        }
        val received = CopyOnWriteArrayList<ByteArray>()
        val done = CountDownLatch(1)

        loggingClient.get(url("/blob"))
            .stream(true)
            .onDataChunk { chunk, _ -> if (chunk.isNotEmpty()) received.add(chunk) }
            .onComplete { done.countDown() }
            .execute()

        assertTrue("流式读取未完成", done.await(10, TimeUnit.SECONDS))
        val actual = received.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        assertEquals("二进制内容被日志拦截器改写", payload.size, actual.size)
        assertTrue("字节内容不一致", payload.contentEquals(actual))
    }

    // ============================================================ P0 · H1-2

    @Test(timeout = 20_000)
    fun shutdownMustCancelInFlightRequests() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("slow")
                .setBodyDelay(5, TimeUnit.SECONDS)
        )

        val probe = CallbackProbe()
        http.get(url("/slow")).record(probe).execute()
        takeRequest()

        http.shutdown()
        // 修复后：shutdown 应立即 cancel 在途请求，2s 内走完回调。
        assertTrue("shutdown 后 2s 内回调未结束", probe.awaitComplete(2))
    }

    // ============================================================ P0 · H1-3

    /**
     * 用 Range 感知的 Dispatcher 替代队列响应。
     *
     * MockWebServer 的 `enqueue` 是「按请求到达顺序」分配响应的，多线程分片下
     * 请求顺序不确定，会导致 body 与分片错配。真实服务器是按 Range 返回对应切片，
     * 这里模拟同样的行为，测试才有确定性。
     */
    private fun serveRanges(content: String) {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", content.length)
                }
                val range = request.getHeader("Range")
                    ?: return MockResponse().setResponseCode(200).setBody(content)
                val match = Regex("""bytes=(\d+)-(\d+)""").find(range)
                    ?: return MockResponse().setResponseCode(416)
                val start = match.groupValues[1].toInt()
                val end = match.groupValues[2].toInt().coerceAtMost(content.length - 1)
                return MockResponse()
                    .setResponseCode(206)
                    .setBody(content.substring(start, end + 1))
            }
        }
    }

    @Test(timeout = 25_000)
    fun multiThreadDownloadMustForwardHeaders() {
        val payload = "0123456789abcdef"
        serveRanges(payload)

        val target = File(tempDir, "mt.bin")
        val probe = CallbackProbe()
        http.download(url("/mt.bin"))
            .header("Authorization", "Bearer token")
            .query("v", "1")
            .multiThread(2)
            .to(target)
            .record(probe)
            .execute()
        probe.requireComplete(20)

        assertEquals(payload, target.readText())

        val head = takeRequest()
        assertEquals("HEAD", head.method)
        assertEquals("Bearer token", head.getHeader("Authorization"))
        assertTrue("query 参数丢失", head.path?.contains("v=1") == true)
    }

    @Test(timeout = 25_000)
    fun multiThreadMergeMustTruncateTarget() {
        val payload = "0123456789"
        serveRanges(payload)
        val target = File(tempDir, "small.bin").apply { writeBytes(ByteArray(1024) { 'x'.code.toByte() }) }

        val probe = CallbackProbe()
        http.download(url("/small.bin"))
            .multiThread(2)
            .overwrite()
            .to(target)
            .record(probe)
            .execute()
        probe.requireComplete(20)

        assertEquals("目标文件未被截断", payload.length.toLong(), target.length())
        assertEquals(payload, target.readText())
    }

    @Test(timeout = 25_000)
    fun resumeMustFailWhenServerIgnoresRange() {
        val partial = "abcde"
        val target = File(tempDir, "resume.bin").apply { writeText(partial) }

        // 服务器忽略 Range，返回 200 + 全量 body
        enqueue(code = 200, body = "abcdefghij", contentType = "application/octet-stream")

        val probe = CallbackProbe()
        http.download(url("/resume.bin"))
            .resume()
            .multiThread(1)
            .overwrite()
            .to(target)
            .record(probe)
            .execute()
        probe.requireComplete(20)

        assertTrue("服务器忽略 Range 时必须报错，而不是产出损坏文件", probe.failed)
        assertFalse(probe.succeeded)
        assertEquals("损坏的文件应被清理或回滚为原始内容", partial, target.readText())
    }

    // ============================================================ P0 · H1-4

    @Ignore("P0 H1-4: SSE cancel() 被当成连接失败，触发自动重连")
    @Test(timeout = 20_000)
    fun sseCancelMustNotReconnect() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: first\n\n")
                .setBodyDelay(5, TimeUnit.SECONDS)
        )

        val probe = CallbackProbe()
        val request = http.sse(url("/events"))
            .reconnect(3, 100)
            .record(probe)
        request.execute()

        takeRequest()
        Thread.sleep(300)
        request.cancel()
        probe.requireComplete(5)
        Thread.sleep(800)

        assertEquals("取消后不应再发起新连接", 1, server.requestCount)
    }

    // ============================================================ P1 · H1-5

    @Test(timeout = 15_000)
    fun callbackExceptionMustNotTriggerOnFailure() {
        enqueue(code = 200, body = "ok")

        val failures = AtomicInteger(0)
        val done = CountDownLatch(1)

        http.get(url("/boom-callback"))
            .onSuccess { _, _ -> throw IllegalStateException("callback bug") }
            .onFailure { _, _ -> failures.incrementAndGet() }
            .onComplete { done.countDown() }
            .execute()

        assertTrue("未完成", done.await(10, TimeUnit.SECONDS))
        assertEquals("用户回调异常不得触发 onFailure", 0, failures.get())
    }

    @Test(timeout = 15_000)
    fun nestedCallbackMustCompleteExactlyOnce() {
        enqueue(code = 200, body = "ok")

        val completes = AtomicInteger(0)
        val failures = AtomicInteger(0)
        val done = CountDownLatch(1)

        http.get(url("/nested"))
            .onSuccess { _, _, ctx -> ctx.failure(418, "forwarded") }
            .onFailure { code, _ ->
                if (code == 418) failures.incrementAndGet()
            }
            .onComplete {
                completes.incrementAndGet()
                done.countDown()
            }
            .execute()

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals("嵌套转发必须送达", 1, failures.get())
        assertEquals("onComplete 必须恰好一次", 1, completes.get())
    }

    // ============================================================ P1 · H1-6

    @Test(timeout = 15_000)
    fun closeConnectionMustSendHeader() {
        enqueue(code = 200, body = "ok")

        val probe = CallbackProbe()
        http.get(url("/keep")).closeConnection(true).record(probe).execute()
        probe.requireComplete()

        val recorded = takeRequest()
        assertEquals("close", recorded.getHeader("Connection"))
    }

    @Test(timeout = 15_000)
    fun asSseMustForwardHeadersAndQueries() {
        enqueue(code = 200, body = "data: x\n\n", contentType = "text/event-stream")

        val probe = CallbackProbe()
        val sse = http.get(url("/stream"))
            .header("X-From", "get")
            .query("token", "abc")
            .tag("T1")
            .asSse()
        sse.record(probe).execute()
        probe.requireComplete(10)

        val recorded = takeRequest()
        assertEquals("get", recorded.getHeader("X-From"))
        assertTrue("query 丢失", recorded.path?.contains("token=abc") == true)
    }

    @Test(timeout = 15_000)
    fun streamIsLastMustBeTrueOnlyAtEof() {
        val chunk = ByteArray(8192) { 'a'.code.toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(okio.Buffer().write(chunk).write(chunk))
        )

        val flags = CopyOnWriteArrayList<Boolean>()
        val done = CountDownLatch(1)
        http.get(url("/aligned"))
            .stream(true)
            .onDataChunk { data, isLast -> if (data.isNotEmpty()) flags.add(isLast) }
            .onComplete { done.countDown() }
            .execute()

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue("至少应有 2 个数据块", flags.size >= 2)
        assertTrue("最后一个数据块必须标记为最后一块（EOF）", flags.last())
    }
}
