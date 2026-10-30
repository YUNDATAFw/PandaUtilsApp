package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogSinks
import cn.panda.utils.library.HttpUtils.response.CallbackContext
import cn.panda.utils.library.HttpUtils.response.HttpCallback
import cn.panda.utils.library.HttpUtils.response.HttpResponse
import java.util.ArrayDeque
import java.util.concurrent.Executor

/**
 * 单请求回调事件队列（D11）。
 *
 * 语义保证：
 * 1. **串行**：同一请求的所有回调在同一线程按入队顺序执行；
 * 2. **非递归**：回调里再触发的事件只是入队，由外层 `drain()` 继续消费，不会栈溢出；
 * 3. **完成一次**：`onComplete` 只会触发一次（无论用户是否手动 `ctx.complete()`）；
 * 4. **异常隔离**：用户回调抛异常只记日志，不会被当作请求失败再触发一次 `onFailure`；
 * 5. **防死循环**：单请求事件总数超过 [MAX_EVENTS] 后拒绝后续事件并告警。
 */
class CallbackEngine internal constructor(
    private val onStartBlock: (() -> Unit)?,
    private val onSuccessBlock: ((Int, String) -> Unit)?,
    private val onSuccessWithContext: ((Int, String, CallbackContext) -> Unit)?,
    private val onFailureBlock: ((Int, String) -> Unit)?,
    private val onFailureWithContext: ((Int, String, CallbackContext) -> Unit)?,
    private val onCancelBlock: ((CallbackContext) -> Unit)?,
    private val onCompleteBlock: (() -> Unit)?,
    private val legacyCallback: HttpCallback?,
    private val cancelAsFailure: Boolean,
    private val callbackExecutor: Executor?,
    /** H2-1：完整响应回调（成功 / 失败都会触发一次）。 */
    private val onResponseBlock: ((HttpResponse) -> Unit)? = null,
    /** H2-1：带错误体 + 上下文的失败回调。 */
    private val onFailureWithBodyBlock: ((Int, String, String?, CallbackContext) -> Unit)? = null
) : CallbackContext {

    private val lock = Any()
    private val queue = ArrayDeque<() -> Unit>()

    private var draining = false

    @Volatile
    private var completed = false

    @Volatile
    private var cancelEventEmitted = false
    private var eventCount = 0
    private var overflowReported = false

    @Volatile
    private var canceled = false

    /** `CallbackContext.cancel()` 时用于真正打断 OkHttp Call。 */
    @Volatile
    var cancelHook: (() -> Unit)? = null

    override val isCanceled: Boolean get() = canceled

    fun markCanceled() {
        canceled = true
    }

    // ------------------------------------------------------------ 事件入口

    fun start() {
        enqueue { onStartBlock?.invoke() }
    }

    override fun success(code: Int, body: String) {
        enqueue { dispatchSuccess(code, body) }
    }

    override fun success(body: String) = success(200, body)

    override fun failure(code: Int, error: String) {
        enqueue { dispatchFailure(code, error, null) }
    }

    override fun failure(code: Int, error: String, body: String?) {
        enqueue { dispatchFailure(code, error, body) }
    }

    /** H2-1：派发完整响应快照。 */
    fun response(response: HttpResponse) {
        enqueue { dispatchResponse(response) }
    }

    override fun complete() {
        enqueue { dispatchComplete() }
    }

    override fun cancel() {
        markCanceled()
        cancelHook?.invoke()
        emitCanceled()
    }

    /** 请求被取消时由执行器调用（`Call.cancel()` 之后）。 */
    fun emitCanceled() {
        enqueue { dispatchCanceled() }
    }

    // ------------------------------------------------------------ 分发

    private fun dispatchSuccess(code: Int, body: String) {
        if (completed) return
        if (cancelEventEmitted) {
            warn("请求已取消，丢弃迟到的成功回调(code=$code)")
            return
        }
        onSuccessBlock?.invoke(code, body)
        onSuccessWithContext?.invoke(code, body, this)
        legacyCallback?.onSuccess(code, body)
    }

    /** H2-1：完整响应回调。成功与失败都会触发，且只触发一次。 */
    private fun dispatchResponse(response: HttpResponse) {
        if (completed) return
        if (cancelEventEmitted) {
            warn("请求已取消，丢弃迟到的响应回调(code=${response.code})")
            return
        }
        onResponseBlock?.invoke(response)
    }

    private fun dispatchFailure(code: Int, error: String, body: String?) {
        if (completed) return
        if (cancelEventEmitted) {
            warn("请求已取消，丢弃迟到的失败回调(code=$code)")
            return
        }
        invokeFailure(code, error, body)
    }

    private fun invokeFailure(code: Int, error: String, body: String? = null) {
        onFailureBlock?.invoke(code, error)
        onFailureWithContext?.invoke(code, error, this)
        onFailureWithBodyBlock?.invoke(code, error, body, this)
        legacyCallback?.onFailure(code, error)
    }

    private fun dispatchCanceled() {
        // 请求已经结束（回调全部派发完）后再到的 cancel 是 no-op，
        // 否则「响应刚好读完 + 用户点取消」会同时报告成功和失败。
        if (completed) return
        if (cancelEventEmitted) return
        cancelEventEmitted = true

        // 兼容旧行为：没设置 onCancel 且没开启 cancelAsFailure 时，仍然走 onFailure(-1, "Canceled")
        if (onCancelBlock == null && !cancelAsFailure) {
            invokeFailure(-1, "Canceled")
            return
        }

        onCancelBlock?.invoke(this)
        if (cancelAsFailure) {
            invokeFailure(-1, "Canceled")
        }
    }

    private fun dispatchComplete() {
        if (completed) return
        completed = true
        onCompleteBlock?.invoke()
    }

    // ------------------------------------------------------------ 队列

    private fun enqueue(block: () -> Unit) {
        val shouldDrain = synchronized(lock) {
            if (eventCount >= MAX_EVENTS) {
                if (!overflowReported) {
                    overflowReported = true
                    warn("回调事件超过 $MAX_EVENTS 条，后续事件已丢弃（疑似 onSuccess ↔ onFailure 死循环）")
                }
                false
            } else {
                eventCount++
                queue.addLast(block)
                if (draining) {
                    false
                } else {
                    draining = true
                    true
                }
            }
        }
        if (shouldDrain) {
            dispatchDrain()
        }
    }

    private fun dispatchDrain() {
        val executor = callbackExecutor
        if (executor == null) {
            drain()
            return
        }
        try {
            executor.execute { drain() }
        } catch (t: Throwable) {
            // 回调线程池已关闭时降级到当前线程，避免事件丢失。
            drain()
        }
    }

    private fun drain() {
        while (true) {
            val block = synchronized(lock) {
                if (queue.isEmpty()) {
                    draining = false
                    null
                } else {
                    queue.removeFirst()
                }
            } ?: return

            try {
                block()
            } catch (t: Throwable) {
                warn("回调抛异常（已隔离）：${t::class.java.simpleName}: ${t.message}")
            }
        }
    }

    private fun warn(message: String) {
        try {
            LogSinks.default.log(LogCat.LogLevel.WARN, TAG, message)
        } catch (t: Throwable) {
            // ignore
        }
    }

    companion object {
        /** 单请求最多派发的事件数，防止回调互相触发形成死循环。 */
        const val MAX_EVENTS = 64

        private const val TAG = "HttpUtils-Callback"
    }
}
