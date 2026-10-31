package cn.panda.utils.library.HttpUtils.java

import cn.panda.utils.library.HttpUtils.download.DownloadConfig
import cn.panda.utils.library.HttpUtils.download.DownloadState
import cn.panda.utils.library.HttpUtils.download.DownloadTask
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import cn.panda.utils.library.HttpUtils.sse.SseClient
import cn.panda.utils.library.HttpUtils.sse.SseConfig
import cn.panda.utils.library.HttpUtils.sse.SseEvent
import cn.panda.utils.library.HttpUtils.sse.SseState
import cn.panda.utils.library.HttpUtils.websocket.WebSocketConfig
import cn.panda.utils.library.HttpUtils.websocket.WebSocketSession
import cn.panda.utils.library.HttpUtils.websocket.WsState
import okhttp3.OkHttpClient
import okio.ByteString
import java.io.File
import java.util.concurrent.TimeUnit

// ============================================================
// H3-5：流式模块 Java 门面
// ============================================================

/** 下载进度监听器（H3-5 / J4）。 */
interface DownloadProgressListener {
    fun onProgress(downloaded: Long, total: Long, done: Boolean)
    fun onSpeed(bytesPerSecond: Long) {}
    fun onRemainingTime(remainingSeconds: Long) {}
}

/** 下载状态监听器（H3-5 / J4）。 */
interface DownloadStateListener {
    fun onStateChanged(oldState: DownloadState, newState: DownloadState)
}

/** 下载终态监听器（H3-5 / J4）。 */
interface DownloadFinishListener {
    fun onFinished(state: DownloadState, error: Throwable?)
}

/**
 * H3-5：[DownloadTask] 的 Java Builder 风格封装。
 *
 * 通过 [HttpClientJava.downloadTask] 创建，配置方法全部返回 `this`，最后调用 [start] 或 [execute]。
 */
class DownloadTaskJava internal constructor(
    private val client: OkHttpClient,
    private val url: String,
    private val targetFile: File
) {

    private var threadCount = 1
    private var resumeEnabled = false
    private var overwriteEnabled = false
    private var speedLimit = 0L
    private var expectedFileSize = -1L
    private var expectedMd5: String? = null
    private var progressListener: DownloadProgressListener? = null
    private var stateListener: DownloadStateListener? = null
    private var finishListener: DownloadFinishListener? = null

    private var task: DownloadTask? = null

    /** 连接数（1 = 单连接）。 */
    fun threadCount(count: Int): DownloadTaskJava {
        checkNotStarted()
        require(count >= 1) { "threadCount 必须 >= 1" }
        this.threadCount = count
        return this
    }

    /** 开启断点续传。 */
    fun resume(): DownloadTaskJava = resume(true)

    fun resume(enabled: Boolean): DownloadTaskJava {
        checkNotStarted()
        this.resumeEnabled = enabled
        return this
    }

    /** 覆盖已存在的目标文件。 */
    fun overwrite(): DownloadTaskJava = overwrite(true)

    fun overwrite(enabled: Boolean): DownloadTaskJava {
        checkNotStarted()
        this.overwriteEnabled = enabled
        return this
    }

    /** 限速（字节/秒，0 = 不限速）。 */
    fun speedLimit(bytesPerSecond: Long): DownloadTaskJava {
        checkNotStarted()
        this.speedLimit = bytesPerSecond
        return this
    }

    fun expectedFileSize(size: Long): DownloadTaskJava {
        checkNotStarted()
        this.expectedFileSize = size
        return this
    }

    fun expectedMd5(md5: String): DownloadTaskJava {
        checkNotStarted()
        this.expectedMd5 = md5
        return this
    }

    fun progress(listener: DownloadProgressListener): DownloadTaskJava {
        checkNotStarted()
        this.progressListener = listener
        return this
    }

    fun onStateChange(listener: DownloadStateListener): DownloadTaskJava {
        checkNotStarted()
        this.stateListener = listener
        return this
    }

    fun onFinished(listener: DownloadFinishListener): DownloadTaskJava {
        checkNotStarted()
        this.finishListener = listener
        return this
    }

    /** 异步启动。 */
    fun start(): DownloadTaskJava {
        ensureTask().start()
        return this
    }

    /** 当前线程同步下载。 */
    fun execute(): Boolean = ensureTask().execute()

    fun cancel() {
        task?.cancel()
    }

    fun shutdown() {
        task?.shutdown()
    }

    fun await(timeoutMillis: Long): Boolean =
        task?.await(timeoutMillis, TimeUnit.MILLISECONDS) ?: false

    fun await(): Boolean = task?.await() ?: false

    val state: DownloadState get() = task?.state ?: DownloadState.IDLE

    val lastError: Throwable? get() = task?.lastError

    private fun ensureTask(): DownloadTask {
        task?.let { return it }
        val config = DownloadConfig(
            threadCount = threadCount,
            resume = resumeEnabled,
            overwrite = overwriteEnabled,
            speedLimitBytesPerSecond = speedLimit,
            expectedFileSize = expectedFileSize,
            expectedMd5 = expectedMd5
        )
        val created = DownloadTask(client, url, targetFile, config)
        progressListener?.let { listener ->
            created.progress(object : ProgressListener {
                override fun onProgress(current: Long, total: Long, done: Boolean) {
                    listener.onProgress(current, total, done)
                }

                override fun onSpeed(bytesPerSecond: Long) {
                    listener.onSpeed(bytesPerSecond)
                }

                override fun onRemainingTime(remainingSeconds: Long) {
                    listener.onRemainingTime(remainingSeconds)
                }
            })
        }
        stateListener?.let { listener -> created.onStateChange(listener::onStateChanged) }
        finishListener?.let { listener -> created.onFinished(listener::onFinished) }
        task = created
        return created
    }

    private fun checkNotStarted() {
        check(task == null) { "下载已经开始，配置不能再修改" }
    }
}

/** SSE 事件监听器（H3-5 / J4）。 */
interface SseEventReceivedListener {
    fun onEvent(event: SseEvent)
}

/** SSE 状态监听器（H3-5 / J4）。 */
interface SseStateListener {
    fun onStateChanged(oldState: SseState, newState: SseState)
}

/** SSE 错误监听器（H3-5 / J4）。 */
interface SseErrorListener {
    fun onError(error: Throwable, attempt: Int)
}

/** SSE 关闭监听器（H3-5 / J4）。 */
interface SseClosedListener {
    fun onClosed()
}

/**
 * H3-5：[SseClient] 的 Java Builder 风格封装。
 *
 * 通过 [HttpClientJava.sseClient] 创建。
 */
class SseClientJava internal constructor(
    private val client: OkHttpClient,
    private val url: String
) {

    private var maxRetries = 3
    private var retryIntervalMs = 3000L
    private var maxRetryIntervalMs = 60_000L
    private var heartbeatTimeoutMs = 0L
    private var initialLastEventId: String? = null

    private var eventListener: SseEventReceivedListener? = null
    private var stateListener: SseStateListener? = null
    private var errorListener: SseErrorListener? = null
    private var closedListener: SseClosedListener? = null

    private var sse: SseClient? = null

    fun maxRetries(count: Int): SseClientJava {
        checkNotStarted()
        this.maxRetries = count
        return this
    }

    fun retryInterval(millis: Long): SseClientJava {
        checkNotStarted()
        this.retryIntervalMs = millis
        return this
    }

    fun maxRetryInterval(millis: Long): SseClientJava {
        checkNotStarted()
        this.maxRetryIntervalMs = millis
        return this
    }

    fun heartbeatTimeout(millis: Long): SseClientJava {
        checkNotStarted()
        this.heartbeatTimeoutMs = millis
        return this
    }

    fun lastEventId(id: String): SseClientJava {
        checkNotStarted()
        this.initialLastEventId = id
        return this
    }

    fun onEvent(listener: SseEventReceivedListener): SseClientJava {
        checkNotStarted()
        this.eventListener = listener
        return this
    }

    fun onStateChange(listener: SseStateListener): SseClientJava {
        checkNotStarted()
        this.stateListener = listener
        return this
    }

    fun onError(listener: SseErrorListener): SseClientJava {
        checkNotStarted()
        this.errorListener = listener
        return this
    }

    fun onClosed(listener: SseClosedListener): SseClientJava {
        checkNotStarted()
        this.closedListener = listener
        return this
    }

    /** 开始连接（异步）。 */
    fun connect(): SseClientJava {
        val created = sse ?: buildClient().also { sse = it }
        created.connect()
        return this
    }

    fun cancel() {
        sse?.cancel()
    }

    fun close() {
        sse?.close()
    }

    fun awaitClosed(timeoutMillis: Long): Boolean =
        sse?.awaitClosed(timeoutMillis, TimeUnit.MILLISECONDS) ?: false

    fun awaitClosed(): Boolean = sse?.awaitClosed() ?: false

    val state: SseState get() = sse?.state ?: SseState.IDLE

    val lastEventIdValue: String? get() = sse?.lastEventIdValue

    private fun buildClient(): SseClient {
        val config = SseConfig(
            maxRetries = maxRetries,
            retryIntervalMs = retryIntervalMs,
            maxRetryIntervalMs = maxRetryIntervalMs,
            heartbeatTimeoutMs = heartbeatTimeoutMs,
            lastEventId = initialLastEventId
        )
        val created = SseClient(client, url, config)
        eventListener?.let { listener -> created.onEvent(listener::onEvent) }
        stateListener?.let { listener -> created.onStateChange(listener::onStateChanged) }
        errorListener?.let { listener -> created.onError(listener::onError) }
        closedListener?.let { listener -> created.onClosed(listener::onClosed) }
        return created
    }

    private fun checkNotStarted() {
        check(sse == null) { "SSE 已经连接，配置不能再修改" }
    }
}

/** WebSocket 状态监听器（H3-5 / J4）。 */
interface WebSocketStateListener {
    fun onStateChanged(oldState: WsState, newState: WsState)
}

/**
 * H3-5：[WebSocketSession] 的 Java Builder 风格封装。
 *
 * 通过 [HttpClientJava.webSocketSession] 创建。
 */
class WebSocketSessionJava internal constructor(
    private val client: OkHttpClient,
    private val url: String
) {

    private var maxRetries = -1
    private var retryIntervalMs = 2000L
    private var maxRetryIntervalMs = 30_000L
    private var pingIntervalMs = 0L
    private var queueCapacity = 1024
    private val headers = LinkedHashMap<String, String>()

    private var openListener: WebSocketOpenListener? = null
    private var messageListener: WebSocketMessageListener? = null
    private var bytesListener: WebSocketMessageBytesListener? = null
    private var closingListener: WebSocketClosingListener? = null
    private var closedListener: WebSocketClosedListener? = null
    private var failureListener: WebSocketFailureListener? = null
    private var stateListener: WebSocketStateListener? = null

    private var session: WebSocketSession? = null

    fun header(name: String, value: String): WebSocketSessionJava {
        checkNotStarted()
        headers[name] = value
        return this
    }

    fun maxRetries(count: Int): WebSocketSessionJava {
        checkNotStarted()
        this.maxRetries = count
        return this
    }

    fun retryInterval(millis: Long): WebSocketSessionJava {
        checkNotStarted()
        this.retryIntervalMs = millis
        return this
    }

    fun maxRetryInterval(millis: Long): WebSocketSessionJava {
        checkNotStarted()
        this.maxRetryIntervalMs = millis
        return this
    }

    fun pingInterval(millis: Long): WebSocketSessionJava {
        checkNotStarted()
        this.pingIntervalMs = millis
        return this
    }

    fun queueCapacity(capacity: Int): WebSocketSessionJava {
        checkNotStarted()
        this.queueCapacity = capacity
        return this
    }

    fun onOpen(listener: WebSocketOpenListener): WebSocketSessionJava {
        checkNotStarted()
        this.openListener = listener
        return this
    }

    fun onMessage(listener: WebSocketMessageListener): WebSocketSessionJava {
        checkNotStarted()
        this.messageListener = listener
        return this
    }

    fun onMessageBytes(listener: WebSocketMessageBytesListener): WebSocketSessionJava {
        checkNotStarted()
        this.bytesListener = listener
        return this
    }

    fun onClosing(listener: WebSocketClosingListener): WebSocketSessionJava {
        checkNotStarted()
        this.closingListener = listener
        return this
    }

    fun onClosed(listener: WebSocketClosedListener): WebSocketSessionJava {
        checkNotStarted()
        this.closedListener = listener
        return this
    }

    fun onFailure(listener: WebSocketFailureListener): WebSocketSessionJava {
        checkNotStarted()
        this.failureListener = listener
        return this
    }

    fun onStateChange(listener: WebSocketStateListener): WebSocketSessionJava {
        checkNotStarted()
        this.stateListener = listener
        return this
    }

    /** 发起连接（异步）。 */
    fun connect(): WebSocketSessionJava {
        val created = session ?: buildSession().also { session = it }
        created.connect()
        return this
    }

    fun send(text: String): Boolean = session?.send(text) ?: false

    fun send(bytes: ByteString): Boolean = session?.send(bytes) ?: false

    fun close(): Boolean = session?.close() ?: false

    fun close(code: Int, reason: String): Boolean = session?.close(code, reason) ?: false

    fun cancel() {
        session?.cancel()
    }

    fun shutdown() {
        session?.shutdown()
    }

    fun awaitClosed(timeoutMillis: Long): Boolean =
        session?.awaitClosed(timeoutMillis, TimeUnit.MILLISECONDS) ?: false

    fun awaitClosed(): Boolean = session?.awaitClosed() ?: false

    val state: WsState get() = session?.state ?: WsState.IDLE

    fun isConnected(): Boolean = session?.isConnected ?: false

    private fun buildSession(): WebSocketSession {
        val config = WebSocketConfig(
            maxRetries = maxRetries,
            retryIntervalMs = retryIntervalMs,
            maxRetryIntervalMs = maxRetryIntervalMs,
            pingIntervalMs = pingIntervalMs,
            queueCapacity = queueCapacity
        )
        val created = WebSocketSession(client, url, config)
        headers.forEach { (name, value) -> created.header(name, value) }
        openListener?.let { listener -> created.onOpen(listener::onOpen) }
        messageListener?.let { listener -> created.onMessage(listener::onMessage) }
        bytesListener?.let { listener -> created.onMessageBytes(listener::onMessageBytes) }
        closingListener?.let { listener -> created.onClosing(listener::onClosing) }
        closedListener?.let { listener -> created.onClosed(listener::onClosed) }
        failureListener?.let { listener -> created.onFailure(listener::onFailure) }
        stateListener?.let { listener -> created.onStateChange(listener::onStateChanged) }
        return created
    }

    private fun checkNotStarted() {
        check(session == null) { "WebSocket 已经连接，配置不能再修改" }
    }
}
