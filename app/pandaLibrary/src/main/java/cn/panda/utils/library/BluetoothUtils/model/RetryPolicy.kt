package cn.panda.utils.library.BluetoothUtils.model

import kotlin.math.min
import kotlin.random.Random

/** 连接/写操作退避重试策略。 */
data class RetryPolicy @JvmOverloads constructor(
    val maxRetries: Int = 2,
    val initialBackoffMs: Long = 500L,
    val maxBackoffMs: Long = 8_000L,
    val jitter: Boolean = true,
    val retryOn: (BtError) -> Boolean = { error ->
        error.recoverable && when (error) {
            is BtError.PermissionDenied,
            is BtError.BluetoothDisabled,
            is BtError.Unsupported,
            is BtError.Canceled,
            is BtError.Closed,
            is BtError.Protocol,
            is BtError.InvalidState,
            is BtError.AuthFailed -> false
            else -> true
        }
    }
) {
    /** 第 [attempt] 次失败（从 1 开始）后的退避毫秒数。 */
    fun backoffMs(attempt: Int): Long {
        val exponent = (attempt - 1).coerceIn(0, 10)
        val base = min(maxBackoffMs, initialBackoffMs shl exponent)
        if (!jitter || base <= 0L) return base
        return min(maxBackoffMs, (base * (0.75 + Random.nextDouble() * 0.5)).toLong())
    }

    fun shouldRetry(error: BtError, attemptsUsed: Int): Boolean =
        attemptsUsed < maxRetries && retryOn(error)
}
