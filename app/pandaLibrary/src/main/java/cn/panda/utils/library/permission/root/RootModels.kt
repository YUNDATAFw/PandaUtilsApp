package cn.panda.utils.library.permission.root

enum class RootCheckStatus {
    AVAILABLE,
    UNAVAILABLE,
    ERROR
}

data class RootCheckResult(
    val status: RootCheckStatus,
    val suPath: String?,
    val checkedPaths: List<String>,
    val message: String
) {
    val isAvailable: Boolean get() = status == RootCheckStatus.AVAILABLE
}

enum class RootGrantStatus {
    GRANTED,
    DENIED,
    UNAVAILABLE,
    TIMEOUT,
    ERROR
}

data class RootGrantResult(
    val status: RootGrantStatus,
    val message: String,
    val output: String,
    val exitCode: Int?,
    val elapsedMs: Long
) {
    val isGranted: Boolean get() = status == RootGrantStatus.GRANTED
}

/** 单次 `su -c id` 执行结果；仅用于 Root 授权检测，不提供通用 Root Shell。 */
data class RootCommandOutput(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
    val error: String? = null
)

/** Root 授权执行器抽象，便于单元测试注入假执行器。 */
fun interface RootGrantRunner {
    fun runSuId(timeoutMs: Long): RootCommandOutput
}
