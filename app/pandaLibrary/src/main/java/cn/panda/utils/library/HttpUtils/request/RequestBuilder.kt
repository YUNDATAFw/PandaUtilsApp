package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.response.CallbackContext
import cn.panda.utils.library.HttpUtils.response.HttpCallback
import cn.panda.utils.library.HttpUtils.response.HttpResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 基础请求构建器抽象类。
 *
 * H1-2 改造点：
 * 1. 网络执行改走 `OkHttpClient.newCall(...).enqueue()`，由 OkHttp 的 Dispatcher 负责排队与限流
 *    （不再用静态无界线程池）；
 * 2. 回调统一经过 [CallbackEngine] 的串行事件队列（D11），支持在回调里调用其他回调；
 * 3. 新增独立 `onCancel`（D10），默认不进 `onFailure`；
 * 4. `callbackExecutor(...)` 可把回调切到主线程或其他线程池。
 */
abstract class BaseRequestBuilder<T : RequestBuilder<T>>(
    protected val client: okhttp3.OkHttpClient,
    protected val url: String
) : RequestBuilder<T> {

    protected val headers = mutableMapOf<String, MutableList<String>>()
    protected val queries = mutableMapOf<String, String>()
    protected var tag: Any? = null
    protected var closeConnection = false
    protected var onSuccessBlock: ((Int, String) -> Unit)? = null
    protected var onFailureBlock: ((Int, String) -> Unit)? = null
    protected var onStartBlock: (() -> Unit)? = null
    protected var onCompleteBlock: (() -> Unit)? = null
    protected var onSuccessWithContextBlock: ((Int, String, CallbackContext) -> Unit)? = null
    protected var onFailureWithContextBlock: ((Int, String, CallbackContext) -> Unit)? = null
    /** H2-1：带错误体 + 上下文的失败回调。 */
    protected var onFailureWithBodyBlock: ((Int, String, String?, CallbackContext) -> Unit)? = null
    /** H2-1：完整响应回调。 */
    protected var onResponseBlock: ((HttpResponse) -> Unit)? = null
    protected var onCancelBlock: ((CallbackContext) -> Unit)? = null
    protected var cancelAsFailureEnabled = false
    protected var callbackExecutor: Executor? = null
    protected var callback: HttpCallback? = null
    protected val currentCall = AtomicReference<okhttp3.Call?>()

    /** D9：成功判定，默认 200..299。 */
    protected var successPredicate: (Int) -> Boolean = { code -> code in 200..299 }

    /** H2-1：请求开始时间（用于计算耗时）。 */
    protected var startNanos: Long = 0L

    /** H2-3：请求级超时（秒），0 表示沿用客户端级配置。 */
    protected var requestCallTimeoutSeconds: Long = 0L

    @Volatile
    protected var activeEngine: CallbackEngine? = null

    companion object {
        /**
         * 仅为下载 / SSE / WebSocket 等**自管线程**的模块保留。
         * 普通请求已改用 OkHttp Dispatcher（D1），不再使用该线程池。
         */
        private val sharedExecutor: ExecutorService = Executors.newCachedThreadPool()

        /** H2-1：错误体最多读取 1MB，超出截断。 */
        const val MAX_ERROR_BODY_BYTES = 1024 * 1024

        fun shutdownExecutor() {
            sharedExecutor.shutdownNow()
        }
    }

    public val executor: ExecutorService get() = sharedExecutor

    // 通用方法实现
    override fun header(name: String, value: String): T {
        headers[name] = mutableListOf(value)
        return self()
    }

    /** H2-3：追加一个同名请求头（保留旧值），服务端会收到多个同名头。 */
    override fun addHeader(name: String, value: String): T {
        headers.getOrPut(name) { mutableListOf() }.add(value)
        return self()
    }

    override fun headers(headers: Map<String, String>): T {
        headers.forEach { (name, value) ->
            this.headers[name] = mutableListOf(value)
        }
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

    override fun onSuccess(block: (Int, String, CallbackContext) -> Unit): T {
        this.onSuccessWithContextBlock = block
        return self()
    }

    override fun onFailure(block: (Int, String) -> Unit): T {
        this.onFailureBlock = block
        return self()
    }

    override fun onFailure(block: (Int, String, CallbackContext) -> Unit): T {
        this.onFailureWithContextBlock = block
        return self()
    }

    /** H2-1：带错误体（服务端返回的非 2xx body）与上下文的失败回调。 */
    override fun onFailure(block: (Int, String, String?, CallbackContext) -> Unit): T {
        this.onFailureWithBodyBlock = block
        return self()
    }

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    override fun onResponse(block: (HttpResponse) -> Unit): T {
        this.onResponseBlock = block
        return self()
    }

    /** D9：严格模式，只有 `200` 视为成功。 */
    override fun strictSuccess(): T {
        this.successPredicate = { code -> code == 200 }
        return self()
    }

    /** D9：自定义成功码集合。 */
    override fun successCodes(vararg codes: Int): T {
        val accepted = codes.toSet()
        this.successPredicate = { code -> code in accepted }
        return self()
    }

    /** D9：完全自定义成功判定。 */
    override fun successWhen(predicate: (Int) -> Boolean): T {
        this.successPredicate = predicate
        return self()
    }

    /** H2-3：请求级整次调用超时（秒），覆盖客户端级设置。 */
    override fun callTimeout(seconds: Long): T {
        this.requestCallTimeoutSeconds = seconds
        return self()
    }

    /**
     * H2-3：按请求配置派生一个 OkHttpClient。
     *
     * `newBuilder()` 会共享连接池与 Dispatcher，所以派生成本很低。
     */
    protected fun clientForRequest(): okhttp3.OkHttpClient {
        if (requestCallTimeoutSeconds <= 0L) return client
        return client.newBuilder()
            .callTimeout(requestCallTimeoutSeconds, TimeUnit.SECONDS)
            .build()
    }

    override fun onCancel(block: (CallbackContext) -> Unit): T {
        this.onCancelBlock = block
        return self()
    }

    override fun cancelAsFailure(): T {
        this.cancelAsFailureEnabled = true
        return self()
    }

    override fun callbackExecutor(executor: Executor): T {
        this.callbackExecutor = executor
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

    // ------------------------------------------------------------ 公共构建辅助

    /** 解析 URL，无协议时按 `https://` 补全。 */
    protected fun resolveUrl(raw: String = url): okhttp3.HttpUrl {
        return try {
            raw.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$raw".toHttpUrl()
        }
    }

    /**
     * 统一的请求头 / tag / 连接控制写入点。
     *
     * 注意：`Connection: close` 必须显式写入请求头，仅存字段对 OkHttp 无效（H1-6）。
     */
    protected fun Request.Builder.applyCommonConfig(): Request.Builder {
        headers.forEach { (name, values) ->
            values.forEach { value -> addHeader(name, value) }
        }
        if (closeConnection) {
            header("Connection", "close")
        }
        tag?.let { tag(it) }
        return this
    }

    /** 把当前构建器的全部配置复制到另一个构建器（`asSse()` 等派生场景使用）。 */
    protected fun copyConfigTo(target: BaseRequestBuilder<*>) {
        headers.forEach { (name, values) ->
            target.headers[name] = values.toMutableList()
        }
        target.queries.putAll(this.queries)
        target.tag = this.tag
        target.closeConnection = this.closeConnection
        target.onStartBlock = this.onStartBlock
        target.onSuccessBlock = this.onSuccessBlock
        target.onSuccessWithContextBlock = this.onSuccessWithContextBlock
        target.onFailureBlock = this.onFailureBlock
        target.onFailureWithContextBlock = this.onFailureWithContextBlock
        target.onFailureWithBodyBlock = this.onFailureWithBodyBlock
        target.onResponseBlock = this.onResponseBlock
        target.successPredicate = this.successPredicate
        target.onCancelBlock = this.onCancelBlock
        target.cancelAsFailureEnabled = this.cancelAsFailureEnabled
        target.callbackExecutor = this.callbackExecutor
        target.callback = this.callback
        target.onCompleteBlock = this.onCompleteBlock
    }

    /** 为当前请求创建一个新的事件队列（子类自管执行时也可复用）。 */
    protected fun newEngine(): CallbackEngine = CallbackEngine(
        onStartBlock = onStartBlock,
        onSuccessBlock = onSuccessBlock,
        onSuccessWithContext = onSuccessWithContextBlock,
        onFailureBlock = onFailureBlock,
        onFailureWithContext = onFailureWithContextBlock,
        onCancelBlock = onCancelBlock,
        onCompleteBlock = onCompleteBlock,
        legacyCallback = callback,
        cancelAsFailure = cancelAsFailureEnabled,
        callbackExecutor = callbackExecutor,
        onResponseBlock = onResponseBlock,
        onFailureWithBodyBlock = onFailureWithBodyBlock
    )

    override fun cancel() {
        val engine = activeEngine
        engine?.markCanceled()
        currentCall.get()?.cancel()
        engine?.emitCanceled()
    }

    // 执行请求（核心逻辑）
    override fun execute() {
        val engine = newEngine()
        activeEngine = engine
        engine.start()
        startNanos = System.nanoTime()

        val request = try {
            buildRequest()
        } catch (e: Exception) {
            engine.failure(-1, e.message ?: "Build request failed")
            engine.complete()
            return
        }

        val effectiveClient = clientForRequest()
        val call = effectiveClient.newCall(request)
        currentCall.set(call)
        engine.cancelHook = {
            currentCall.get()?.cancel()
            currentCall.compareAndSet(call, null)
        }
        enqueue(call, engine)
    }

    /** 把 [call] 交给 OkHttp Dispatcher 异步执行（D1）。 */
    protected fun enqueue(call: okhttp3.Call, engine: CallbackEngine) {
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                currentCall.compareAndSet(call, null)
                if (engine.isCanceled) {
                    engine.emitCanceled()
                } else {
                    engine.failure(-1, e.message ?: "Unknown error")
                }
                engine.complete()
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                currentCall.compareAndSet(call, null)
                try {
                    handleResponse(engine, response)
                } catch (e: IOException) {
                    if (engine.isCanceled) {
                        engine.emitCanceled()
                    } else {
                        engine.failure(-1, e.message ?: "Read response failed")
                    }
                } catch (e: Exception) {
                    engine.failure(-1, e.message ?: "Read response failed")
                } finally {
                    response.close()
                }
                engine.complete()
            }
        })
    }

    /**
     * 默认响应处理（H2-1）：
     * - 命中成功判定（默认 200..299）→ 读取 body，派发 `onResponse` + `onSuccess`；
     * - 否则 → 读取错误体（最多 1MB），派发 `onResponse` + `onFailure(code, message, errorBody)`。
     *
     * 子类（流式 / 下载 / SSE）可覆写。Response 由 [enqueue] 统一关闭。
     */
    protected open fun handleResponse(engine: CallbackEngine, response: okhttp3.Response) {
        val code = response.code

        if (isSuccess(code)) {
            val bytes = response.body?.bytes() ?: ByteArray(0)
            val snapshot = snapshotOf(response, bytes = bytes, isSuccessful = true)
            engine.response(snapshot)
            engine.success(code, snapshot.string ?: "")
        } else {
            val errorBody = readErrorBody(response)
            val snapshot = snapshotOf(response, errorBody = errorBody, isSuccessful = false)
            engine.response(snapshot)
            engine.failure(code, failureMessage(response), errorBody)
        }
    }

    /** H2-1：把 okhttp 响应快照成 [HttpResponse]（不再持有原生 Response）。 */
    protected fun snapshotOf(
        response: okhttp3.Response,
        bytes: ByteArray? = null,
        errorBody: String? = null,
        isSuccessful: Boolean = response.code in 200..299
    ): HttpResponse {
        return HttpResponse(
            code = response.code,
            message = response.message,
            headers = response.headers.toMultimap(),
            contentType = response.header("Content-Type"),
            bytes = bytes,
            errorBody = errorBody,
            elapsedMs = elapsedMillis(),
            isSuccessful = isSuccessful
        )
    }

    /** D9：当前请求的成功判定。 */
    protected fun isSuccess(code: Int): Boolean = successPredicate(code)

    /** 请求耗时（毫秒）。 */
    protected fun elapsedMillis(): Long {
        if (startNanos == 0L) return 0L
        return (System.nanoTime() - startNanos) / 1_000_000L
    }

    /** 失败信息：优先 reason phrase，空则退化成 `HTTP <code>`。 */
    protected fun failureMessage(response: okhttp3.Response): String {
        val message = response.message
        return if (message.isNullOrBlank()) "HTTP ${response.code}" else message
    }

    /**
     * 读取错误体（最多 [MAX_ERROR_BODY_BYTES]，超出截断并追加标记）。
     *
     * 服务端返回的错误信息往往在 body 里（JSON / HTML），丢掉就没法排查问题。
     */
    protected fun readErrorBody(response: okhttp3.Response): String? {
        val body = response.body ?: return null
        val contentType = response.header("Content-Type")
        return try {
            body.byteStream().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (total < MAX_ERROR_BODY_BYTES) {
                    val read = input.read(buffer, 0, minOf(buffer.size, MAX_ERROR_BODY_BYTES - total))
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    total += read
                }
                val truncated = input.read() != -1
                val bytes = output.toByteArray()
                if (bytes.isEmpty()) {
                    null
                } else {
                    val text = HttpResponse.decode(bytes, contentType)
                    if (truncated) "$text\n...[truncated]" else text
                }
            }
        } catch (t: Throwable) {
            null
        }
    }
}

// 请求构建器接口
interface RequestBuilder<T : RequestBuilder<T>> {
    fun header(name: String, value: String): T
    fun headers(headers: Map<String, String>): T
    fun query(name: String, value: String): T
    fun queries(params: Map<String, String>): T
    fun tag(tag: Any): T
    fun closeConnection(close: Boolean = true): T

    /** H2-3：追加一个同名请求头（保留旧值），服务端会收到多个同名头。 */
    fun addHeader(name: String, value: String): T

    /** H2-3：请求级整次调用超时（秒），覆盖客户端级设置。 */
    fun callTimeout(seconds: Long): T

    /** 旧签名：`onSuccess(code, body)`。 */
    fun onSuccess(block: (Int, String) -> Unit): T

    /** 新签名（D12）：多了 [CallbackContext]，可在回调里转发到其他回调。 */
    fun onSuccess(block: (Int, String, CallbackContext) -> Unit): T

    /** 旧签名：`onFailure(code, error)`。 */
    fun onFailure(block: (Int, String) -> Unit): T

    /** 新签名（D12）。 */
    fun onFailure(block: (Int, String, CallbackContext) -> Unit): T

    /** H2-1：带错误体（服务端返回的非 2xx body）与上下文的失败回调。 */
    fun onFailure(block: (Int, String, String?, CallbackContext) -> Unit): T

    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    fun onResponse(block: (HttpResponse) -> Unit): T

    /** D9：严格模式，只有 `200` 视为成功。 */
    fun strictSuccess(): T

    /** D9：自定义成功码集合。 */
    fun successCodes(vararg codes: Int): T

    /** D9：完全自定义成功判定。 */
    fun successWhen(predicate: (Int) -> Boolean): T

    /**
     * 取消回调（D10）。
     *
     * 设置后，取消**不会**再触发 `onFailure`；不设置时保持旧行为（`onFailure(-1, "Canceled")`）。
     */
    fun onCancel(block: (CallbackContext) -> Unit): T

    /** 取消也当作失败处理（等价于 `onFailure(-1, "Canceled")`，同时仍触发 `onCancel`）。 */
    fun cancelAsFailure(): T

    /** 回调执行线程（默认在 OkHttp 的工作线程上）。 */
    fun callbackExecutor(executor: Executor): T

    fun callback(callback: HttpCallback): T
    fun onStart(block: () -> Unit): T
    fun onComplete(block: () -> Unit): T
    fun execute()
    fun cancel()
}
