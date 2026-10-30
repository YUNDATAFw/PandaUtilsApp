package cn.panda.utils.library.HttpUtils.client

import cn.panda.utils.library.HttpUtils.request.*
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
    private val client: OkHttpClient // 非空类型，确保传入的client一定不为null
) {
    companion object {
        @JvmStatic
        fun create(): HttpClient = Builder().build()

        @JvmStatic
        fun create(block: Builder.() -> Unit): HttpClient = Builder().apply(block).build()
    }

    // 所有请求方法：确保返回的RequestImpl都能正确接收非空的client
    fun get(url: String): GetRequest = GetRequestImpl(client, url)
    fun post(url: String): PostRequest = PostRequestImpl(client, url)
    fun put(url: String): PutRequest = PutRequestImpl(client, url)
    fun delete(url: String): DeleteRequest = DeleteRequestImpl(client, url)
    fun download(url: String): DownloadRequest = DownloadRequestImpl(client, url)
    fun sse(url: String): SseRequest = SseRequestImpl(client, url)
    fun webSocket(url: String): WebSocketRequest = WebSocketRequestImpl(client, url)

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

            return HttpClient(okHttpBuilder.build())
        }
    }
}