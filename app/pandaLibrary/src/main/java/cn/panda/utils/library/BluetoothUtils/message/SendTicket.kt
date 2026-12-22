package cn.panda.utils.library.BluetoothUtils.message

import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult

/** 一次发送的凭据：可取消、可异步等待 ACK 结果。 */
class SendTicket(val msgId: Int) {

    private val waiter = BtResultWaiter<BtMessage>()

    @Volatile
    var cancelHook: (() -> Unit)? = null

    @Volatile
    var isCanceled: Boolean = false
        private set

    val isCompleted: Boolean get() = waiter.isCompleted

    fun cancel() {
        if (isCanceled || isCompleted) return
        isCanceled = true
        cancelHook?.invoke()
        waiter.complete(BtResult.canceled())
    }

    fun completeSuccess(msg: BtMessage) {
        if (isCanceled) return
        waiter.complete(BtResult.success(msg))
    }

    fun completeFailure(error: BtError) {
        if (isCanceled) return
        waiter.complete(BtResult.failure(error))
    }

    fun completeCanceled() {
        isCanceled = true
        waiter.complete(BtResult.canceled())
    }

    /** [timeoutMs] <= 0 表示无限等待。 */
    @JvmOverloads
    fun awaitResult(timeoutMs: Long = 0L): BtResult<BtMessage> = waiter.awaitResult(timeoutMs)
}
