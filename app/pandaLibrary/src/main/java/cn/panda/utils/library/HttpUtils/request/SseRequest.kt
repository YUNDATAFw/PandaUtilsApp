package cn.panda.utils.library.HttpUtils.request

import okhttp3.Request
import okhttp3.Response

/**
 * SSE (Server-Sent Events) 请求实现。
 *
 * H1-4 修复点：
 * 1. **取消不再触发重连**（原先 `cancel()` 抛出的 IOException 被当成连接失败）；
 * 2. 解析器按规范支持 `data` / `event` / `id` / `retry` / 注释行 / 多行 data / `[DONE]`；
 * 3. 只有真正的连接错误才重连，正常 EOF 或 `[DONE]` 直接结束；
 * 4. 响应体一定关闭；`onClosed` 恰好一次；回调异常不影响流。
 */
class SseRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<SseRequest>(client, url), SseRequest {

    private var onEventBlock: ((String) -> Unit)? = null
    private var onClosedBlock: (() -> Unit)? = null
    private var maxRetries = 3
    private var retryInterval = 3000L

    // SSE 特有方法
    override fun onEvent(block: (String) -> Unit): SseRequest {
        this.onEventBlock = block
        return this
    }

    override fun onClosed(block: () -> Unit): SseRequest {
        this.onClosedBlock = block
        return this
    }

    override fun reconnect(maxRetries: Int, retryInterval: Long): SseRequest {
        this.maxRetries = maxRetries
        this.retryInterval = retryInterval
        return this
    }

    // 构建 SSE 请求（核心）
    override fun buildRequest(): Request {
        val urlBuilder = resolveUrl().newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        return Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .header("Connection", "keep-alive")
            .applyCommonConfig()
            .get()
            .build()
    }

    // 执行 SSE 请求（支持自动重连）
    override fun execute() {
        val engine = newEngine()
        activeEngine = engine
        engine.start()
        startNanos = System.nanoTime()

        executor.execute {
            var retries = 0
            var closedNotified = false
            try {
                while (true) {
                    if (engine.isCanceled) break
                    try {
                        val call = client.newCall(buildRequest())
                        currentCall.set(call)
                        call.execute().use { response -> consume(response, engine) }

                        if (engine.isCanceled) {
                            engine.emitCanceled()
                            return@execute
                        }
                        // 正常 EOF 或收到 [DONE]：结束，不重连。
                        engine.success(200, "")
                        closedNotified = true
                        notifyClosed()
                        return@execute
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        engine.emitCanceled()
                        return@execute
                    } catch (e: Exception) {
                        if (engine.isCanceled) {
                            engine.emitCanceled()
                            return@execute
                        }
                        retries++
                        if (maxRetries != -1 && retries > maxRetries) {
                            engine.failure(-1, "Max retries exceeded: ${e.message}")
                            return@execute
                        }
                        if (retryInterval > 0) {
                            try {
                                Thread.sleep(retryInterval)
                            } catch (interrupted: InterruptedException) {
                                Thread.currentThread().interrupt()
                                engine.emitCanceled()
                                return@execute
                            }
                        }
                    } finally {
                        currentCall.set(null)
                    }
                }
            } finally {
                currentCall.set(null)
                if (!closedNotified) notifyClosed()
                engine.complete()
            }
        }
    }

    /**
     * 读取并解析一次连接。收到 `[DONE]` 哨兵会停止派发并返回。
     */
    private fun consume(response: Response, engine: CallbackEngine) {
        if (!isSuccess(response.code)) {
            throw IllegalStateException("SSE connection failed: ${response.code}")
        }
        val body = response.body ?: throw IllegalStateException("SSE response has no body")

        val dataLines = ArrayList<String>(1)
        var done = false

        fun dispatch() {
            if (dataLines.isEmpty()) return
            val payload = dataLines.joinToString("\n")
            dataLines.clear()
            if (payload.trim() == DONE_SENTINEL) {
                done = true
                return
            }
            try {
                onEventBlock?.invoke(payload)
            } catch (t: Throwable) {
                // 事件回调异常不得中断流
            }
        }

        body.charStream().buffered().use { reader ->
            while (!done && !engine.isCanceled) {
                val line = reader.readLine() ?: break
                when {
                    line.isEmpty() -> dispatch()
                    line.startsWith(":") -> Unit // 注释 / 心跳
                    line.startsWith("data:") -> dataLines.add(line.removePrefix("data:").removePrefix(" "))
                    line.startsWith("event:") -> Unit // 事件类型当前不对外暴露
                    line.startsWith("id:") -> Unit
                    line.startsWith("retry:") -> {
                        line.removePrefix("retry:").trim().toLongOrNull()
                            ?.let { if (it >= 0) retryInterval = it }
                    }
                    else -> Unit
                }
            }
            if (!done) dispatch()
        }

        if (engine.isCanceled) throw InterruptedException("Canceled")
    }

    private fun notifyClosed() {
        try {
            onClosedBlock?.invoke()
        } catch (t: Throwable) {
            // 关闭回调异常不影响请求收尾
        }
    }

    override fun self(): SseRequest = this

    private companion object {
        const val DONE_SENTINEL = "[DONE]"
    }
}

// SSE 请求接口（保持原有签名）
interface SseRequest : RequestBuilder<SseRequest> {
    fun onEvent(block: (String) -> Unit): SseRequest
    fun onClosed(block: () -> Unit): SseRequest
    fun reconnect(maxRetries: Int = 3, retryInterval: Long = 3000): SseRequest
}
