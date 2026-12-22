package cn.panda.utils.library.BluetoothUtils.payload

import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** 文件传输完成后的结构化结果。 */
data class BtFileInfo(
    val name: String,
    val size: Long,
    val sha256: String,
    val path: String? = null
)

/** 接收方对传入文件的落盘决策：返回目标文件，返回 null 表示拒绝接收。 */
fun interface BtIncomingFileHandler {
    fun accept(info: BtTransferInfo): File?
}

/** 传入文件元数据（SHA-256 在最终块到达前未知，首块仅提供名称与大小）。 */
data class BtTransferInfo(
    val transferId: Int,
    val name: String,
    val size: Long,
    val from: String?
)

/**
 * 单次文件传输句柄（窗口=1，ACK 驱动）。
 *
 * 对齐 [cn.panda.utils.library.HttpUtils.response.ProgressListener] 的进度语义；
 * `awaitResult()` 只产生一次终态，取消后清理临时文件。
 */
class BtTransfer internal constructor(
    val transferId: Int,
    private val waiter: BtResultWaiter<BtFileInfo>,
    private val cancelAction: () -> Unit
) {
    private val canceled = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)

    val isCanceled: Boolean get() = canceled.get()
    val isCompleted: Boolean get() = finished.get()

    fun awaitResult(timeoutMs: Long = 120_000): BtResult<BtFileInfo> =
        waiter.awaitResult(timeoutMs)

    fun cancel() {
        if (!canceled.compareAndSet(false, true)) return
        cancelAction()
        waiter.complete(BtResult.canceled())
    }

    internal fun completeSuccess(info: BtFileInfo) {
        if (finished.compareAndSet(false, true)) waiter.complete(BtResult.success(info))
    }

    internal fun completeFailure(error: BtError) {
        if (finished.compareAndSet(false, true)) waiter.complete(BtResult.failure(error))
    }
}
