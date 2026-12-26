package cn.panda.utils.library.BluetoothUtils.callback

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 一次性结果等待器：供 SendTicket / BtTransfer / request 复用。
 *
 * 只接受第一个结果，后续迟到事件全部忽略；超时返回 [BtError.Timeout]。
 */
class BtResultWaiter<T> {

    private val latch = CountDownLatch(1)

    @Volatile
    private var settled: BtResult<T>? = null

    val isCompleted: Boolean get() = settled != null

    fun complete(result: BtResult<T>) {
        synchronized(this) {
            if (settled != null) return
            settled = result
            latch.countDown()
        }
    }

    /** [timeoutMs] <= 0 表示无限等待；线程中断时恢复中断标记并返回 [BtError.Canceled]。 */
    @JvmOverloads
    fun awaitResult(timeoutMs: Long = 0L): BtResult<T> {
        val done = try {
            if (timeoutMs <= 0L) {
                latch.await()
                true
            } else {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            val canceled = BtError.Canceled(message = "Result wait interrupted: ${e.message}")
            complete(BtResult.failure(canceled))
            return settled!!
        }
        if (!done) {
            val timeout = BtError.Timeout(
                message = "Result wait timed out after ${timeoutMs}ms",
                elapsedMs = timeoutMs
            )
            complete(BtResult.failure(timeout, timeoutMs))
        }
        return settled!!
    }
}
