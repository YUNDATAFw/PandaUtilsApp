package cn.panda.utils.library.HttpUtils.request

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response

/**
 * GET 请求实现。
 *
 * H1-6 修复点：
 * 1. `closeConnection(true)` 真正写入 `Connection: close`（原先只是存字段）；
 * 2. `asSse()` 完整转发 header / query / tag / 回调（原先新建实例后全部丢失）；
 * 3. `stream()` 用「读空判定」而不是 `bytesRead < buffer.size` 判断最后一块，
 *    并且读完必定关闭响应体，不再泄漏连接。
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
        val sse = SseRequestImpl(client, url)
        // 先复制通用配置，再补 SSE 默认头（避免被复制覆盖）。
        copyConfigTo(sse)
        sse.header("Accept", "text/event-stream")
        return sse
    }

    // 构建 GET 请求
    override fun buildRequest(): Request {
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$url".toHttpUrl()
        }

        val urlBuilder = httpUrl.newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        return Request.Builder()
            .url(urlBuilder.build())
            .get()
            .applyCommonConfig()
            .build()
    }

    /**
     * 流式响应：按块回调，最后一块（EOF 前的那一块）标记 `isLast = true`。
     *
     * 实现要点：多读一块做前瞻，只有「再读一次是 EOF」时才把当前块标记为最后一块，
     * 因此 8192 字节对齐的 body 也不会误判。
     */
    override fun handleResponse(engine: CallbackEngine, response: Response) {
        val streamBlock = onDataChunkBlock
        if (!streamEnabled || streamBlock == null) {
            super.handleResponse(engine, response)
            return
        }

        if (!isSuccess(response.code)) {
            // H2-1：失败时同样给出错误体与完整响应快照
            val errorBody = readErrorBody(response)
            engine.response(snapshotOf(response, errorBody = errorBody, isSuccessful = false))
            engine.failure(response.code, failureMessage(response), errorBody)
            return
        }

        val body = response.body
        if (body == null) {
            engine.success(response.code, "")
            return
        }

        body.byteStream().use { input ->
            val buffer = ByteArray(STREAM_BUFFER_SIZE)
            var current = input.read(buffer)
            while (current != -1) {
                val chunk = buffer.copyOf(current)
                val next = input.read(buffer)
                val isLast = next == -1
                streamBlock(chunk, isLast)
                if (isLast) break
                current = next
            }
        }

        engine.success(response.code, "")
    }

    override fun self(): GetRequest = this

    private companion object {
        const val STREAM_BUFFER_SIZE = 8192
    }
}

// GET 请求接口（保持原有签名）
interface GetRequest : RequestBuilder<GetRequest> {
    fun stream(enabled: Boolean = true): GetRequest
    fun onDataChunk(block: (ByteArray, Boolean) -> Unit): GetRequest
    fun asSse(): SseRequest
}
