package cn.panda.utils.library.HttpUtils.request

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONException
import org.json.JSONObject

/**
 * GET 请求实现（完全使用 OkHttp 4.x 最新 API）
 */
class GetRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<GetRequest>(client, url), GetRequest {
    private var streamEnabled = false
    private var onDataChunkBlock: ((ByteArray, Boolean) -> Unit)? = null

    // GET 特有方法
    override fun stream(enabled: Boolean): GetRequest {
        this.streamEnabled = enabled
        return this
    }

    override fun onDataChunk(block: (ByteArray, Boolean) -> Unit): GetRequest {
        this.onDataChunkBlock = block
        return this
    }

    override fun asSse(): SseRequest {
        header("Accept", "text/event-stream")
        return SseRequestImpl(client, url)
    }

    // 构建 GET 请求（核心：无任何废弃 API）
    override fun buildRequest(): Request {
        // 1. 解析 URL（使用 OkHttp 4.x 扩展函数 toHttpUrl()）
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            // 兼容无协议的 URL
            "https://$url".toHttpUrl()
        }

        // 2. 添加查询参数
        val urlBuilder = httpUrl.newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        // 3. 构建请求（使用最新 Headers.Builder）
        val requestBuilder = Request.Builder()
            .url(urlBuilder.build())
            .get()

        // 4. 添加请求头（直接构建，无废弃 API）
        headers.forEach { (k, v) -> requestBuilder.header(k, v) }
        tag?.let { requestBuilder.tag(it) }

        return requestBuilder.build()
    }

    // 执行请求（支持流式响应）
    override fun execute() {
        if (streamEnabled && onDataChunkBlock != null) {
            executor.execute {
                try {
                    onStartBlock?.invoke()
                    val request = buildRequest()
                    val call = client.newCall(request)
                    currentCall.set(call)
                    val response = call.execute()

                    if (response.isSuccessful) {
                        val body = response.body ?: return@execute
                        val inputStream = body.byteStream()
                        val buffer = ByteArray(8192)
                        var bytesRead: Int

                        // 流式读取数据
                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            val isLast = bytesRead < buffer.size
                            onDataChunkBlock?.invoke(buffer.copyOf(bytesRead), isLast)
                        }
                        onDataChunkBlock?.invoke(ByteArray(0), true)
                        onSuccessBlock?.invoke(response.code, "")
                        callback?.onSuccess(response.code, "")
                    } else {
                        onFailureBlock?.invoke(response.code, response.message)
                        callback?.onFailure(response.code, response.message)
                    }
                } catch (e: Exception) {
                    onFailureBlock?.invoke(-1, e.message ?: "Stream error")
                    callback?.onFailure(-1, e.message ?: "Stream error")
                } finally {
                    currentCall.set(null)
                    onCompleteBlock?.invoke()
                }
            }
        } else {
            super.execute()
        }
    }

    override fun self(): GetRequest = this
}

// GET 请求接口（保持原有签名）
interface GetRequest : RequestBuilder<GetRequest> {
    fun stream(enabled: Boolean = true): GetRequest
    fun onDataChunk(block: (ByteArray, Boolean) -> Unit): GetRequest
    fun asSse(): SseRequest
}