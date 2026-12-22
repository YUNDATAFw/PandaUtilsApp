package cn.panda.utils.library.BluetoothUtils.callback

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.LinkState

/** 链路级回调；方法均提供空实现，按需覆写。 */
interface BtCallback {

    fun onStateChanged(state: LinkState) {}

    fun onMessage(msg: BtMessage) {}

    fun onError(error: BtError) {}

    fun onCanceled() {}

    companion object {
        /** Java 友好工厂。 */
        @JvmStatic
        @JvmOverloads
        fun create(
            onStateChanged: (LinkState) -> Unit = {},
            onMessage: (BtMessage) -> Unit = {},
            onError: (BtError) -> Unit = {},
            onCanceled: () -> Unit = {}
        ): BtCallback = object : BtCallback {
            override fun onStateChanged(state: LinkState) = onStateChanged(state)
            override fun onMessage(msg: BtMessage) = onMessage(msg)
            override fun onError(error: BtError) = onError(error)
            override fun onCanceled() = onCanceled()
        }
    }
}
