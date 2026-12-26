package cn.panda.utils.library.BluetoothUtils.transport

import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 单条 GATT 连接的唯一 FIFO 操作队列。
 *
 * Android BLE 同一连接同时只允许一个未完成操作（Discover / MTU / CCCD / Write），
 * 因此所有操作必须经本队列串行执行：
 *
 * 1. **严格 FIFO**：前一个操作回调或超时后才出队下一个；
 * 2. **支持异步 GATT 回调**：执行块返回后操作保持 active，直到 Nordic 回调调用
 *    complete/fail 或每 op 超时任务将其结算，不会因「未同步完成」误判为失败；
 * 3. **每 op 超时**：超时会让该 op 以 [BtError.Timeout] 终态，不阻塞队列；
 * 4. **迟到回调丢弃**：已超时/取消的 op 再调用 complete/fail 一律忽略；
 * 5. **异常兜底**：执行块抛异常自动以 [BtError.Io] 结束，队列不会卡死；
 * 6. **关闭即清空**：[close] 幂等，取消所有等待者。
 */
class GattQueue @JvmOverloads constructor(
    val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val maxPending: Int = 64,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    /** 队列中的单次 GATT 操作；执行块调用 [complete] / [fail] 结束它。 */
    class Operation internal constructor(
        val name: String,
        val stage: BtStage,
        val token: Long,
        val timeoutMs: Long
    ) {
        private val settled = AtomicBoolean(false)

        @Volatile
        internal var timeoutFuture: ScheduledFuture<*>? = null

        @Volatile
        internal var onSettle: ((BtResult<ByteArray>) -> Unit)? = null

        val isCompleted: Boolean get() = settled.get()

        fun complete(data: ByteArray = ByteArray(0)) = finish(BtResult.success(data))

        fun fail(error: BtError) = finish(BtResult.failure(error))

        internal fun finish(result: BtResult<ByteArray>) {
            if (!settled.compareAndSet(false, true)) return
            timeoutFuture?.cancel(false)
            onSettle?.invoke(result)
        }
    }

    private class Entry(
        val op: Operation,
        val execute: (Operation) -> Unit,
        val waiter: BtResultWaiter<ByteArray>
    )

    private val lock = Any()
    private val queue = ArrayDeque<Entry>()
    private val nextToken = AtomicLong(1L)

    @Volatile
    private var active: Entry? = null

    @Volatile
    private var executing = false

    @Volatile
    private var activeFinished = false

    private var draining = false
    private var closed = false
    private var scheduler: ScheduledExecutorService? = null

    val pendingCount: Int
        get() = synchronized(lock) {
            queue.size + if (active != null && !activeFinished) 1 else 0
        }

    val activeOperation: String? get() = active?.op?.name

    /** 提交一次 GATT 操作并阻塞等待其终态；[timeoutMs] <= 0 时使用 [defaultTimeoutMs]。 */
    @JvmOverloads
    fun submit(
        name: String,
        stage: BtStage = BtStage.SEND,
        timeoutMs: Long = 0L,
        execute: (Operation) -> Unit
    ): BtResult<ByteArray> {
        val effectiveTimeout = if (timeoutMs > 0L) timeoutMs else defaultTimeoutMs
        val waiter = BtResultWaiter<ByteArray>()
        val entry = synchronized(lock) {
            if (closed) return BtResult.failure(BtError.Closed())
            if (queue.size >= maxPending) {
                return BtResult.failure(BtError.InvalidState("GattQueue pending limit $maxPending reached"))
            }
            val op = Operation(name, stage, nextToken.getAndIncrement(), effectiveTimeout)
            val e = Entry(op, execute, waiter)
            op.onSettle = { result -> onOperationFinished(e, result) }
            queue.addLast(e)
            e
        }
        val shouldDrain = synchronized(lock) {
            if (draining) false else {
                draining = true
                true
            }
        }
        if (shouldDrain) drain()
        // 正常路径由 op 超时任务或 complete/fail 唤醒；额外余量仅作调度兜底。
        val result = waiter.awaitResult(effectiveTimeout + 10_000L)
        if (result.isFailure && result.error is BtError.Timeout && !entry.op.isCompleted) {
            entry.op.fail(result.error)
        }
        return result
    }

    fun cancelAll(error: BtError = BtError.Canceled(stage = BtStage.SEND)) {
        val pending = synchronized(lock) {
            val snapshot = ArrayList(queue.toList())
            queue.clear()
            snapshot
        }
        for (entry in pending) entry.op.fail(error)
        active?.op?.fail(error)
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }
        cancelAll(BtError.Closed())
        scheduler?.shutdownNow()
        scheduler = null
    }

    // ------------------------------------------------------------ 内部调度

    private fun drain() {
        while (true) {
            val next = synchronized(lock) {
                if (closed) {
                    draining = false
                    null
                } else if (active != null) {
                    // 仍有未结算的异步操作：保持 draining=true，归属交给该操作的结算回调。
                    null
                } else {
                    val e = queue.pollFirst()
                    if (e == null) {
                        draining = false
                        null
                    } else {
                        active = e
                        activeFinished = false
                        executing = true
                        e
                    }
                }
            } ?: return

            val op = next.op
            val startMs = clock()
            try {
                val scheduler = ensureScheduler()
                op.timeoutFuture = scheduler.schedule({
                    val elapsed = clock() - startMs
                    op.fail(
                        BtError.Timeout(
                            stage = op.stage,
                            message = "GATT operation ${op.name} timed out after ${op.timeoutMs}ms",
                            op = op.name,
                            elapsedMs = elapsed
                        )
                    )
                }, op.timeoutMs, TimeUnit.MILLISECONDS)
            } catch (t: Throwable) {
                op.fail(BtError.Io(op.stage, "Failed to schedule GATT timeout", t))
            }

            try {
                next.execute(op)
            } catch (t: Throwable) {
                op.fail(BtError.Io(op.stage, "GATT operation ${op.name} failed", t))
            } finally {
                val continueLoop = synchronized(lock) {
                    executing = false
                    if (active === next) {
                        if (activeFinished) {
                            // 同步完成或回调已在执行块返回前结算，释放队首并继续 drain。
                            active = null
                            true
                        } else {
                            // 异步操作尚未结算：保留 active 与 draining=true，
                            // 由 Nordic 回调或超时任务调用 onOperationFinished 继续 drain。
                            false
                        }
                    } else {
                        true
                    }
                }
                if (!continueLoop) return
            }
            // 循环继续取下一项，避免同步完成时递归入栈。
        }
    }

    private fun onOperationFinished(entry: Entry, result: BtResult<ByteArray>) {
        // 取消语义统一为 BtResult.canceled()，与 SendTicket / BtResultWaiter 保持一致。
        val normalized = if (result.error is BtError.Canceled) BtResult.canceled(result.elapsedMs) else result
        entry.waiter.complete(normalized)
        val shouldDrain = synchronized(lock) {
            if (active !== entry) false
            else {
                activeFinished = true
                if (executing) false else {
                    active = null
                    if (closed) {
                        draining = false
                        false
                    } else {
                        draining = true
                        true
                    }
                }
            }
        }
        if (shouldDrain) drain()
    }

    @Synchronized
    private fun ensureScheduler(): ScheduledExecutorService {
        if (closed) throw BtError.Closed()
        return scheduler ?: Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "bt-gatt-queue-timeout").apply { isDaemon = true }
        }.also { scheduler = it }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 3_000L
    }
}
