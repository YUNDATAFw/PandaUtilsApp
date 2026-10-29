package cn.panda.utils.library.HttpUtils.request

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
/**
 * SSE (Server-Sent Events) 请求实现（无废弃 API）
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
        // 解析 URL（最新 API）
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$url".toHttpUrl()
        }

        // 添加查询参数
        val urlBuilder = httpUrl.newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        // 构建请求（SSE 必须的请求头）
        return Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .header("Connection", "keep-alive")
            // 直接添加 headers（无废弃 API）
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .tag(tag)
            .get()
            .build()
    }

    // 执行 SSE 请求（支持自动重连）
    override fun execute() {
        executor.execute {
            var connectAttempt = 0

            try {
                while (connectAttempt <= maxRetries || maxRetries == -1) {
                    try {
                        onStartBlock?.invoke()
                        val request = buildRequest()
                        val call = client.newCall(request)
                        currentCall.set(call)
                        val response = call.execute()

                        if (!response.isSuccessful) {
                            throw Exception("SSE connection failed: ${response.code}")
                        }

                        val reader = response.body?.byteStream()?.bufferedReader() ?: return@execute
                        var line: String?

                        while (reader.readLine().also { line = it } != null) {
                            if (line.isNullOrEmpty()) continue
                            if (line!!.startsWith("data: ")) {
                                val data = line!!.substring(6).trim()
                                if (data != "[DONE]") {
                                    onEventBlock?.invoke(data)
                                } else {
                                    break
                                }
                            }
                        }

                        onClosedBlock?.invoke()
                        response.close()
                        return@execute // 正常结束
                    } catch (e: Exception) {
                        connectAttempt++
                        if (maxRetries == -1 || connectAttempt <= maxRetries) {
                            Thread.sleep(retryInterval)
                        } else {
                            onFailureBlock?.invoke(-1, "Max retries exceeded: ${e.message}")
                            callback?.onFailure(-1, "Max retries exceeded: ${e.message}")
                            return@execute
                        }
                    }
                }
            } finally {
                onCompleteBlock?.invoke()
            }
        }
    }

    override fun self(): SseRequest = this
}

// SSE 请求接口（保持原有签名）
interface SseRequest : RequestBuilder<SseRequest> {
    fun onEvent(block: (String) -> Unit): SseRequest
    fun onClosed(block: () -> Unit): SseRequest
    fun reconnect(maxRetries: Int = 3, retryInterval: Long = 3000): SseRequest
}