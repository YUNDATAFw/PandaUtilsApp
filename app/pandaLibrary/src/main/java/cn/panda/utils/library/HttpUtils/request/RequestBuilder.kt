package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.response.HttpCallback
import okhttp3.Request
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * 基础请求构建器抽象类（无任何废弃 API）
 */
abstract class BaseRequestBuilder<T : RequestBuilder<T>>(
    protected val client: okhttp3.OkHttpClient,
    protected val url: String
) : RequestBuilder<T> {
    protected val headers = mutableMapOf<String, String>()
    protected val queries = mutableMapOf<String, String>()
    protected var tag: Any? = null
    protected var closeConnection = false
    protected var onSuccessBlock: ((Int, String) -> Unit)? = null
    protected var onFailureBlock: ((Int, String) -> Unit)? = null
    protected var onStartBlock: (() -> Unit)? = null
    protected var onCompleteBlock: (() -> Unit)? = null
    protected var callback: HttpCallback? = null
    protected val currentCall = AtomicReference<okhttp3.Call?>()

    companion object {
        private val sharedExecutor: ExecutorService = Executors.newCachedThreadPool()

        fun shutdownExecutor() {
            sharedExecutor.shutdownNow()
        }
    }

    public val executor: ExecutorService get() = sharedExecutor

    // 通用方法实现（无废弃 API）
    override fun header(name: String, value: String): T {
        headers[name] = value
        return self()
    }

    override fun headers(headers: Map<String, String>): T {
        this.headers.putAll(headers)
        return self()
    }

    override fun query(name: String, value: String): T {
        queries[name] = value
        return self()
    }

    override fun queries(params: Map<String, String>): T {
        this.queries.putAll(params)
        return self()
    }

    override fun tag(tag: Any): T {
        this.tag = tag
        return self()
    }

    override fun closeConnection(close: Boolean): T {
        this.closeConnection = close
        return self()
    }

    override fun onSuccess(block: (Int, String) -> Unit): T {
        this.onSuccessBlock = block
        return self()
    }

    override fun onFailure(block: (Int, String) -> Unit): T {
        this.onFailureBlock = block
        return self()
    }

    override fun callback(callback: HttpCallback): T {
        this.callback = callback
        return self()
    }

    override fun onStart(block: () -> Unit): T {
        this.onStartBlock = block
        return self()
    }

    override fun onComplete(block: () -> Unit): T {
        this.onCompleteBlock = block
        return self()
    }

    // 子类必须实现的抽象方法
    protected abstract fun self(): T
    protected abstract fun buildRequest(): Request

    override fun cancel() {
        currentCall.get()?.cancel()
    }

    // 执行请求（核心逻辑）
    override fun execute() {
        executor.execute {
            try {
                onStartBlock?.invoke()

                val request = buildRequest()
                val call = client.newCall(request)
                currentCall.set(call)
                val response = call.execute()

                // 处理响应
                try {
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: ""
                        onSuccessBlock?.invoke(response.code, body)
                        callback?.onSuccess(response.code, body)
                    } else {
                        onFailureBlock?.invoke(response.code, response.message)
                        callback?.onFailure(response.code, response.message)
                    }
                } finally {
                    response.close()
                }
            } catch (e: Exception) {
                onFailureBlock?.invoke(-1, e.message ?: "Unknown error")
                callback?.onFailure(-1, e.message ?: "Unknown error")
            } finally {
                currentCall.set(null)
                onCompleteBlock?.invoke()
            }
        }
    }
}

// 请求构建器接口（保持原有签名）
interface RequestBuilder<T : RequestBuilder<T>> {
    fun header(name: String, value: String): T
    fun headers(headers: Map<String, String>): T
    fun query(name: String, value: String): T
    fun queries(params: Map<String, String>): T
    fun tag(tag: Any): T
    fun closeConnection(close: Boolean = true): T
    fun onSuccess(block: (Int, String) -> Unit): T
    fun onFailure(block: (Int, String) -> Unit): T
    fun callback(callback: HttpCallback): T
    fun onStart(block: () -> Unit): T
    fun onComplete(block: () -> Unit): T
    fun execute()
    fun cancel()
}