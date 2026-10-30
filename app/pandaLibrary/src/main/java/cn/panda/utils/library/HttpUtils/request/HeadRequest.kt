package cn.panda.utils.library.HttpUtils.request

import okhttp3.Request
import okhttp3.Response

/**
 * HEAD 请求实现（H2-3）。
 *
 * HEAD 请求不返回 body，只返回头信息。
 * 常用于：检查资源是否存在、获取 Content-Length 用于下载分片。
 */
class HeadRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<HeadRequest>(client, url), HeadRequest {

    override fun buildRequest(): Request {
        val urlBuilder = resolveUrl().newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        return Request.Builder()
            .url(urlBuilder.build())
            .applyCommonConfig()
            .head()
            .build()
    }

    override fun self(): HeadRequest = this
}

// HEAD 请求接口
interface HeadRequest : RequestBuilder<HeadRequest>