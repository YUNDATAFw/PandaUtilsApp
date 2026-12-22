package cn.panda.utils.library.BluetoothUtils.model

/**
 * 蓝牙操作结果快照（对齐 HttpResponse 的不可变风格）。
 *
 * 预期错误统一以 [failure] / [canceled] 表达，调用方无需捕获异常。
 */
class BtResult<out T> private constructor(
    val isSuccess: Boolean,
    val isCanceled: Boolean,
    val data: T?,
    val error: BtError?,
    val elapsedMs: Long
) {
    val isFailure: Boolean get() = !isSuccess && !isCanceled

    /** 成功时为 0；失败时取 [BtError.code]。 */
    val code: Int get() = error?.code ?: BtError.Code.SUCCESS

    val message: String get() = error?.message ?: "OK"

    /** 需要以异常形式向上抛时使用。 */
    @Suppress("UNCHECKED_CAST")
    fun getOrThrow(): T {
        if (isSuccess) return data as T
        throw error ?: BtError.Canceled()
    }

    override fun toString(): String = when {
        isSuccess -> "BtResult(success, elapsedMs=$elapsedMs)"
        isCanceled -> "BtResult(canceled, elapsedMs=$elapsedMs)"
        else -> "BtResult(failure, $error, elapsedMs=$elapsedMs)"
    }

    companion object {
        @JvmStatic
        fun <T> success(data: T, elapsedMs: Long = 0L): BtResult<T> =
            BtResult(true, false, data, null, elapsedMs)

        @JvmStatic
        fun <T> failure(error: BtError, elapsedMs: Long = 0L): BtResult<T> =
            BtResult(false, false, null, error, elapsedMs)

        @JvmStatic
        fun <T> canceled(elapsedMs: Long = 0L): BtResult<T> =
            BtResult(false, true, null, BtError.Canceled(), elapsedMs)
    }
}
