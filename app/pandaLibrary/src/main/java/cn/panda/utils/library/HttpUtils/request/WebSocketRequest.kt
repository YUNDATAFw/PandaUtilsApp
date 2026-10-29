package cn.panda.utils.library.HttpUtils.request

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class WebSocketRequestImpl(
    private val client: okhttp3.OkHttpClient,
    private val url: String
) : WebSocketRequest {

    private val headers = mutableMapOf<String, String>()
    private val queries = mutableMapOf<String, String>()
    private var tag: Any? = null
    private var onOpenBlock: ((okhttp3.WebSocket) -> Unit)? = null
    private var onMessageBlock: ((String) -> Unit)? = null
    private var onMessageBytesBlock: ((ByteString) -> Unit)? = null
    private var onClosingBlock: ((Int, String) -> Unit)? = null
    private var onClosedBlock: ((Int, String) -> Unit)? = null
    private var onFailureBlock: ((Throwable, okhttp3.Response?) -> Unit)? = null
    private var currentWebSocket = AtomicReference<okhttp3.WebSocket?>()
    private val connected = AtomicBoolean(false)
    private var maxRetries = 0
    private var retryInterval = 5000L
    private val connectAttempt = AtomicInteger(0)
    private val messageQueue = mutableListOf<Any>()
    private val reconnectExecutor = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)

    override fun header(name: String, value: String): WebSocketRequest {
        headers[name] = value
        return this
    }

    override fun headers(headers: Map<String, String>): WebSocketRequest {
        this.headers.putAll(headers)
        return this
    }

    override fun query(name: String, value: String): WebSocketRequest {
        queries[name] = value
        return this
    }

    override fun queries(params: Map<String, String>): WebSocketRequest {
        this.queries.putAll(params)
        return this
    }

    override fun tag(tag: Any): WebSocketRequest {
        this.tag = tag
        return this
    }

    override fun onOpen(block: (okhttp3.WebSocket) -> Unit): WebSocketRequest {
        this.onOpenBlock = block
        return this
    }

    override fun onMessage(block: (String) -> Unit): WebSocketRequest {
        this.onMessageBlock = block
        return this
    }

    override fun onMessageBytes(block: (ByteString) -> Unit): WebSocketRequest {
        this.onMessageBytesBlock = block
        return this
    }

    override fun onClosing(block: (Int, String) -> Unit): WebSocketRequest {
        this.onClosingBlock = block
        return this
    }

    override fun onClosed(block: (Int, String) -> Unit): WebSocketRequest {
        this.onClosedBlock = block
        return this
    }

    override fun onFailure(block: (Throwable, okhttp3.Response?) -> Unit): WebSocketRequest {
        this.onFailureBlock = block
        return this
    }

    override fun reconnect(maxRetries: Int, retryInterval: Long): WebSocketRequest {
        this.maxRetries = maxRetries
        this.retryInterval = retryInterval
        return this
    }

    override fun connect(): WebSocketRequest {
        cancelled.set(false)
        doConnect()
        return this
    }

    override fun send(text: String): Boolean {
        val ws = currentWebSocket.get()
        return if (ws != null && connected.get()) {
            ws.send(text)
        } else {
            messageQueue.add(text)
            true
        }
    }

    override fun send(bytes: ByteString): Boolean {
        val ws = currentWebSocket.get()
        return if (ws != null && connected.get()) {
            ws.send(bytes)
        } else {
            messageQueue.add(bytes)
            true
        }
    }

    override fun close(code: Int, reason: String): Boolean {
        val ws = currentWebSocket.get()
        cancelled.set(true)
        return ws?.close(code, reason) ?: false
    }

    override fun cancel() {
        close(1000, "Cancelled")
    }

    override fun isConnected(): Boolean = connected.get()

    private fun doConnect() {
        if (cancelled.get()) return

        val request = buildRequest()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
                if (cancelled.get()) {
                    webSocket.close(1000, "Cancelled")
                    return
                }
                currentWebSocket.set(webSocket)
                connected.set(true)
                connectAttempt.set(0)
                // 发送连接前积压的消息
                val queue = synchronized(messageQueue) { messageQueue.toList().also { messageQueue.clear() } }
                queue.forEach { msg ->
                    when (msg) {
                        is String -> webSocket.send(msg)
                        is ByteString -> webSocket.send(msg)
                    }
                }
                onOpenBlock?.invoke(webSocket)
            }

            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                onMessageBlock?.invoke(text)
            }

            override fun onMessage(webSocket: okhttp3.WebSocket, bytes: ByteString) {
                onMessageBytesBlock?.invoke(bytes)
            }

            override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                onClosingBlock?.invoke(code, reason)
            }

            override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                currentWebSocket.set(null)
                connected.set(false)
                onClosedBlock?.invoke(code, reason)
            }

            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
                currentWebSocket.set(null)
                connected.set(false)
                onFailureBlock?.invoke(t, response)
                // 自动重连
                if (!cancelled.get()) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun scheduleReconnect() {
        val attempt = connectAttempt.incrementAndGet()
        if (maxRetries >= 0 && attempt > maxRetries) return

        reconnectExecutor.execute {
            try {
                Thread.sleep(retryInterval)
                doConnect()
            } catch (_: InterruptedException) {
                // 取消重连
            }
        }
    }

    private fun buildRequest(): okhttp3.Request {
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "wss://$url".toHttpUrl()
        }
        val urlBuilder = httpUrl.newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        return okhttp3.Request.Builder()
            .url(urlBuilder.build())
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .tag(tag)
            .build()
    }
}

interface WebSocketRequest {
    fun header(name: String, value: String): WebSocketRequest
    fun headers(headers: Map<String, String>): WebSocketRequest
    fun query(name: String, value: String): WebSocketRequest
    fun queries(params: Map<String, String>): WebSocketRequest
    fun tag(tag: Any): WebSocketRequest

    fun onOpen(block: (okhttp3.WebSocket) -> Unit): WebSocketRequest
    fun onMessage(block: (String) -> Unit): WebSocketRequest
    fun onMessageBytes(block: (ByteString) -> Unit): WebSocketRequest
    fun onClosing(block: (Int, String) -> Unit): WebSocketRequest
    fun onClosed(block: (Int, String) -> Unit): WebSocketRequest
    fun onFailure(block: (Throwable, okhttp3.Response?) -> Unit): WebSocketRequest

    fun reconnect(maxRetries: Int = -1, retryInterval: Long = 5000): WebSocketRequest

    fun connect(): WebSocketRequest
    fun send(text: String): Boolean
    fun send(bytes: ByteString): Boolean
    fun close(code: Int = 1000, reason: String = "Normal closure"): Boolean
    fun cancel()
    fun isConnected(): Boolean
}
