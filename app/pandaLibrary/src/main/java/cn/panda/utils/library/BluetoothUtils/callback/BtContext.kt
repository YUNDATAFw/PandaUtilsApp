package cn.panda.utils.library.BluetoothUtils.callback

import cn.panda.utils.library.BluetoothUtils.model.BtError

/**
 * 蓝牙回调上下文，语义对齐 HttpUtils 的 [CallbackContext]（J3：不使用默认参数）。
 *
 * 在回调内通过上下文派发的新事件只会入队，不会递归执行。
 */
interface BtContext {
    val isCanceled: Boolean

    fun message(msg: BtMessage)
    fun failure(error: BtError)
    fun complete()
    fun cancel()
}
