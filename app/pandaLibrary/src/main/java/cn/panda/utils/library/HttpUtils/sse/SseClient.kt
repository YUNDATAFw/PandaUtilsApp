package cn.panda.utils.library.HttpUtils.sse

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * H3-2：SSE 客户端。
 *
 * 特性：
 * - 完整事件模型（`data` / `event` / `id` / `retry`），见 [SseEvent] 与 [SseParser]；
 * - **只有真正的连接错误才重连**：正常 EOF、`[DONE]`、主动取消都不会重连；
 * - 重连自动携带 `Last-Event-ID`，支持断点续传；
 * - 可选心跳超时：超过 [SseConfig.heartbeatTimeoutMs] 没收到任何数据就断开重连；
 * - 状态机（[SseState]）与 `onClosed` 恰好一次；
 * - 所有用户回调异常都被隔离，不会中断事件流。
 *
 * 回调在 SSE 读线程上执行，不要在里面做阻塞操作。
 */
class SseClient(
    private val client: OkHttpClient,
    private val url: String,
    private val config: SseConfig = SseConfig()
) {

    private val stateRef = AtomicReference(SseState.IDLE)
    private val started = AtomicBoolean(false)
    private val canceled = AtomicBoolean(false)
    private val closedNotified = AtomicBoolean(false)
    private val closedLatch = CountDownLatch(1)

    private val callRef = AtomicReference<okhttp3.Call?>(null)
    private val lastActivityAt = AtomicLong(0L)

    @Volatile
    private var lastEventId: String? = config.lastEventId

    @Volatile
    private var retryIntervalMs: Long = config.retryIntervalMs

    private val scheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(daemonFactory("PandaSse-heartbeat"))

    private var heartbeatFuture: ScheduledFuture<*>? = null

    private val ownedExecutor: ExecutorService?
    private val executor: ExecutorService

    private val eventListenerRef = AtomicReference<((SseEvent) -> Unit)?>(null)
    private val stateListenerRef = AtomicReference<((SseState, SseState) -> Unit)?>(null)
    private val errorListenerRef = AtomicReference<((Throwable, Int) -> Unit)?>(null)
    private val closedListenerRef = AtomicReference<(() -> Unit)?>(null)

    init {
        val provided = config.executor
        if (provided != null) {
            ownedExecutor = null
            executor = provided
        } else {
            val created = Executors.newSingleThreadExecutor(daemonFactory("PandaSse"))
            ownedExecutor = created
            executor = created
        }
    }

    /** 当前状态。 */
    val state: SseState get() = stateRef.get()

    /** 最后一次收到的事件 ID（用于断点续传）。 */
    val lastEventIdValue: String? get() = lastEventId

    /** 事件回调。 */
    fun onEvent(block: (SseEvent) -> Unit): SseClient {
        eventListenerRef.set(block)
        return this
    }

    /** 状态变更回调。 */
    fun onStateChange(block: (SseState, SseState) -> Unit): SseClient {
        stateListenerRef.set(block)
        return this
    }

    /** 错误回调（参数为异常与当前重试次数）。 */
    fun onError(block: (Throwable, Int) -> Unit): SseClient {
        errorListenerRef.set(block)
        return this
    }

    /** 关闭回调（正常结束 / 失败 / 取消都会触发一次）。 */
    fun onClosed(block: () -> Unit): SseClient {
        closedListenerRef.set(block)
        return this
    }

    /**
     * 开始连接（异步）。
     *
     * @throws IllegalStateException 重复调用
     */
    fun connect(): SseClient {
        if (!started.compareAndSet(false, true)) {
            throw IllegalStateException("SseClient 只能 connect() 一次")
        }
        setState(SseState.CONNECTING)
        executor.execute { runLoop() }
        return this
    }

    /** 取消连接。终态后调用为 no-op。 */
    fun cancel() {
        if (state.isTerminal) return
        canceled.set(true)
        callRef.getAndSet(null)?.cancel()
        stopHeartbeat()
    }

    /** 取消并释放线程资源。 */
    fun close() {
        cancel()
        if (!started.get()) {
            ownedExecutor?.shutdownNow()
            scheduler.shutdownNow()
            setState(SseState.CLOSED)
            notifyClosed()
            closedLatch.countDown()
        }
    }

    /** 等待进入终态。 */
    fun awaitClosed(timeout: Long, unit: TimeUnit): Boolean = closedLatch.await(timeout, unit)

    /** 等待进入终态（默认 10 秒）。 */
    fun awaitClosed(): Boolean = closedLatch.await(10, TimeUnit.SECONDS)

    // ------------------------------------------------------------ 主循环

    private fun runLoop() {
        var terminal = SseState.CLOSED
        var attempt = 0

        try {
            while (!canceled.get()) {
                attempt++
                try {
                    val call = buildCall()
                    callRef.set(call)
                    setState(SseState.CONNECTED)
                    call.execute().use { response ->
                        if (response.code !in 200..299) {
                            throw SseHttpException(response.code)
                        }
                        consume(response)
                    }
                    // 正常 EOF：不重连
                    terminal = SseState.CLOSED
                    return
                } catch (e: Exception) {
                    if (canceled.get()) {
                        terminal = SseState.CLOSED
                        return
                    }
                    notifyError(e, attempt)
                    if (config.maxRetries >= 0 && attempt > config.maxRetries) {
                        terminal = SseState.FAILED
                        return
                    }
                    setState(SseState.RECONNECTING)
                    sleepBeforeRetry()
                    if (canceled.get()) {
                        terminal = SseState.CLOSED
                        return
                    }
                    setState(SseState.CONNECTING)
                } finally {
                    stopHeartbeat()
                    callRef.set(null)
                }
            }
            terminal = SseState.CLOSED
        } finally {
            stopHeartbeat()
            setState(terminal)
            notifyClosed()
            closedLatch.countDown()
            ownedExecutor?.shutdown()
            scheduler.shutdownNow()
        }
    }

    private fun consume(response: okhttp3.Response) {
        val source = response.body?.source() ?: throw IOException("SSE 响应体为空")
        val parser = SseParser()
        lastActivityAt.set(System.currentTimeMillis())
        startHeartbeat()

        while (!canceled.get()) {
            val line = source.readUtf8Line() ?: break
            if (canceled.get()) break
            lastActivityAt.set(System.currentTimeMillis())

            val event = parser.feedLine(line) ?: continue
            if (event.isDone()) return
            if (event.retryMillis != null) {
                retryIntervalMs = event.retryMillis.coerceAtMost(config.maxRetryIntervalMs)
            }
            event.id?.let { lastEventId = it }
            dispatchEvent(event)
        }

        parser.finish()?.let { event ->
            if (!event.isDone() && !canceled.get()) {
                if (event.retryMillis != null) {
                    retryIntervalMs = event.retryMillis.coerceAtMost(config.maxRetryIntervalMs)
                }
                event.id?.let { lastEventId = it }
                dispatchEvent(event)
            }
        }
    }

    private fun buildCall(): okhttp3.Call {
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$url".toHttpUrl()
        }
        val builder = Request.Builder()
            .url(httpUrl)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .get()
        lastEventId?.let { builder.header("Last-Event-ID", it) }
        return client.newCall(builder.build())
    }

    private fun sleepBeforeRetry() {
        val delay = retryIntervalMs.coerceAtMost(config.maxRetryIntervalMs).coerceAtLeast(0L)
        if (delay <= 0L) return
        try {
            Thread.sleep(delay)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // ------------------------------------------------------------ 心跳

    private fun startHeartbeat() {
        val timeout = config.heartbeatTimeoutMs
        if (timeout <= 0L) return
        stopHeartbeat()
        val period = maxOf(200L, timeout / 2L)
        heartbeatFuture = scheduler.scheduleAtFixedRate({
            if (canceled.get() || stateRef.get() != SseState.CONNECTED) return@scheduleAtFixedRate
            val idle = System.currentTimeMillis() - lastActivityAt.get()
            if (idle >= timeout) {
                // 主动断开，交给主循环按连接错误重连
                callRef.get()?.cancel()
            }
        }, period, period, TimeUnit.MILLISECONDS)
    }

    private fun stopHeartbeat() {
        heartbeatFuture?.cancel(false)
        heartbeatFuture = null
    }

    // ------------------------------------------------------------ 回调

    private fun dispatchEvent(event: SseEvent) {
        val listener = eventListenerRef.get() ?: return
        try {
            listener(event)
        } catch (_: Throwable) {
            // 用户回调异常不打断事件流
        }
    }

    private fun notifyError(error: Throwable, attempt: Int) {
        val listener = errorListenerRef.get() ?: return
        try {
            listener(error, attempt)
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun notifyClosed() {
        if (!closedNotified.compareAndSet(false, true)) return
        val listener = closedListenerRef.get() ?: return
        try {
            listener()
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun setState(newState: SseState) {
        while (true) {
            val old = stateRef.get()
            if (old == newState) return
            if (!stateRef.compareAndSet(old, newState)) continue
            val listener = stateListenerRef.get()
            if (listener != null) {
                try {
                    listener(old, newState)
                } catch (_: Throwable) {
                    // ignore
                }
            }
            return
        }
    }

    private fun daemonFactory(prefix: String): ThreadFactory = ThreadFactory { runnable ->
        Thread(runnable, "$prefix-${THREAD_SEQ.incrementAndGet()}").apply { isDaemon = true }
    }

    companion object {
        private val THREAD_SEQ = AtomicLong(0L)
    }
}

/** SSE 服务端返回非 2xx 时抛出的异常。 */
class SseHttpException(val code: Int) : IOException("SSE 连接失败：HTTP $code")
