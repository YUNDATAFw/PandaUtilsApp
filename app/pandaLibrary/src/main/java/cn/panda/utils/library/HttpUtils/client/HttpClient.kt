package cn.panda.utils.library.HttpUtils.client

import cn.panda.utils.library.HttpUtils.download.DownloadConfig
import cn.panda.utils.library.HttpUtils.download.DownloadTask
import cn.panda.utils.library.HttpUtils.request.*
import cn.panda.utils.library.HttpUtils.sse.SseClient
import cn.panda.utils.library.HttpUtils.sse.SseConfig
import cn.panda.utils.library.HttpUtils.websocket.WebSocketConfig
import cn.panda.utils.library.HttpUtils.websocket.WebSocketSession
import okhttp3.*
import okhttp3.ConnectionPool
import java.io.File
import java.net.Proxy
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

// 确保类的构造函数和成员变量可见性正确
class HttpClient private constructor(
    private val client: OkHttpClient, // 非空类型，确保传入的client一定不为null
    private val baseUrl: String? = null
) {
    companion object {
        @JvmStatic
        fun create(): HttpClient = Builder().build()

        @JvmStatic
        fun create(block: Builder.() -> Unit): HttpClient = Builder().apply(block).build()
    }

    // 所有请求方法：确保返回的RequestImpl都能正确接收非空的client
    fun get(url: String): GetRequest = GetRequestImpl(client, absoluteUrl(url))
    fun post(url: String): PostRequest = PostRequestImpl(client, absoluteUrl(url))
    fun put(url: String): PutRequest = PutRequestImpl(client, absoluteUrl(url))
    fun patch(url: String): PatchRequest = PatchRequestImpl(client, absoluteUrl(url))
    fun delete(url: String): DeleteRequest = DeleteRequestImpl(client, absoluteUrl(url))
    fun head(url: String): HeadRequest = HeadRequestImpl(client, absoluteUrl(url))
    fun options(url: String): OptionsRequest = OptionsRequestImpl(client, absoluteUrl(url))
    fun download(url: String): DownloadRequest = DownloadRequestImpl(client, absoluteUrl(url))
    fun sse(url: String): SseRequest = SseRequestImpl(client, absoluteUrl(url))
    fun webSocket(url: String): WebSocketRequest = WebSocketRequestImpl(client, absoluteUrl(url))

    // ------------------------------------------------------------ H3：流式模块

    /** 底层 OkHttpClient（流式模块 / Java 门面复用）。 */
    internal val okHttpClient: OkHttpClient get() = client

    /** H3-1：创建独立下载任务（单连接 / 多连接 / 断点续传 / 限速）。 */
    fun downloadTask(
        url: String,
        targetFile: File,
        config: DownloadConfig = DownloadConfig()
    ): DownloadTask = DownloadTask(client, absoluteUrl(url), targetFile, config)

    /** H3-2：创建 SSE 客户端（事件模型 / 心跳 / Last-Event-ID 续传）。 */
    fun sseClient(url: String, config: SseConfig = SseConfig()): SseClient =
        SseClient(client, absoluteUrl(url), config)

    /** H3-3：创建 WebSocket 会话（状态机 / 有界队列 / 指数退避重连）。 */
    fun webSocketSession(
        url: String,
        config: WebSocketConfig = WebSocketConfig()
    ): WebSocketSession = WebSocketSession(client, absoluteUrl(url), config)

    /**
     * H2-2：相对路径拼接 `baseUrl`。
     *
     * - 绝对地址（`http://` / `https://` / `ws://` / `wss://`）原样使用；
     * - 相对路径（`/user` 或 `user`）拼成 `baseUrl + "/" + path`；
     * - 没有配置 `baseUrl` 时原样返回（由 `resolveUrl()` 兜底补 `https://`）。
     */
    internal fun absoluteUrl(url: String): String {
        val base = baseUrl?.takeIf { it.isNotBlank() } ?: return url
        val lower = url.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("ws://") || lower.startsWith("wss://")
        ) {
            return url
        }
        return base.trimEnd('/') + "/" + url.trimStart('/')
    }

    /** 关闭客户端，取消所有在途请求并释放连接池 / 缓存。 */
    @JvmOverloads
    fun shutdown(graceful: Boolean = true) {
        val dispatcher = client.dispatcher
        val connectionPool = client.connectionPool

        // H1-2：先取消在途 Call。原实现只关线程池，在途请求会一直挂到超时。
        try {
            dispatcher.cancelAll()
        } catch (t: Throwable) {
            // 关闭流程本身不允许抛异常
        }

        if (graceful) {
            dispatcher.executorService.shutdown()
        } else {
            dispatcher.executorService.shutdownNow()
        }
        connectionPool.evictAll()
        client.cache?.close()
    }

    class Builder {
        // 初始化值都设为非空默认值，避免空值传递
        private var connectTimeout: Long = 10L
        private var readTimeout: Long = 10L
        private var writeTimeout: Long = 10L
        private var keepAliveDuration: Long = 300L
        private var maxIdleConnections: Int = 5
        private var followRedirects: Boolean = true
        private var retryOnConnectionFailure: Boolean = true
        private var interceptors: MutableList<Interceptor> = mutableListOf()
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
        private val networkInterceptors: MutableList<Interceptor> = mutableListOf()
        private var dispatcher: Dispatcher? = null
        private var maxRequests: Int = 64
        private var maxRequestsPerHost: Int = 5
        private var baseUrl: String? = null
        private val defaultHeaders: MutableMap<String, String> = mutableMapOf()

        // 所有链式调用方法保持不变，确保返回Builder自身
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

        /** Cookie 容器（H2-2）：跨请求携带 cookie，可直接用 [MemoryCookieJar]。 */
        fun cookieJar(cookieJar: CookieJar): Builder {
            this.cookieJar = cookieJar
            return this
        }

        /** 401 认证挑战处理器（H2-2）。 */
        fun authenticator(authenticator: Authenticator): Builder {
            this.authenticator = authenticator
            return this
        }

        /** 整次调用超时（秒，H2-2）：覆盖 DNS + 连接 + 写 + 读；0 表示不限制。 */
        fun callTimeout(seconds: Long): Builder {
            this.callTimeout = seconds
            return this
        }

        /** WebSocket 心跳间隔（秒，H2-2）；0 表示关闭心跳。 */
        fun pingInterval(seconds: Long): Builder {
            this.pingInterval = seconds
            return this
        }

        /** 网络层拦截器（H2-2）：能看到重定向 / 重试后的真实网络请求。 */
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

        /** 单个默认请求头（H2-2）：请求本身没设置同名头时才生效。 */
        fun defaultHeader(name: String, value: String): Builder {
            defaultHeaders[name] = value
            return this
        }

        /** 批量默认请求头（H2-2）。 */
        fun defaultHeaders(headers: Map<String, String>): Builder {
            defaultHeaders.putAll(headers)
            return this
        }

        fun build(): HttpClient {
            // 修复点1：显式创建ConnectionPool，避免类型推导问题
            val connectionPool = ConnectionPool(
                maxIdleConnections = maxIdleConnections,
                keepAliveDuration = keepAliveDuration,
                timeUnit = TimeUnit.SECONDS
            )

            // 修复点2：分步构建OkHttpClient，避免apply块导致的空值误判
            val okHttpBuilder = OkHttpClient.Builder()
                .connectTimeout(connectTimeout, TimeUnit.SECONDS)
                .readTimeout(readTimeout, TimeUnit.SECONDS)
                .writeTimeout(writeTimeout, TimeUnit.SECONDS)
                .connectionPool(connectionPool)
                .followRedirects(followRedirects)
                .retryOnConnectionFailure(retryOnConnectionFailure)

            // 单独处理拦截器，避免apply块的空值问题
            interceptors.forEach { interceptor ->
                okHttpBuilder.addInterceptor(interceptor)
            }

            // SSL 配置
            sslSocketFactory?.let { okHttpBuilder.sslSocketFactory(it, trustManager!!) }
            hostnameVerifier?.let { okHttpBuilder.hostnameVerifier(it) }
            connectionSpecs?.let { okHttpBuilder.connectionSpecs(it) }
            certificatePinner?.let { okHttpBuilder.certificatePinner(it) }

            // 扩展配置
            eventListener?.let { okHttpBuilder.eventListener(it) }
            cache?.let { okHttpBuilder.cache(it) }
            proxy?.let { okHttpBuilder.proxy(it) }
            proxyAuthenticator?.let { okHttpBuilder.proxyAuthenticator(it) }
            cookieJar?.let { okHttpBuilder.cookieJar(it) }
            authenticator?.let { okHttpBuilder.authenticator(it) }

            // H2-2：并发限制（D1）
            val effectiveDispatcher = dispatcher ?: Dispatcher().also {
                it.maxRequests = maxRequests
                it.maxRequestsPerHost = maxRequestsPerHost
            }
            okHttpBuilder.dispatcher(effectiveDispatcher)

            // H2-2：整次调用超时 / WebSocket 心跳
            if (callTimeout > 0L) {
                okHttpBuilder.callTimeout(callTimeout, TimeUnit.SECONDS)
            }
            if (pingInterval > 0L) {
                okHttpBuilder.pingInterval(pingInterval, TimeUnit.SECONDS)
            }

            // H2-2：网络层拦截器
            networkInterceptors.forEach { interceptor ->
                okHttpBuilder.addNetworkInterceptor(interceptor)
            }

            // H2-2：默认请求头（请求已设置同名头时以请求为准）
            if (defaultHeaders.isNotEmpty()) {
                val headers = defaultHeaders.toMap()
                okHttpBuilder.addInterceptor { chain ->
                    val request = chain.request()
                    val builder = request.newBuilder()
                    headers.forEach { (name, value) ->
                        if (request.header(name) == null) {
                            builder.header(name, value)
                        }
                    }
                    chain.proceed(builder.build())
                }
            }

            return HttpClient(okHttpBuilder.build(), baseUrl)
        }
    }
}