package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogSink
import cn.panda.utils.library.HttpUtils.interceptor.LogSinks
import cn.panda.utils.library.HttpUtils.request.RequestBuilder
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * HttpUtils 单元测试基座（H0-1）。
 *
 * 提供三件事：
 * 1. 每个用例独立的 [MockWebServer]（端口随机，用例间零共享）；
 * 2. 每个用例独立的临时目录（下载 / 缓存 / 断点续传用例使用）；
 * 3. 每个用例独立的 [HttpClient]（自带 OkHttpClient 与 Dispatcher，避免串扰）。
 *
 * 约束：JVM 单测里 `android.util.Log` 与 Android 内置 `org.json` 都是抛异常的 stub，
 * 因此 `org.json:json` 已通过 testImplementation 引入（见 build.gradle.kts），
 * 而日志相关断言统一走 `LogSink` 替身（H1-1 引入）。
 */
abstract class HttpTestSupport {

    protected lateinit var server: MockWebServer
    protected lateinit var tempDir: File
    protected lateinit var http: HttpClient

    /** 全局 [LogSinks.default] 的内存替身，所有用例共享同一个实例。 */
    protected lateinit var logs: RecordingLogSink

    @Before
    fun startHttpTestEnvironment() {
        server = MockWebServer()
        server.start()
        tempDir = Files.createTempDirectory("httputils-test-").toFile()
        http = HttpClient.create()
        logs = RecordingLogSink()
        LogSinks.default = logs
    }

    @After
    fun stopHttpTestEnvironment() {
        runCatching { http.shutdown() }
        runCatching { server.shutdown() }
        tempDir.deleteRecursively()
        LogSinks.reset()
    }

    /** `http://127.0.0.1:PORT`（无尾斜杠），用于 `baseUrl() + path` 拼接断言。 */
    protected fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    /** 绝对 URL：`url("/ping")` → `http://127.0.0.1:PORT/ping`。 */
    protected fun url(path: String): String = baseUrl() + path

    /** 入队一个响应，返回该 [MockResponse] 以便继续追加 header / 分块 body。 */
    protected fun enqueue(
        code: Int = 200,
        body: String = "",
        contentType: String = "text/plain; charset=utf-8"
    ): MockResponse {
        val response = MockResponse().setResponseCode(code)
        if (body.isNotEmpty()) {
            response.setHeader("Content-Type", contentType)
            response.setBody(body)
        } else if (contentType.isNotEmpty()) {
            response.setHeader("Content-Type", contentType)
            response.setBody("")
        }
        server.enqueue(response)
        return response
    }

    /** 取出一个请求记录，超时即失败（避免用例卡死）。 */
    protected fun takeRequest(timeoutSeconds: Long = 5): RecordedRequest =
        server.takeRequest(timeoutSeconds, TimeUnit.SECONDS)
            ?: throw AssertionError("${timeoutSeconds}s 内 MockWebServer 没有收到请求")

    /**
     * 把 [CallbackProbe] 绑定到任意请求构建器上。
     *
     * 用法：`http.get(url("/ping")).record(probe).execute()`
     */
    protected fun <T : RequestBuilder<T>> T.record(probe: CallbackProbe): T =
        this.onStart { probe.onStart() }
            .onSuccess { code, body -> probe.onSuccess(code, body) }
            .onFailure { code, message -> probe.onFailure(code, message) }
            .onComplete { probe.onComplete() }

    /** 断言回调在限定时间内完成（防止用例永久阻塞）。 */
    protected fun CallbackProbe.requireComplete(timeoutSeconds: Long = 5) {
        assertTrue(
            "回调未在 ${timeoutSeconds}s 内完成：$this",
            awaitComplete(timeoutSeconds)
        )
    }
}

/**
 * 记录一次请求的全部回调结果。
 *
 * 所有字段都是线程安全的：回调运行在后台线程，断言在测试线程。
 */
class CallbackProbe {

    private val done = CountDownLatch(1)

    private val started = AtomicBoolean(false)
    private val success = AtomicReference<CallbackEvent?>(null)
    private val failure = AtomicReference<CallbackEvent?>(null)
    private val completeCount = AtomicInteger(0)

    fun onStart() {
        started.set(true)
    }

    fun onSuccess(code: Int, body: String) {
        success.compareAndSet(null, CallbackEvent(code, body))
    }

    fun onFailure(code: Int, message: String) {
        failure.compareAndSet(null, CallbackEvent(code, message))
    }

    fun onComplete() {
        completeCount.incrementAndGet()
        done.countDown()
    }

    /** `onStart` 是否被调用过。 */
    val wasStarted: Boolean get() = started.get()

    /** `onSuccess` 是否被调用过。 */
    val succeeded: Boolean get() = success.get() != null

    /** `onFailure` 是否被调用过。 */
    val failed: Boolean get() = failure.get() != null

    /** 成功回调的 HTTP 码；未成功时返回 [UNAVAILABLE]。 */
    val successCode: Int get() = success.get()?.code ?: UNAVAILABLE

    /** 成功回调的 body；未成功时为 null。 */
    val successBody: String? get() = success.get()?.body

    /** 失败回调的 HTTP 码（当前实现中网络异常为 -1）；未失败时返回 [UNAVAILABLE]。 */
    val failureCode: Int get() = failure.get()?.code ?: UNAVAILABLE

    /** 失败回调的 message；未失败时为 null。 */
    val failureMessage: String? get() = failure.get()?.message

    /** `onComplete` 触发次数（D11 要求恰好一次）。 */
    val completedTimes: Int get() = completeCount.get()

    fun awaitComplete(timeoutSeconds: Long = 5): Boolean =
        done.await(timeoutSeconds, TimeUnit.SECONDS)

    override fun toString(): String =
        "CallbackProbe(started=$wasStarted, success=$success, failure=$failure, completed=$completeCount)"

    companion object {
        const val UNAVAILABLE: Int = Int.MIN_VALUE
    }
}

/** 一次回调携带的 code + 文本。 */
data class CallbackEvent(val code: Int, val message: String) {

    /** 语义别名：成功时代表 body，失败时代表 error message。 */
    val body: String get() = message
}

/**
 * 内存版 `LogSink`，用于 JVM 单测（`android.util.Log` 在单测里是抛异常的 stub）。
 */
class RecordingLogSink : LogSink {

    data class Entry(val level: LogCat.LogLevel, val tag: String, val message: String) {
        /** 去掉时间戳与线程名后的正文。 */
        val payload: String
            get() = message.substringAfter("] ").let { rest ->
                if (rest.startsWith("[")) rest.substringAfter("] ") else rest
            }
    }

    private val entries = CopyOnWriteArrayList<Entry>()

    override fun log(level: LogCat.LogLevel, tag: String, message: String) {
        entries.add(Entry(level, tag, message))
    }

    fun all(): List<Entry> = entries.toList()

    fun messages(): List<String> = entries.map { it.message }

    fun text(): String = entries.joinToString("\n") { it.message }

    fun size(): Int = entries.size

    fun clear() {
        entries.clear()
    }
}
