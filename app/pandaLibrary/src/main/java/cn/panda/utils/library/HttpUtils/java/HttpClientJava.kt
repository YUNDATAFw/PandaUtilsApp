package cn.panda.utils.library.HttpUtils.java

import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.request.*
import cn.panda.utils.library.HttpUtils.response.CallbackContext
import cn.panda.utils.library.HttpUtils.response.HttpCallback
import cn.panda.utils.library.HttpUtils.response.HttpResponse
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.*
import okhttp3.ConnectionPool
import okio.ByteString
import java.io.File
import java.net.Proxy
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executor
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Java 友好的 HttpClient 封装类
 * 提供传统的 Builder 模式和完整的 Java 兼容性
 */
class HttpClientJava private constructor(private val client: HttpClient) {

    companion object {
        @JvmStatic
        fun create(): HttpClientJava {
            return HttpClientJava(HttpClient.create())
        }

        @JvmStatic
        fun create(config: HttpClientConfig): HttpClientJava {
            val kotlinClient = HttpClient.Builder().apply {
                config.apply(this)
            }.build()
            return HttpClientJava(kotlinClient)
        }

        @JvmStatic
        fun builder(): Builder {
            return Builder()
        }
    }

    // GET 请求
    fun get(url: String): GetRequestJava {
        return GetRequestJava(client.get(url))
    }

    // POST 请求
    fun post(url: String): PostRequestJava {
        return PostRequestJava(client.post(url))
    }

    // PUT 请求
    fun put(url: String): PutRequestJava {
        return PutRequestJava(client.put(url))
    }

    // DELETE 请求
    fun delete(url: String): DeleteRequestJava {
        return DeleteRequestJava(client.delete(url))
    }

    // PATCH 请求
    fun patch(url: String): PatchRequestJava {
        return PatchRequestJava(client.patch(url))
    }

    // HEAD 请求
    fun head(url: String): HeadRequestJava {
        return HeadRequestJava(client.head(url))
    }

    // OPTIONS 请求
    fun options(url: String): OptionsRequestJava {
        return OptionsRequestJava(client.options(url))
    }

    // 下载请求
    fun download(url: String): DownloadRequestJava {
        return DownloadRequestJava(client.download(url))
    }

    // SSE 请求
    fun sse(url: String): SseRequestJava {
        return SseRequestJava(client.sse(url))
    }

    // WebSocket 请求
    fun webSocket(url: String): WebSocketRequestJava {
        return WebSocketRequestJava(client.webSocket(url))
    }

    // ------------------------------------------------------------ H3-5：流式模块

    /** H3-1：创建下载任务（Java Builder 风格，配置后 `start()`）。 */
    fun downloadTask(url: String, targetFile: File): DownloadTaskJava {
        return DownloadTaskJava(client.okHttpClient, client.absoluteUrl(url), targetFile)
    }

    /** H3-2：创建 SSE 客户端（Java Builder 风格，配置后 `connect()`）。 */
    fun sseClient(url: String): SseClientJava {
        return SseClientJava(client.okHttpClient, client.absoluteUrl(url))
    }

    /** H3-3：创建 WebSocket 会话（Java Builder 风格，配置后 `connect()`）。 */
    fun webSocketSession(url: String): WebSocketSessionJava {
        return WebSocketSessionJava(client.okHttpClient, client.absoluteUrl(url))
    }

    fun shutdown(graceful: Boolean) {
        client.shutdown(graceful)
    }

    /** J1：零参重载，等价于 `shutdown(true)`。 */
    fun shutdown() {
        client.shutdown()
    }

    /**
     * Java 友好的 Builder 类
     */
    class Builder {
        private var connectTimeout: Long = 10L
        private var readTimeout: Long = 10L
        private var writeTimeout: Long = 10L
        private var keepAliveDuration: Long = 300L
        private var maxIdleConnections: Int = 5
        private var followRedirects: Boolean = true
        private var retryOnConnectionFailure: Boolean = true
        private val interceptors = mutableListOf<Interceptor>()
        private var sslSocketFactory: SSLSocketFactory? = null
        private var trustManager: X509TrustManager? = null
        private var hostnameVerifier: HostnameVerifier? = null
        private var connectionSpecs: List<ConnectionSpec>? = null
        private var certificatePinner: CertificatePinner? = null
        private var eventListener: EventListener? = null
        private var cache: Cache? = null
        private var proxy: Proxy? = null
        private var proxyAuthenticator: Authenticator? = null

        // ---- H2-2 新增能力
        private var cookieJar: CookieJar? = null
        private var authenticator: Authenticator? = null
        private var callTimeout: Long = 0L
        private var pingInterval: Long = 0L
        private val networkInterceptors = mutableListOf<Interceptor>()
        private var dispatcher: Dispatcher? = null
        private var maxRequests: Int = 64
        private var maxRequestsPerHost: Int = 5
        private var baseUrl: String? = null
        private val defaultHeaders = mutableMapOf<String, String>()

        fun connectTimeout(seconds: Long): Builder {
            connectTimeout = seconds
            return this
        }

        fun readTimeout(seconds: Long): Builder {
            readTimeout = seconds
            return this
        }

        fun writeTimeout(seconds: Long): Builder {
            writeTimeout = seconds
            return this
        }

        fun keepAliveDuration(seconds: Long): Builder {
            keepAliveDuration = seconds
            return this
        }

        fun maxIdleConnections(count: Int): Builder {
            maxIdleConnections = count
            return this
        }

        fun followRedirects(enabled: Boolean): Builder {
            followRedirects = enabled
            return this
        }

        fun retryOnConnectionFailure(enabled: Boolean): Builder {
            retryOnConnectionFailure = enabled
            return this
        }

        fun addInterceptor(interceptor: Interceptor): Builder {
            interceptors.add(interceptor)
            return this
        }

        fun sslSocketFactory(factory: SSLSocketFactory, trustManager: X509TrustManager): Builder {
            this.sslSocketFactory = factory
            this.trustManager = trustManager
            return this
        }

        fun hostnameVerifier(verifier: HostnameVerifier): Builder {
            this.hostnameVerifier = verifier
            return this
        }

        fun connectionSpecs(specs: List<ConnectionSpec>): Builder {
            this.connectionSpecs = specs
            return this
        }

        fun certificatePinner(pinner: CertificatePinner): Builder {
            this.certificatePinner = pinner
            return this
        }

        fun trustAllCertificates(): Builder {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            sslSocketFactory = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
            }.socketFactory
            trustManager = trustAll
            hostnameVerifier = HostnameVerifier { _, _ -> true }
            return this
        }

        fun eventListener(listener: EventListener): Builder {
            this.eventListener = listener
            return this
        }

        fun cache(cache: Cache): Builder {
            this.cache = cache
            return this
        }

        fun cache(cacheDir: File, maxSize: Long): Builder {
            this.cache = Cache(cacheDir, maxSize)
            return this
        }

        fun noCache(): Builder {
            this.cache = null
            return this
        }

        fun proxy(proxy: Proxy): Builder {
            this.proxy = proxy
            return this
        }

        fun proxyAuthenticator(authenticator: Authenticator): Builder {
            this.proxyAuthenticator = authenticator
            return this
        }

        // ------------------------------------------------------------ H2-2

        /** Cookie 容器（H2-2）：跨请求携带 cookie。 */
        fun cookieJar(cookieJar: CookieJar): Builder {
            this.cookieJar = cookieJar
            return this
        }

        /** 401 认证挑战处理器（H2-2）。 */
        fun authenticator(authenticator: Authenticator): Builder {
            this.authenticator = authenticator
            return this
        }

        /** 整次调用超时（秒，H2-2）；0 表示不限制。 */
        fun callTimeout(seconds: Long): Builder {
            this.callTimeout = seconds
            return this
        }

        /** WebSocket 心跳间隔（秒，H2-2）；0 表示关闭心跳。 */
        fun pingInterval(seconds: Long): Builder {
            this.pingInterval = seconds
            return this
        }

        /** 网络层拦截器（H2-2）。 */
        fun addNetworkInterceptor(interceptor: Interceptor): Builder {
            networkInterceptors.add(interceptor)
            return this
        }

        /** 自定义 Dispatcher（H2-2）。 */
        fun dispatcher(dispatcher: Dispatcher): Builder {
            this.dispatcher = dispatcher
            return this
        }

        /** 全局并发上限（D1，默认 64）。 */
        fun maxRequests(count: Int): Builder {
            require(count > 0) { "maxRequests must be > 0" }
            this.maxRequests = count
            return this
        }

        /** 单主机并发上限（D1，默认 5）。 */
        fun maxRequestsPerHost(count: Int): Builder {
            require(count > 0) { "maxRequestsPerHost must be > 0" }
            this.maxRequestsPerHost = count
            return this
        }

        /** 基础地址（H2-2）：相对路径会拼成 `baseUrl + "/" + path`。 */
        fun baseUrl(baseUrl: String): Builder {
            this.baseUrl = baseUrl
            return this
        }

        /** 单个默认请求头（H2-2）。 */
        fun defaultHeader(name: String, value: String): Builder {
            defaultHeaders[name] = value
            return this
        }

        /** 批量默认请求头（H2-2）。 */
        fun defaultHeaders(headers: Map<String, String>): Builder {
            defaultHeaders.putAll(headers)
            return this
        }

        fun build(): HttpClientJava {
            val kotlinClient = HttpClient.Builder().apply {
                connectTimeout(connectTimeout)
                readTimeout(readTimeout)
                writeTimeout(writeTimeout)
                keepAliveDuration(keepAliveDuration)
                maxIdleConnections(maxIdleConnections)
                followRedirects(followRedirects)
                retryOnConnectionFailure(retryOnConnectionFailure)
                interceptors.forEach { addInterceptor(it) }
                sslSocketFactory?.let { sslSocketFactory(it, trustManager!!) }
                hostnameVerifier?.let { hostnameVerifier(it) }
                connectionSpecs?.let { connectionSpecs(it) }
                certificatePinner?.let { certificatePinner(it) }
                eventListener?.let { eventListener(it) }
                cache?.let { cache(it) }
                proxy?.let { proxy(it) }
                proxyAuthenticator?.let { proxyAuthenticator(it) }
                cookieJar?.let { cookieJar(it) }
                authenticator?.let { authenticator(it) }
                callTimeout(callTimeout)
                pingInterval(pingInterval)
                networkInterceptors.forEach { addNetworkInterceptor(it) }
                dispatcher?.let { dispatcher(it) }
                maxRequests(maxRequests)
                maxRequestsPerHost(maxRequestsPerHost)
                baseUrl?.let { baseUrl(it) }
                defaultHeaders.forEach { (name, value) -> defaultHeader(name, value) }
            }.build()
            return HttpClientJava(kotlinClient)
        }
    }
}

/**
 * HttpClient 配置接口（用于 Java Lambda 配置）
 */
interface HttpClientConfig {
    fun apply(builder: HttpClient.Builder)
}

/**
 * GET 请求 Java 封装
 */
class GetRequestJava(private val request: GetRequest) {

    fun header(name: String, value: String): GetRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): GetRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): GetRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): GetRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): GetRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): GetRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): GetRequestJava = closeConnection(true)

    fun stream(enabled: Boolean): GetRequestJava {
        request.stream(enabled)
        return this
    }

    /** J1：零参重载。 */
    fun stream(): GetRequestJava = stream(true)

    fun onDataChunk(listener: DataChunkListener): GetRequestJava {
        request.onDataChunk { bytes, isLast ->
            listener.onDataChunk(bytes, isLast)
        }
        return this
    }

    fun onStart(listener: StartListener): GetRequestJava {
        request.onStart {
            listener.onStart()
        }
        return this
    }

    fun onSuccess(listener: SuccessListener): GetRequestJava {
        request.onSuccess { code, body ->
            listener.onSuccess(code, body)
        }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): GetRequestJava {
        request.onSuccess { code, body, context ->
            listener.onSuccess(code, body, context)
        }
        return this
    }

    fun onFailure(listener: FailureListener): GetRequestJava {
        request.onFailure { code, error ->
            listener.onFailure(code, error)
        }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): GetRequestJava {
        request.onFailure { code, error, context ->
            listener.onFailure(code, error, context)
        }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): GetRequestJava {
        request.onFailure { code, error, body, context ->
            listener.onFailure(code, error, body, context)
        }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): GetRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): GetRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): GetRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): GetRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): GetRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): GetRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): GetRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): GetRequestJava {
        request.onComplete {
            listener.onComplete()
        }
        return this
    }

    fun callback(callback: HttpCallback): GetRequestJava {
        request.callback(callback)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }

    fun asSse(): SseRequestJava {
        return SseRequestJava(request.asSse())
    }
}

/**
 * POST 请求 Java 封装
 */
class PostRequestJava(private val request: PostRequest) {

    fun header(name: String, value: String): PostRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): PostRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): PostRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): PostRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): PostRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): PostRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): PostRequestJava = closeConnection(true)

    fun field(name: String, value: String): PostRequestJava {
        request.field(name, value)
        return this
    }

    fun fields(fields: Map<String, String>): PostRequestJava {
        request.fields(fields)
        return this
    }

    fun json(json: String): PostRequestJava {
        request.json(json)
        return this
    }

    fun json(body: Any): PostRequestJava {
        request.json(body)
        return this
    }

    fun file(name: String, file: File, mediaType: MediaType?): PostRequestJava {
        request.file(name, file, mediaType)
        return this
    }

    fun file(name: String, file: File, listener: ProgressListener): PostRequestJava {
        request.fileWithProgress(name, file, listener)
        return this
    }

    fun file(name: String, filename: String, file: File, mediaType: MediaType?): PostRequestJava {
        request.fileWithFilename(name, filename, file, mediaType)
        return this
    }

    fun file(name: String, filename: String, file: File, listener: ProgressListener): PostRequestJava {
        request.fileWithFilenameAndProgress(name, filename, file, listener)
        return this
    }

    fun bytes(name: String, filename: String, bytes: ByteArray): PostRequestJava {
        request.bytes(name, filename, bytes)
        return this
    }

    fun multipart(body: MultipartBody): PostRequestJava {
        request.multipart(body)
        return this
    }

    fun uploadProgress(listener: ProgressListener): PostRequestJava {
        request.uploadProgress(listener)
        return this
    }

    fun onStart(listener: StartListener): PostRequestJava {
        request.onStart {
            listener.onStart()
        }
        return this
    }

    fun onSuccess(listener: SuccessListener): PostRequestJava {
        request.onSuccess { code, body ->
            listener.onSuccess(code, body)
        }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): PostRequestJava {
        request.onSuccess { code, body, context ->
            listener.onSuccess(code, body, context)
        }
        return this
    }

    fun onFailure(listener: FailureListener): PostRequestJava {
        request.onFailure { code, error ->
            listener.onFailure(code, error)
        }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): PostRequestJava {
        request.onFailure { code, error, context ->
            listener.onFailure(code, error, context)
        }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): PostRequestJava {
        request.onFailure { code, error, body, context ->
            listener.onFailure(code, error, body, context)
        }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): PostRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): PostRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): PostRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): PostRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): PostRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): PostRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): PostRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): PostRequestJava {
        request.onComplete {
            listener.onComplete()
        }
        return this
    }

    fun callback(callback: HttpCallback): PostRequestJava {
        request.callback(callback)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * PUT 请求 Java 封装
 */
class PutRequestJava(private val request: PutRequest) {

    fun header(name: String, value: String): PutRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): PutRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): PutRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): PutRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): PutRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): PutRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): PutRequestJava = closeConnection(true)

    fun json(json: String): PutRequestJava {
        request.json(json)
        return this
    }

    fun json(body: Any): PutRequestJava {
        request.json(body)
        return this
    }

    fun field(name: String, value: String): PutRequestJava {
        request.field(name, value)
        return this
    }

    fun fields(fields: Map<String, String>): PutRequestJava {
        request.fields(fields)
        return this
    }

    fun onStart(listener: StartListener): PutRequestJava {
        request.onStart {
            listener.onStart()
        }
        return this
    }

    fun onSuccess(listener: SuccessListener): PutRequestJava {
        request.onSuccess { code, body ->
            listener.onSuccess(code, body)
        }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): PutRequestJava {
        request.onSuccess { code, body, context ->
            listener.onSuccess(code, body, context)
        }
        return this
    }

    fun onFailure(listener: FailureListener): PutRequestJava {
        request.onFailure { code, error ->
            listener.onFailure(code, error)
        }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): PutRequestJava {
        request.onFailure { code, error, context ->
            listener.onFailure(code, error, context)
        }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): PutRequestJava {
        request.onFailure { code, error, body, context ->
            listener.onFailure(code, error, body, context)
        }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): PutRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): PutRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): PutRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): PutRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): PutRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): PutRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): PutRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): PutRequestJava {
        request.onComplete {
            listener.onComplete()
        }
        return this
    }

    fun callback(callback: HttpCallback): PutRequestJava {
        request.callback(callback)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * DELETE 请求 Java 封装
 */
class DeleteRequestJava(private val request: DeleteRequest) {

    fun header(name: String, value: String): DeleteRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): DeleteRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): DeleteRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): DeleteRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): DeleteRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): DeleteRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): DeleteRequestJava = closeConnection(true)

    fun json(json: String): DeleteRequestJava {
        request.json(json)
        return this
    }

    fun json(body: Any): DeleteRequestJava {
        request.json(body)
        return this
    }

    fun onStart(listener: StartListener): DeleteRequestJava {
        request.onStart {
            listener.onStart()
        }
        return this
    }

    fun onSuccess(listener: SuccessListener): DeleteRequestJava {
        request.onSuccess { code, body ->
            listener.onSuccess(code, body)
        }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): DeleteRequestJava {
        request.onSuccess { code, body, context ->
            listener.onSuccess(code, body, context)
        }
        return this
    }

    fun onFailure(listener: FailureListener): DeleteRequestJava {
        request.onFailure { code, error ->
            listener.onFailure(code, error)
        }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): DeleteRequestJava {
        request.onFailure { code, error, context ->
            listener.onFailure(code, error, context)
        }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): DeleteRequestJava {
        request.onFailure { code, error, body, context ->
            listener.onFailure(code, error, body, context)
        }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): DeleteRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): DeleteRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): DeleteRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): DeleteRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): DeleteRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): DeleteRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): DeleteRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): DeleteRequestJava {
        request.onComplete {
            listener.onComplete()
        }
        return this
    }

    fun callback(callback: HttpCallback): DeleteRequestJava {
        request.callback(callback)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * 下载请求 Java 封装
 */
class DownloadRequestJava(private val request: DownloadRequest) {

    fun header(name: String, value: String): DownloadRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): DownloadRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): DownloadRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): DownloadRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): DownloadRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): DownloadRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): DownloadRequestJava = closeConnection(true)

    fun to(file: File): DownloadRequestJava {
        request.to(file)
        return this
    }

    fun to(path: String): DownloadRequestJava {
        request.to(path)
        return this
    }

    fun resume(enabled: Boolean): DownloadRequestJava {
        request.resume(enabled)
        return this
    }

    /** J1：零参重载。 */
    fun resume(): DownloadRequestJava = resume(true)

    fun multiThread(threadCount: Int): DownloadRequestJava {
        request.multiThread(threadCount)
        return this
    }

    /** J1：零参重载：默认按 CPU 核数分片。 */
    fun multiThread(): DownloadRequestJava {
        request.multiThread(Runtime.getRuntime().availableProcessors())
        return this
    }

    fun progress(listener: ProgressListener): DownloadRequestJava {
        request.progress(listener)
        return this
    }

    fun onProgress(listener: ProgressListener): DownloadRequestJava {
        request.onProgress { current, total, done ->
            listener.onProgress(current, total, done)
        }
        return this
    }

    fun speedLimit(bytesPerSecond: Long): DownloadRequestJava {
        request.speedLimit(bytesPerSecond)
        return this
    }

    fun verifyMd5(md5: String): DownloadRequestJava {
        request.verifyMd5(md5)
        return this
    }

    fun overwrite(overwrite: Boolean): DownloadRequestJava {
        request.overwrite(overwrite)
        return this
    }

    /** J1：零参重载。 */
    fun overwrite(): DownloadRequestJava = overwrite(true)

    fun onStart(listener: StartListener): DownloadRequestJava {
        request.onStart {
            listener.onStart()
        }
        return this
    }

    fun onSuccess(listener: SuccessListener): DownloadRequestJava {
        request.onSuccess { code, body ->
            listener.onSuccess(code, body)
        }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): DownloadRequestJava {
        request.onSuccess { code, body, context ->
            listener.onSuccess(code, body, context)
        }
        return this
    }

    fun onFailure(listener: FailureListener): DownloadRequestJava {
        request.onFailure { code, error ->
            listener.onFailure(code, error)
        }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): DownloadRequestJava {
        request.onFailure { code, error, context ->
            listener.onFailure(code, error, context)
        }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): DownloadRequestJava {
        request.onFailure { code, error, body, context ->
            listener.onFailure(code, error, body, context)
        }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): DownloadRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): DownloadRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): DownloadRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): DownloadRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): DownloadRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): DownloadRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): DownloadRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): DownloadRequestJava {
        request.onComplete {
            listener.onComplete()
        }
        return this
    }

    fun callback(callback: HttpCallback): DownloadRequestJava {
        request.callback(callback)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * SSE 请求 Java 封装
 */
class SseRequestJava(private val request: SseRequest) {

    fun header(name: String, value: String): SseRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): SseRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): SseRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): SseRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): SseRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): SseRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): SseRequestJava = closeConnection(true)

    fun onEvent(listener: SseEventListener): SseRequestJava {
        request.onEvent { data ->
            listener.onEvent(data)
        }
        return this
    }

    fun onClosed(listener: ClosedListener): SseRequestJava {
        request.onClosed {
            listener.onClosed()
        }
        return this
    }

    fun reconnect(maxRetries: Int, retryInterval: Long): SseRequestJava {
        request.reconnect(maxRetries, retryInterval)
        return this
    }

    /** J1：默认 3 次重试、3 秒间隔。 */
    fun reconnect(): SseRequestJava {
        request.reconnect(3, 3000L)
        return this
    }

    /** J1：只改重试次数，间隔保持默认。 */
    fun reconnect(maxRetries: Int): SseRequestJava {
        request.reconnect(maxRetries, 3000L)
        return this
    }

    fun onStart(listener: StartListener): SseRequestJava {
        request.onStart {
            listener.onStart()
        }
        return this
    }

    fun onSuccess(listener: SuccessListener): SseRequestJava {
        request.onSuccess { code, body ->
            listener.onSuccess(code, body)
        }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): SseRequestJava {
        request.onSuccess { code, body, context ->
            listener.onSuccess(code, body, context)
        }
        return this
    }

    fun onFailure(listener: FailureListener): SseRequestJava {
        request.onFailure { code, error ->
            listener.onFailure(code, error)
        }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): SseRequestJava {
        request.onFailure { code, error, context ->
            listener.onFailure(code, error, context)
        }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): SseRequestJava {
        request.onFailure { code, error, body, context ->
            listener.onFailure(code, error, body, context)
        }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): SseRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): SseRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): SseRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): SseRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): SseRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): SseRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): SseRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): SseRequestJava {
        request.onComplete {
            listener.onComplete()
        }
        return this
    }

    fun callback(callback: HttpCallback): SseRequestJava {
        request.callback(callback)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * PATCH 请求 Java 封装（H2-3）
 */
class PatchRequestJava(private val request: PatchRequest) {

    fun header(name: String, value: String): PatchRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): PatchRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): PatchRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): PatchRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): PatchRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): PatchRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): PatchRequestJava = closeConnection(true)

    fun json(json: String): PatchRequestJava {
        request.json(json)
        return this
    }

    fun json(body: Any): PatchRequestJava {
        request.json(body)
        return this
    }

    fun field(name: String, value: String): PatchRequestJava {
        request.field(name, value)
        return this
    }

    fun fields(fields: Map<String, String>): PatchRequestJava {
        request.fields(fields)
        return this
    }

    fun file(name: String, file: File): PatchRequestJava {
        request.file(name, file)
        return this
    }

    fun file(name: String, filename: String, file: File): PatchRequestJava {
        request.fileWithFilename(name, filename, file)
        return this
    }

    fun file(name: String, file: File, progress: ProgressListener): PatchRequestJava {
        request.fileWithProgress(name, file, progress)
        return this
    }

    fun file(name: String, filename: String, file: File, progress: ProgressListener): PatchRequestJava {
        request.fileWithFilenameAndProgress(name, filename, file, progress)
        return this
    }

    fun uploadProgress(listener: ProgressListener): PatchRequestJava {
        request.uploadProgress(listener)
        return this
    }

    fun multipart(body: MultipartBody): PatchRequestJava {
        request.multipart(body)
        return this
    }

    fun onStart(listener: StartListener): PatchRequestJava {
        request.onStart { listener.onStart() }
        return this
    }

    fun onSuccess(listener: SuccessListener): PatchRequestJava {
        request.onSuccess { code, body -> listener.onSuccess(code, body) }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): PatchRequestJava {
        request.onSuccess { code, body, context -> listener.onSuccess(code, body, context) }
        return this
    }

    fun onFailure(listener: FailureListener): PatchRequestJava {
        request.onFailure { code, error -> listener.onFailure(code, error) }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): PatchRequestJava {
        request.onFailure { code, error, context -> listener.onFailure(code, error, context) }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): PatchRequestJava {
        request.onFailure { code, error, body, context -> listener.onFailure(code, error, body, context) }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): PatchRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): PatchRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): PatchRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): PatchRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): PatchRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): PatchRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): PatchRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): PatchRequestJava {
        request.onComplete { listener.onComplete() }
        return this
    }

    fun callback(callback: HttpCallback): PatchRequestJava {
        request.callback(callback)
        return this
    }

    fun callTimeout(seconds: Long): PatchRequestJava {
        request.callTimeout(seconds)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * HEAD 请求 Java 封装（H2-3）
 */
class HeadRequestJava(private val request: HeadRequest) {

    fun header(name: String, value: String): HeadRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): HeadRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): HeadRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): HeadRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): HeadRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): HeadRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): HeadRequestJava = closeConnection(true)

    fun onStart(listener: StartListener): HeadRequestJava {
        request.onStart { listener.onStart() }
        return this
    }

    fun onSuccess(listener: SuccessListener): HeadRequestJava {
        request.onSuccess { code, body -> listener.onSuccess(code, body) }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): HeadRequestJava {
        request.onSuccess { code, body, context -> listener.onSuccess(code, body, context) }
        return this
    }

    fun onFailure(listener: FailureListener): HeadRequestJava {
        request.onFailure { code, error -> listener.onFailure(code, error) }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): HeadRequestJava {
        request.onFailure { code, error, context -> listener.onFailure(code, error, context) }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): HeadRequestJava {
        request.onFailure { code, error, body, context -> listener.onFailure(code, error, body, context) }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): HeadRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): HeadRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): HeadRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): HeadRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): HeadRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): HeadRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): HeadRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): HeadRequestJava {
        request.onComplete { listener.onComplete() }
        return this
    }

    fun callback(callback: HttpCallback): HeadRequestJava {
        request.callback(callback)
        return this
    }

    fun callTimeout(seconds: Long): HeadRequestJava {
        request.callTimeout(seconds)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

/**
 * OPTIONS 请求 Java 封装（H2-3）
 */
class OptionsRequestJava(private val request: OptionsRequest) {

    fun header(name: String, value: String): OptionsRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): OptionsRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): OptionsRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): OptionsRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): OptionsRequestJava {
        request.tag(tag)
        return this
    }

    fun closeConnection(close: Boolean): OptionsRequestJava {
        request.closeConnection(close)
        return this
    }

    /** J1：零参重载。 */
    fun closeConnection(): OptionsRequestJava = closeConnection(true)

    fun onStart(listener: StartListener): OptionsRequestJava {
        request.onStart { listener.onStart() }
        return this
    }

    fun onSuccess(listener: SuccessListener): OptionsRequestJava {
        request.onSuccess { code, body -> listener.onSuccess(code, body) }
        return this
    }

    /** H4-1：带上下文的成功回调（可在回调内转发 / 取消）。 */
    fun onSuccess(listener: SuccessWithContextListener): OptionsRequestJava {
        request.onSuccess { code, body, context -> listener.onSuccess(code, body, context) }
        return this
    }

    fun onFailure(listener: FailureListener): OptionsRequestJava {
        request.onFailure { code, error -> listener.onFailure(code, error) }
        return this
    }

    /** H4-1：带上下文的失败回调。 */
    fun onFailure(listener: FailureWithContextListener): OptionsRequestJava {
        request.onFailure { code, error, context -> listener.onFailure(code, error, context) }
        return this
    }

    /** H2-1：失败回调（带服务端错误体与上下文）。 */
    fun onFailure(listener: FailureWithBodyListener): OptionsRequestJava {
        request.onFailure { code, error, body, context -> listener.onFailure(code, error, body, context) }
        return this
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(listener: ResponseListener): OptionsRequestJava {
        request.onResponse { response -> listener.onResponse(response) }
        return this
    }

    /** D9：严格模式，只有 200 视为成功。 */
    fun strictSuccess(): OptionsRequestJava {
        request.strictSuccess()
        return this
    }

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): OptionsRequestJava {
        request.successCodes(*codes)
        return this
    }

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: SuccessPredicate): OptionsRequestJava {
        request.successWhen { code -> predicate.test(code) }
        return this
    }

    fun onCancel(listener: CancelListener): OptionsRequestJava {
        request.onCancel { context -> listener.onCancel(context) }
        return this
    }

    fun cancelAsFailure(): OptionsRequestJava {
        request.cancelAsFailure()
        return this
    }

    fun callbackExecutor(executor: Executor): OptionsRequestJava {
        request.callbackExecutor(executor)
        return this
    }

    fun onComplete(listener: CompleteListener): OptionsRequestJava {
        request.onComplete { listener.onComplete() }
        return this
    }

    fun callback(callback: HttpCallback): OptionsRequestJava {
        request.callback(callback)
        return this
    }

    fun callTimeout(seconds: Long): OptionsRequestJava {
        request.callTimeout(seconds)
        return this
    }

    fun cancel() {
        request.cancel()
    }

    fun execute() {
        request.execute()
    }
}

// ==================== Java 回调接口 ====================

interface StartListener {
    fun onStart()
}

interface SuccessListener {
    fun onSuccess(code: Int, body: String)
}

/** H4-1：带 [CallbackContext] 的成功回调（可在回调内转发 / 取消）。 */
interface SuccessWithContextListener {
    fun onSuccess(code: Int, body: String, context: CallbackContext)
}

interface FailureListener {
    fun onFailure(code: Int, error: String)
}

/** H4-1：带 [CallbackContext] 的失败回调。 */
interface FailureWithContextListener {
    fun onFailure(code: Int, error: String, context: CallbackContext)
}

/** H2-1：失败回调（带服务端错误体与上下文，J4）。 */
interface FailureWithBodyListener {
    fun onFailure(code: Int, error: String, body: String?, context: CallbackContext)
}

/** H2-1：完整响应回调（J4）。 */
interface ResponseListener {
    fun onResponse(response: HttpResponse)
}

/** D9：成功判定谓词（J4，避免 Java 直接接触 `Function1`）。 */
interface SuccessPredicate {
    fun test(code: Int): Boolean
}

interface CompleteListener {
    fun onComplete()
}

/** 取消回调（D10）。设置后取消不再触发 [FailureListener]。 */
interface CancelListener {
    fun onCancel(context: CallbackContext)
}

interface DataChunkListener {
    fun onDataChunk(bytes: ByteArray, isLast: Boolean)
}

interface SseEventListener {
    fun onEvent(data: String)
}

interface ClosedListener {
    fun onClosed()
}

/**
 * WebSocket 请求 Java 封装
 */
class WebSocketRequestJava(private val request: WebSocketRequest) {

    fun header(name: String, value: String): WebSocketRequestJava {
        request.header(name, value)
        return this
    }

    fun headers(headers: Map<String, String>): WebSocketRequestJava {
        request.headers(headers)
        return this
    }

    fun query(name: String, value: String): WebSocketRequestJava {
        request.query(name, value)
        return this
    }

    fun queries(params: Map<String, String>): WebSocketRequestJava {
        request.queries(params)
        return this
    }

    fun tag(tag: Any): WebSocketRequestJava {
        request.tag(tag)
        return this
    }

    fun onOpen(listener: WebSocketOpenListener): WebSocketRequestJava {
        request.onOpen { ws -> listener.onOpen(ws) }
        return this
    }

    fun onMessage(listener: WebSocketMessageListener): WebSocketRequestJava {
        request.onMessage { data -> listener.onMessage(data) }
        return this
    }

    fun onMessageBytes(listener: WebSocketMessageBytesListener): WebSocketRequestJava {
        request.onMessageBytes { bytes -> listener.onMessageBytes(bytes) }
        return this
    }

    fun onClosing(listener: WebSocketClosingListener): WebSocketRequestJava {
        request.onClosing { code, reason -> listener.onClosing(code, reason) }
        return this
    }

    fun onClosed(listener: WebSocketClosedListener): WebSocketRequestJava {
        request.onClosed { code, reason -> listener.onClosed(code, reason) }
        return this
    }

    fun onFailure(listener: WebSocketFailureListener): WebSocketRequestJava {
        request.onFailure { error, response -> listener.onFailure(error, response) }
        return this
    }

    fun reconnect(maxRetries: Int, retryInterval: Long): WebSocketRequestJava {
        request.reconnect(maxRetries, retryInterval)
        return this
    }

    /** J1：默认 3 次重试、3 秒间隔。 */
    fun reconnect(): WebSocketRequestJava {
        request.reconnect(3, 3000L)
        return this
    }

    fun connect(): WebSocketRequestJava {
        request.connect()
        return this
    }

    fun send(text: String): Boolean {
        return request.send(text)
    }

    fun send(bytes: ByteString): Boolean {
        return request.send(bytes)
    }

    fun close(code: Int, reason: String): Boolean {
        return request.close(code, reason)
    }

    /** J1：等价于 `close(1000, "")`。 */
    fun close(): Boolean = request.close(1000, "")

    fun cancel() {
        request.cancel()
    }

    fun isConnected(): Boolean {
        return request.isConnected()
    }
}

interface WebSocketOpenListener {
    fun onOpen(webSocket: okhttp3.WebSocket)
}

interface WebSocketMessageListener {
    fun onMessage(data: String)
}

interface WebSocketMessageBytesListener {
    fun onMessageBytes(bytes: ByteString)
}

interface WebSocketClosingListener {
    fun onClosing(code: Int, reason: String)
}

interface WebSocketClosedListener {
    fun onClosed(code: Int, reason: String)
}

interface WebSocketFailureListener {
    fun onFailure(error: Throwable, response: okhttp3.Response?)
}
