package cn.panda.utils.library.HttpUtils.request

import okhttp3.Request

/**
 * OPTIONS 请求实现（H2-3）。
 *
 * OPTIONS 请求用于查询服务端支持的 HTTP 方法 / CORS 预检等。
 * 一般不带请求体，返回头中包含 Allow / Access-Control-Allow-* 等。
 */
class OptionsRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<OptionsRequest>(client, url), OptionsRequest {

    override fun buildRequest(): Request {
        val urlBuilder = resolveUrl().newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        return Request.Builder()
            .url(urlBuilder.build())
            .applyCommonConfig()
            .method("OPTIONS", null)
            .build()
    }

    override fun self(): OptionsRequest = this
}

// OPTIONS 请求接口
interface OptionsRequest : RequestBuilder<OptionsRequest>