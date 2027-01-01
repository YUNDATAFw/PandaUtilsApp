package cn.panda.utils.library.rootadmin.core

/** RootAdmin 模块统一错误码。 */
enum class RootAdminErrorCode {
    /** 参数为空、格式非法或取值越界。 */
    INVALID_ARGUMENT,

    /** 不允许在主线程执行（Root 命令、系统查询或同步安装）。 */
    MAIN_THREAD,

    /** 未发现可用的 su 可执行文件。 */
    ROOT_UNAVAILABLE,

    /** su 存在但未授予当前应用 Root 权限。 */
    ROOT_DENIED,

    /** 命令或授权请求超时。 */
    TIMEOUT,

    /** 命令正常启动但退出码非 0，或业务执行失败。 */
    COMMAND_FAILED,

    /** 本地文件 / IO 错误。 */
    IO_ERROR,

    /** 命令输出无法解析为目标结构。 */
    PARSE_ERROR,

    /** 目标不存在（包、属性、设置项、进程等）。 */
    NOT_FOUND,

    /** 输出或负载超过限制。 */
    PAYLOAD_TOO_LARGE,

    /** 宿主 App 缺少所需权限 / 组件。 */
    PERMISSION_DENIED,

    /** 当前 Android 版本或设备不支持该能力。 */
    NOT_SUPPORTED,

    /** 需要设备管理员处于激活状态。 */
    NOT_DEVICE_ADMIN,

    /** 需要 Device Owner 或 Profile Owner 身份。 */
    NOT_DEVICE_OWNER,

    /** 其他未归类异常。 */
    ERROR
}

/**
 * Root / 设备管理模块统一返回类型：成功携带结果，失败携带结构化错误。
 *
 * 公共 API 不向调用方抛出异常；所有可预期失败都转换为 [Failure]。
 */
sealed class RootAdminResult<out T> {
    abstract val isSuccess: Boolean

    data class Success<T>(val value: T) : RootAdminResult<T>() {
        override val isSuccess: Boolean get() = true
    }

    data class Failure(
        val code: RootAdminErrorCode,
        val message: String,
        val detail: String? = null
    ) : RootAdminResult<Nothing>() {
        override val isSuccess: Boolean get() = false
    }

    fun getOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): Failure? = this as? Failure

    fun getOrThrow(): T = when (this) {
        is Success -> value
        is Failure -> throw IllegalStateException(
            buildString {
                append('[').append(code.name).append("] ").append(message)
                if (!detail.isNullOrBlank()) append("：").append(detail)
            }
        )
    }

    companion object {
        @JvmStatic
        fun <T> success(value: T): RootAdminResult<T> = Success(value)

        @JvmStatic
        fun failure(
            code: RootAdminErrorCode,
            message: String,
            detail: String? = null
        ): RootAdminResult<Nothing> = Failure(code, message, detail)
    }
}
