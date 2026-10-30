package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogCat.InterceptorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * H1-1 验收：`LogCat` 安全化 + `LogSink` 可替换。
 */
class HttpLogSinkTest : HttpTestSupport() {

    @Test(timeout = 15_000)
    fun sinkReceivesLevelTagAndPayload() {
        val logCat = LogCat.builder()
            .logTag("T")
            .showThreadInfo(false)
            .logLevel(LogCat.LogLevel.VERBOSE)
            .sink(logs)

        logCat.i("hello")
        logCat.e("boom")

        assertEquals(2, logs.size())
        val entries = logs.all()
        assertEquals(LogCat.LogLevel.INFO, entries[0].level)
        assertEquals("T", entries[0].tag)
        assertTrue(entries[0].message.endsWith("hello"))
        assertEquals(LogCat.LogLevel.ERROR, entries[1].level)
        assertTrue(entries[1].message.endsWith("boom"))
    }

    @Test(timeout = 20_000)
    fun concurrentLoggingKeepsTimestampFormat() {
        val logCat = LogCat.builder()
            .logTag("C")
            .showThreadInfo(false)
            .logLevel(LogCat.LogLevel.VERBOSE)
            .sink(logs)

        val threads = 8
        val perThread = 25
        val pool = Executors.newFixedThreadPool(threads)
        val done = CountDownLatch(threads)
        repeat(threads) { t ->
            pool.execute {
                try {
                    repeat(perThread) { i -> logCat.d("t$t-$i") }
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        pool.shutdown()

        assertEquals(threads * perThread, logs.size())
        val pattern = Regex("""^\[\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}] """)
        val broken = logs.messages().filterNot { pattern.containsMatchIn(it) }
        assertTrue("并发下时间戳格式错乱：$broken", broken.isEmpty())
    }

    @Test(timeout = 15_000)
    fun largeTextBodyIsTruncatedInLogButFullyDeliveredToCaller() {
        val payload = "0123456789".repeat(100_000) // 1MB
        enqueue(code = 200, body = payload, contentType = "text/plain; charset=utf-8")

        val loggingClient = HttpClient.create {
            addInterceptor(
                LogCat.builder()
                    .logTag("TRUNC")
                    .maxBodyBytes(1024)
                    .getInterceptor(InterceptorType.BASIC)
            )
        }

        val probe = CallbackProbe()
        loggingClient.get(url("/big")).record(probe).execute()
        probe.requireComplete(10)

        // 调用方拿到的仍是完整 body（日志只取样，不消费）
        assertEquals(200, probe.successCode)
        assertEquals(payload.length, probe.successBody?.length)
        assertTrue("日志里应标记截断", logs.text().contains("TRUNCATED"))
    }

    @Test(timeout = 15_000)
    fun binaryBodyIsSkippedInsteadOfBeingStringified() {
        val payload = ByteArray(4096) { (it % 256).toByte() }
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(okio.Buffer().write(payload))
        )

        val loggingClient = HttpClient.create {
            addInterceptor(LogCat.builder().logTag("BIN").getInterceptor(InterceptorType.DETAILED))
        }

        val received = java.util.concurrent.CopyOnWriteArrayList<ByteArray>()
        val done = CountDownLatch(1)
        loggingClient.get(url("/bin"))
            .stream(true)
            .onDataChunk { chunk, _ -> if (chunk.isNotEmpty()) received.add(chunk) }
            .onComplete { done.countDown() }
            .execute()

        assertTrue(done.await(10, TimeUnit.SECONDS))
        val actual = received.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        assertTrue("二进制内容被改写", payload.contentEquals(actual))
        assertTrue("日志应跳过二进制", logs.text().contains("SKIPPED"))
        assertFalse("日志不应包含二进制正文", logs.text().contains("\u0000\u0001\u0002"))
    }

    @Test(timeout = 15_000)
    fun eventStreamBodyIsNeverPeeked() {
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                // 故意不给 Content-Length，模拟真实 SSE（chunked 长连接）
                .setChunkedBody("data: a\n\n", 8)
        )

        val loggingClient = HttpClient.create {
            addInterceptor(LogCat.builder().logTag("SSE").getInterceptor(InterceptorType.BASIC))
        }

        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val done = CountDownLatch(1)
        loggingClient.sse(url("/sse"))
            .onEvent { events.add(it) }
            .onClosed { done.countDown() }
            .execute()

        assertTrue("SSE 被日志拦截器阻塞", done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("a"), events.toList())
    }
}
