package cn.panda.utils.library.HttpUtils.websocket

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * H3-3：带状态机与自动重连的 WebSocket 会话。
 *
 * 特性：
 * - 状态机 `IDLE → CONNECTING → CONNECTED → CLOSING → CLOSED / FAILED`；
 * - 有界发送队列（[WebSocketConfig.queueCapacity]），队列满时 `send` 返回 `false`，不会 OOM；
 * - 断线指数退避重连（可配置次数 / 间隔 / 上限）；
 * - 可选应用层心跳（定时发送文本帧；协议层 ping 请配置 `OkHttpClient.pingInterval`）；
 * - 服务端主动关闭（非 1000）会自动重连，本地主动关闭不会；
 * - 每次连接失败 / 关闭只通知一次，异常隔离。
 *
 * 回调在 OkHttp 的读线程上执行，不要在里面做阻塞操作。
 */
class WebSocketSession(
    private val client: OkHttpClient,
    private val url: String,
    private val config: WebSocketConfig = WebSocketConfig()
) {

    private val stateRef = AtomicReference(WsState.IDLE)
    private val connectAttempt = AtomicInteger(0)
    private val stopped = AtomicBoolean(false)
    private val closedByUser = AtomicBoolean(false)
    private val terminalNotified = AtomicBoolean(false)
    private val closedLatch = CountDownLatch(1)

    private val wsRef = AtomicReference<WebSocket?>(null)
    private val reconnectFuture = AtomicReference<ScheduledFuture<*>?>(null)
    private val queue = ArrayBlockingQueue<WsMessage>(config.queueCapacity)
    private val headers = LinkedHashMap<String, String>()

    private val senderExecutor: ExecutorService =
        Executors.newSingleThreadExecutor(daemonFactory("PandaWs-send"))
    private val scheduledExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(daemonFactory("PandaWs-scheduler"))
    private val ownedExecutor: ExecutorService?
    private val connectExecutor: ExecutorService

    private var pingFuture: ScheduledFuture<*>? = null

    private val openListenerRef = AtomicReference<((WebSocket) -> Unit)?>(null)
    private val messageListenerRef = AtomicReference<((String) -> Unit)?>(null)
    private val bytesListenerRef = AtomicReference<((ByteString) -> Unit)?>(null)
    private val closingListenerRef = AtomicReference<((Int, String) -> Unit)?>(null)
    private val closedListenerRef = AtomicReference<((Int, String) -> Unit)?>(null)
    private val failureListenerRef = AtomicReference<((Throwable, Response?) -> Unit)?>(null)
    private val stateListenerRef = AtomicReference<((WsState, WsState) -> Unit)?>(null)

    init {
        val provided = config.executor
        if (provided != null) {
            ownedExecutor = null
            connectExecutor = provided
        } else {
            val created = Executors.newSingleThreadExecutor(daemonFactory("PandaWs-connect"))
            ownedExecutor = created
            connectExecutor = created
        }
    }

    /** 当前状态。 */
    val state: WsState get() = stateRef.get()

    /** 是否已连接。 */
    val isConnected: Boolean get() = stateRef.get() == WsState.CONNECTED

    /** 当前重连次数（连接成功后归零）。 */
    val retryCount: Int get() = connectAttempt.get()

    // ------------------------------------------------------------ 配置

    /** 连接前追加请求头（`Authorization` / `Cookie` 等）。 */
    fun header(name: String, value: String): WebSocketSession {
        headers[name] = value
        return this
    }

    /** 批量追加请求头。 */
    fun headers(headers: Map<String, String>): WebSocketSession {
        this.headers.putAll(headers)
        return this
    }

    // ------------------------------------------------------------ 回调

    fun onOpen(block: (WebSocket) -> Unit): WebSocketSession {
        openListenerRef.set(block)
        return this
    }

    fun onMessage(block: (String) -> Unit): WebSocketSession {
        messageListenerRef.set(block)
        return this
    }

    fun onMessageBytes(block: (ByteString) -> Unit): WebSocketSession {
        bytesListenerRef.set(block)
        return this
    }

    fun onClosing(block: (code: Int, reason: String) -> Unit): WebSocketSession {
        closingListenerRef.set(block)
        return this
    }

    fun onClosed(block: (code: Int, reason: String) -> Unit): WebSocketSession {
        closedListenerRef.set(block)
        return this
    }

    fun onFailure(block: (error: Throwable, response: Response?) -> Unit): WebSocketSession {
        failureListenerRef.set(block)
        return this
    }

    fun onStateChange(block: (old: WsState, new: WsState) -> Unit): WebSocketSession {
        stateListenerRef.set(block)
        return this
    }

    // ------------------------------------------------------------ 生命周期

    /**
     * 发起连接（异步）。
     *
     * @throws IllegalStateException 重复调用
     */
    fun connect(): WebSocketSession {
        if (!stateRef.compareAndSet(WsState.IDLE, WsState.CONNECTING)) {
            throw IllegalStateException("WebSocketSession 只能 connect() 一次")
        }
        startSender()
        connectExecutor.execute { doConnect() }
        return this
    }

    /**
     * 发送文本消息。
     *
     * @return `false` 表示已关闭 / 队列已满
     */
    fun send(text: String): Boolean = enqueue(WsMessage.Text(text))

    /**
     * 发送二进制消息。
     *
     * @return `false` 表示已关闭 / 队列已满
     */
    fun send(bytes: ByteString): Boolean = enqueue(WsMessage.Binary(bytes))

    /** 主动关闭连接（不会触发自动重连）。 */
    fun close(code: Int = 1000, reason: String = "Normal closure"): Boolean {
        if (stateRef.get().isTerminal) return false
        closedByUser.set(true)
        cancelPendingReconnect()
        stopPing()
        val ws = wsRef.getAndSet(null)
        if (ws == null) {
            setState(WsState.CLOSED)
            notifyClosed(code, reason)
            finishTerminal()
            return true
        }
        setState(WsState.CLOSING)
        return ws.close(code, reason)
    }

    /** 取消连接（等价于 `close(1000, "Cancelled")`）。 */
    fun cancel() {
        close(1000, "Cancelled")
    }

    /** 立即释放资源（不发关闭帧）。幂等。 */
    fun shutdown() {
        if (!stopped.compareAndSet(false, true)) return
        closedByUser.set(true)
        cancelPendingReconnect()
        stopPing()
        wsRef.getAndSet(null)?.cancel()
        queue.clear()
        senderExecutor.shutdownNow()
        scheduledExecutor.shutdownNow()
        ownedExecutor?.shutdownNow()
        if (!stateRef.get().isTerminal) setState(WsState.CLOSED)
        finishTerminal()
    }

    /** 等待进入终态。 */
    fun awaitClosed(timeout: Long, unit: TimeUnit): Boolean = closedLatch.await(timeout, unit)

    /** 等待进入终态（默认 10 秒）。 */
    fun awaitClosed(): Boolean = closedLatch.await(10, TimeUnit.SECONDS)

    // ------------------------------------------------------------ 发送队列

    private fun enqueue(message: WsMessage): Boolean {
        val current = stateRef.get()
        if (current == WsState.CLOSING || current.isTerminal) return false
        if (stopped.get()) return false
        return queue.offer(message)
    }

    private fun startSender() {
        senderExecutor.execute {
            while (!stopped.get()) {
                val message = try {
                    queue.poll(100L, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@execute
                } ?: continue

                val ws = wsRef.get()
                if (ws == null) {
                    // 尚未连接 / 正在重连：放回队列等待（队列满时丢弃最旧消息没有意义，直接结束本轮）
                    queue.offer(message)
                    if (stateRef.get().isTerminal) return@execute
                    try {
                        Thread.sleep(50L)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return@execute
                    }
                    continue
                }
                val sent = when (message) {
                    is WsMessage.Text -> ws.send(message.payload)
                    is WsMessage.Binary -> ws.send(message.payload)
                }
                // sent == false 说明底层发送队列已满或连接已关闭，丢弃该条消息
            }
        }
    }

    // ------------------------------------------------------------ 连接

    private fun doConnect() {
        if (stopped.get() || closedByUser.get()) return
        setState(WsState.CONNECTING)
        val request = try {
            buildRequest()
        } catch (e: Exception) {
            notifyFailure(e, null)
            handleConnectFailure()
            return
        }
        try {
            client.newWebSocket(request, listener)
        } catch (e: Exception) {
            notifyFailure(e, null)
            handleConnectFailure()
        }
    }

    private fun buildRequest(): Request {
        // OkHttp 的 Request.Builder 支持 ws:// / wss://（内部会转成 http/https），
        // 不能用 HttpUrl.toHttpUrl()，它只接受 http/https。
        val builder = try {
            Request.Builder().url(url)
        } catch (e: IllegalArgumentException) {
            Request.Builder().url("https://$url")
        }
        builder.get()
        headers.forEach { (name, value) -> builder.header(name, value) }
        return builder.build()
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (stopped.get() || closedByUser.get()) {
                webSocket.close(1000, "Cancelled")
                return
            }
            wsRef.set(webSocket)
            connectAttempt.set(0)
            setState(WsState.CONNECTED)
            startPing()
            val listener = openListenerRef.get()
            if (listener != null) {
                try {
                    listener(webSocket)
                } catch (_: Throwable) {
                    // 用户回调异常不影响连接
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            messageListenerRef.get()?.let { listener ->
                try {
                    listener(text)
                } catch (_: Throwable) {
                    // ignore
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            bytesListenerRef.get()?.let { listener ->
                try {
                    listener(bytes)
                } catch (_: Throwable) {
                    // ignore
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            setState(WsState.CLOSING)
            closingListenerRef.get()?.let { listener ->
                try {
                    listener(code, reason)
                } catch (_: Throwable) {
                    // ignore
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            wsRef.compareAndSet(webSocket, null)
            stopPing()
            setState(WsState.CLOSED)
            notifyClosed(code, reason)
            val shouldReconnect = !closedByUser.get() && !stopped.get() && code != 1000 && code != 1001
            if (shouldReconnect) {
                scheduleReconnect()
            } else {
                finishTerminal()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            wsRef.compareAndSet(webSocket, null)
            stopPing()
            notifyFailure(t, response)
            if (closedByUser.get() || stopped.get()) {
                setState(WsState.CLOSED)
                finishTerminal()
                return
            }
            handleConnectFailure()
        }
    }

    private fun handleConnectFailure() {
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (stopped.get() || closedByUser.get()) return
        val existing = reconnectFuture.get()
        if (existing != null && !existing.isDone) return

        val attempt = connectAttempt.incrementAndGet()
        if (config.maxRetries >= 0 && attempt > config.maxRetries) {
            setState(WsState.FAILED)
            finishTerminal()
            return
        }
        setState(WsState.RECONNECTING)
        val shift = (attempt - 1).coerceIn(0, 16)
        val delay = minOf(config.retryIntervalMs * (1L shl shift), config.maxRetryIntervalMs)
            .coerceAtLeast(0L)

        val future = scheduledExecutor.schedule({
            reconnectFuture.set(null)
            if (stopped.get() || closedByUser.get()) return@schedule
            setState(WsState.CONNECTING)
            doConnect()
        }, delay, TimeUnit.MILLISECONDS)
        reconnectFuture.set(future)
    }

    private fun cancelPendingReconnect() {
        reconnectFuture.getAndSet(null)?.cancel(false)
    }

    // ------------------------------------------------------------ 心跳

    private fun startPing() {
        val interval = config.pingIntervalMs
        if (interval <= 0L) return
        stopPing()
        pingFuture = scheduledExecutor.scheduleAtFixedRate({
            if (stopped.get() || stateRef.get() != WsState.CONNECTED) return@scheduleAtFixedRate
            wsRef.get()?.send(config.pingPayload)
        }, interval, interval, TimeUnit.MILLISECONDS)
    }

    private fun stopPing() {
        pingFuture?.cancel(false)
        pingFuture = null
    }

    // ------------------------------------------------------------ 状态 / 收尾

    private fun setState(newState: WsState) {
        while (true) {
            val old = stateRef.get()
            if (old == newState) return
            if (!stateRef.compareAndSet(old, newState)) continue
            stateListenerRef.get()?.let { listener ->
                try {
                    listener(old, newState)
                } catch (_: Throwable) {
                    // ignore
                }
            }
            return
        }
    }

    private fun notifyClosed(code: Int, reason: String) {
        closedListenerRef.get()?.let { listener ->
            try {
                listener(code, reason)
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    private fun notifyFailure(error: Throwable, response: Response?) {
        failureListenerRef.get()?.let { listener ->
            try {
                listener(error, response)
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    /** 进入不可恢复的终态：只通知一次，唤醒等待者。 */
    private fun finishTerminal() {
        if (!terminalNotified.compareAndSet(false, true)) return
        closedLatch.countDown()
        senderExecutor.shutdown()
        if (stopped.compareAndSet(false, true)) {
            scheduledExecutor.shutdownNow()
            ownedExecutor?.shutdown()
        }
    }

    private fun daemonFactory(prefix: String): ThreadFactory = ThreadFactory { runnable ->
        Thread(runnable, "$prefix-${THREAD_SEQ.incrementAndGet()}").apply { isDaemon = true }
    }

    companion object {
        private val THREAD_SEQ = AtomicLong(0L)
    }
}

/** WebSocket 状态。 */
enum class WsState {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    CLOSING,
    CLOSED,
    FAILED;

    /** 是否为终态。 */
    val isTerminal: Boolean get() = this == CLOSED || this == FAILED
}

/** WebSocket 配置。 */
data class WebSocketConfig(
    /** 最大重试次数；`-1` 表示无限重连。 */
    val maxRetries: Int = -1,
    /** 首次重连间隔（毫秒）。 */
    val retryIntervalMs: Long = 2000L,
    /** 重连间隔上限（毫秒）。 */
    val maxRetryIntervalMs: Long = 30_000L,
    /** 应用层心跳间隔（毫秒）；`0` 表示关闭。 */
    val pingIntervalMs: Long = 0L,
    /** 心跳帧内容。 */
    val pingPayload: String = "ping",
    /** 发送队列容量。 */
    val queueCapacity: Int = 1024,
    /** 自定义连接执行器；`null` 表示由会话自建（并在关闭时回收）。 */
    val executor: ExecutorService? = null
) {
    init {
        require(queueCapacity > 0) { "queueCapacity 必须 > 0" }
        require(retryIntervalMs >= 0L) { "retryIntervalMs 不能为负数" }
        require(maxRetryIntervalMs >= retryIntervalMs) { "maxRetryIntervalMs 不能小于 retryIntervalMs" }
    }
}

/** 发送队列元素。 */
internal sealed class WsMessage {
    data class Text(val payload: String) : WsMessage()
    data class Binary(val payload: ByteString) : WsMessage()
}
