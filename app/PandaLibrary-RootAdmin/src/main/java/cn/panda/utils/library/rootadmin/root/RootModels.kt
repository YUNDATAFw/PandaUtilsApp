package cn.panda.utils.library.rootadmin.root

/** 单次 Root 命令执行结果。 */
data class RootCommandResult(
    val command: String,
    val exitCode: Int = -1,
    val stdout: String = "",
    val stderr: String = "",
    val timedOut: Boolean = false,
    val error: String? = null,
    val durationMs: Long = 0L
) {
    /** 正常启动、未超时、无传输错误且退出码为 0。 */
    val isSuccess: Boolean
        get() = error == null && !timedOut && exitCode == 0

    /** stdout + stderr 的去尾部空白输出，便于直接展示。 */
    val output: String
        get() = when {
            stdout.isEmpty() && stderr.isEmpty() -> ""
            stderr.isEmpty() -> stdout.trimEnd()
            stdout.isEmpty() -> stderr.trimEnd()
            else -> stdout.trimEnd() + "\n" + stderr.trimEnd()
        }

    val trimmedStdout: String get() = stdout.trim()
    val trimmedStderr: String get() = stderr.trim()

    /** 非成功结果时抛出 [RootCommandException]，便于可选中断的调用场景。 */
    fun requireSuccess(): RootCommandResult {
        if (!isSuccess) throw RootCommandException(this)
        return this
    }
}

class RootCommandException(val result: RootCommandResult) : RuntimeException(
    buildString {
        append("Root 命令执行失败")
        if (result.timedOut) append("（超时）")
        result.error?.takeIf { it.isNotBlank() }?.let { append("：").append(it) }
        if (result.exitCode != 0) append("（exit=").append(result.exitCode).append("）")
        result.stderr.takeIf { it.isNotBlank() }?.let { append("：").append(it.trim()) }
    }
)

/** Root Shell 配置。 */
data class RootShellOptions(
    /** 指定 su 路径；为 null 时自动在常见路径与 PATH 中查找，找不到则尝试 `su`。 */
    val suPath: String? = null,
    /** 默认超时时间（毫秒）。 */
    val defaultTimeoutMs: Long = 15_000L,
    /** 单条命令 stdout / stderr 各自允许的最大字符数。 */
    val maxOutputBytes: Int = 1024 * 1024,
    /** 是否拒绝在主线程执行命令。 */
    val rejectMainThread: Boolean = true
) {
    init {
        require(defaultTimeoutMs > 0L) { "defaultTimeoutMs 必须大于 0" }
        require(maxOutputBytes >= 256) { "maxOutputBytes 不能小于 256" }
    }
}

/** Root 命令执行器抽象，便于注入假执行器进行单元测试。 */
fun interface RootCommandExecutor {
    fun execute(command: String, timeoutMs: Long): RootCommandResult
}

enum class RootAvailability {
    AVAILABLE,
    UNAVAILABLE,
    ERROR
}

enum class RootManagerType {
    MAGISK,
    KERNELSU,
    APATCH,
    SUPERSU,
    KINGROOT,
    OTHER,
    NONE
}

/** Root 可用性检测结果（不主动触发 su 授权弹窗）。 */
data class RootDetectionResult(
    val availability: RootAvailability,
    val suPath: String? = null,
    val manager: RootManagerType = RootManagerType.NONE,
    val managerPaths: List<String> = emptyList(),
    val checkedPaths: List<String> = emptyList(),
    val message: String
) {
    val isAvailable: Boolean get() = availability == RootAvailability.AVAILABLE
}

enum class RootGrantStatus {
    GRANTED,
    DENIED,
    UNAVAILABLE,
    TIMEOUT,
    ERROR
}

/** Root 授权请求结果。 */
data class RootGrantResult(
    val status: RootGrantStatus,
    val uid: Int? = null,
    val message: String,
    val output: String = "",
    val exitCode: Int? = null,
    val elapsedMs: Long = 0L,
    val commandResult: RootCommandResult? = null
) {
    val isGranted: Boolean get() = status == RootGrantStatus.GRANTED
}

/** 文件 stat 信息。 */
data class RootFileStat(
    val path: String,
    val size: Long,
    val mode: String,
    val uid: Int,
    val gid: Int,
    val type: String
) {
    val isDirectory: Boolean get() = type.contains("directory", ignoreCase = true)
    val isFile: Boolean get() = type.contains("regular", ignoreCase = true)
    val isSymlink: Boolean get() = type.contains("symbolic", ignoreCase = true)
}

/** Root 用户信息（`pm list users`）。 */
data class RootUserInfo(
    val id: Int,
    val name: String,
    val flags: Int,
    val raw: String
)

/** AppOps 模式（`cmd appops set` 参数）。 */
enum class RootAppOpMode(val cliValue: String) {
    ALLOW("allow"),
    IGNORE("ignore"),
    DENY("deny"),
    DEFAULT("default"),
    FOREGROUND("foreground")
}

/** `settings` 命名空间。 */
enum class SettingsScope(val cliValue: String) {
    SYSTEM("system"),
    SECURE("secure"),
    GLOBAL("global")
}

/** Root 重启模式。 */
enum class RootRebootMode(val cliArgument: String?) {
    NORMAL(null),
    RECOVERY("recovery"),
    BOOTLOADER("bootloader"),
    FASTBOOT("fastboot"),
    EDL("edl")
}

enum class SelinuxMode {
    ENFORCING,
    PERMISSIVE,
    DISABLED
}

/** 进程信息。 */
data class RootProcessInfo(
    val pid: Int,
    val ppid: Int,
    val user: String,
    val name: String
)
