package cn.panda.utils.library.BluetoothUtils.callback

import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import java.util.ArrayDeque
import java.util.concurrent.Executor

/**
 * 单条链路/请求的回调事件队列，语义对齐 HttpUtils 的 [CallbackEngine]：
 *
 * 1. **串行**：同一引擎的回调按入队顺序执行；
 * 2. **非递归**：回调里再触发的事件只入队，由外层 drain 继续消费，不会栈溢出；
 * 3. **一次终态**：失败或取消只会触发一次终态，之后的成功/消息/状态事件全部丢弃；
 * 4. **异常隔离**：用户回调抛异常只记日志，不会二次触发 onError；
 * 5. **防死循环**：单引擎事件总数超过 [MAX_EVENTS] 后拒绝后续事件并告警。
 */
class BtCallbackEngine @JvmOverloads constructor(
    private val onStartBlock: (() -> Unit)? = null,
    private val onStateBlock: ((LinkState) -> Unit)? = null,
    private val onMessageBlock: ((BtMessage) -> Unit)? = null,
    private val onFailureBlock: ((BtError) -> Unit)? = null,
    private val onCancelBlock: ((BtContext) -> Unit)? = null,
    private val onCompleteBlock: (() -> Unit)? = null,
    private val legacyCallback: BtCallback? = null,
    private val cancelAsFailure: Boolean = false,
    private val callbackExecutor: Executor? = null
) : BtContext {

    private val lock = Any()
    private val queue = ArrayDeque<() -> Unit>()

    private var draining = false
    private var eventCount = 0
    private var overflowReported = false

    @Volatile
    private var completed = false

    @Volatile
    private var terminated = false

    @Volatile
    private var cancelEventEmitted = false

    @Volatile
    private var canceled = false

    /** cancel() 时用于真正打断底层操作的钩子。 */
    @Volatile
    var cancelHook: (() -> Unit)? = null

    override val isCanceled: Boolean get() = canceled

    fun markCanceled() {
        canceled = true
    }

    // ------------------------------------------------------------ 事件入口

    fun start() = enqueue { onStartBlock?.invoke() }

    fun stateChanged(state: LinkState) = enqueue { dispatchState(state) }

    override fun message(msg: BtMessage) = enqueue { dispatchMessage(msg) }

    override fun failure(error: BtError) = enqueue { dispatchFailure(error) }

    override fun complete() = enqueue { dispatchComplete() }

    override fun cancel() {
        markCanceled()
        cancelHook?.invoke()
        emitCanceled()
    }

    /** 底层已取消时由执行器调用。 */
    fun emitCanceled() = enqueue { dispatchCanceled() }

    // ------------------------------------------------------------ 分发

    private fun dispatchState(state: LinkState) {
        if (completed) return
        val terminalState = state is LinkState.Failed || state is LinkState.Closed
        if (!terminalState && (terminated || cancelEventEmitted)) return
        onStateBlock?.invoke(state)
        legacyCallback?.onStateChanged(state)
    }

    private fun dispatchMessage(msg: BtMessage) {
        if (completed || terminated || cancelEventEmitted) {
            BtLog.warn("链路已终止或取消，丢弃迟到消息(msgId=${msg.msgId})")
            return
        }
        onMessageBlock?.invoke(msg)
        legacyCallback?.onMessage(msg)
    }

    private fun dispatchFailure(error: BtError) {
        if (completed || terminated) {
            BtLog.warn("链路已有终态，丢弃重复失败: $error")
            return
        }
        terminated = true
        onFailureBlock?.invoke(error)
        legacyCallback?.onError(error)
    }

    private fun dispatchCanceled() {
        if (completed || terminated || cancelEventEmitted) return
        cancelEventEmitted = true

        // 未设置 onCancel 且未开启 cancelAsFailure 时，兼容旧行为走 onError(Canceled)。
        if (onCancelBlock == null && !cancelAsFailure) {
            dispatchFailure(BtError.Canceled())
            return
        }

        onCancelBlock?.invoke(this)
        legacyCallback?.onCanceled()
        if (cancelAsFailure) {
            dispatchFailure(BtError.Canceled())
        } else {
            terminated = true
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
                    BtLog.warn("回调事件超过 $MAX_EVENTS 条，后续事件已丢弃（疑似回调死循环）")
                }
                false
            } else {
                eventCount++
                queue.addLast(block)
                if (draining) false else {
                    draining = true
                    true
                }
            }
        }
        if (shouldDrain) dispatchDrain()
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
            // 回调执行器已关闭时降级到当前线程，避免事件丢失。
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
                BtLog.warn("回调抛异常（已隔离）", t)
            }
        }
    }

    companion object {
        /** 单引擎最多派发的事件数，防止回调互相触发形成死循环。 */
        const val MAX_EVENTS = 64

        /** Java 友好工厂。 */
        @JvmStatic
        @JvmOverloads
        fun create(
            callback: BtCallback? = null,
            cancelAsFailure: Boolean = false,
            callbackExecutor: Executor? = null
        ): BtCallbackEngine = BtCallbackEngine(
            legacyCallback = callback,
            cancelAsFailure = cancelAsFailure,
            callbackExecutor = callbackExecutor
        )
    }
}
