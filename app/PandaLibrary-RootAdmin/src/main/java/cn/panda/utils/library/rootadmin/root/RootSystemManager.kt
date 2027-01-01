package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.RootParsers
import cn.panda.utils.library.rootadmin.root.internal.ShellQuote
import cn.panda.utils.library.rootadmin.root.internal.Validators
import cn.panda.utils.library.rootadmin.root.internal.runValidated
import cn.panda.utils.library.rootadmin.root.internal.toFailure

/**
 * Root 系统管理：属性、Settings、重启/关机、SELinux、分区 remount。
 *
 * reboot / shutdown 会立即让设备重启或关机，调用前请由宿主 App 做二次确认。
 */
@ExperimentalRootAdminApi
class RootSystemManager @JvmOverloads constructor(
    private val executor: RootCommandExecutor,
    private val files: RootFileManager = RootFileManager(executor),
    private val defaultTimeoutMs: Long = 15_000L
) {
    private fun q(value: String): String = ShellQuote.quote(value)

    private fun userFlag(userId: Int?): String {
        if (userId == null) return ""
        require(userId >= 0) { "userId 不能为负数：$userId" }
        return " --user $userId"
    }

    @JvmOverloads
    fun getProperty(key: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<String> = runValidated {
        val prop = Validators.requirePropKey(key)
        val result = executor.execute("getprop ${q(prop)}", timeoutMs)
        result.toFailure("读取系统属性")?.let { return@runValidated it }
        RootAdminResult.success(result.stdout.trim())
    }

    @JvmOverloads
    fun setProperty(
        key: String,
        value: String,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val prop = Validators.requirePropKey(key)
        require(!value.contains('\u0000')) { "属性值不能包含 NUL 字符" }
        val result = executor.execute("setprop ${q(prop)} ${q(value)}", timeoutMs)
        result.toFailure("设置系统属性")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    /**
     * 使用 Magisk `resetprop` 修改或删除属性（value 为 null 时删除）。
     * 非 Magisk 环境可能不存在 resetprop，此时返回 COMMAND_FAILED。
     */
    @JvmOverloads
    fun resetProperty(
        key: String,
        value: String? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val prop = Validators.requirePropKey(key)
        value?.let { require(!it.contains('\u0000')) { "属性值不能包含 NUL 字符" } }
        val command = if (value == null) {
            "resetprop --delete ${q(prop)}"
        } else {
            "resetprop ${q(prop)} ${q(value)}"
        }
        val result = executor.execute(command, timeoutMs)
        val failure = result.toFailure("重置系统属性")
        if (failure != null) {
            val detail = listOfNotNull(failure.detail, result.stderr.trim().takeIf { it.isNotEmpty() })
                .distinct()
                .joinToString("\n")
            val hint = if (failure.code == RootAdminErrorCode.COMMAND_FAILED &&
                (result.exitCode == 127 || detail.contains("resetprop", ignoreCase = true))
            ) {
                "${failure.message}（resetprop 通常仅 Magisk 环境提供）"
            } else {
                failure.message
            }
            return@runValidated RootAdminResult.failure(failure.code, hint, detail.takeIf { it.isNotEmpty() })
        }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun getSetting(
        scope: SettingsScope,
        name: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        val setting = Validators.requireSettingName(name)
        val command = "settings${userFlag(userId)} get ${scope.cliValue} ${q(setting)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("读取系统设置")?.let { return@runValidated it }
        RootAdminResult.success(RootParsers.parseSettingsValue(result.stdout))
    }

    @JvmOverloads
    fun putSetting(
        scope: SettingsScope,
        name: String,
        value: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val setting = Validators.requireSettingName(name)
        require(!value.contains('\u0000')) { "设置值不能包含 NUL 字符" }
        val command = "settings${userFlag(userId)} put ${scope.cliValue} ${q(setting)} ${q(value)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("写入系统设置")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun deleteSetting(
        scope: SettingsScope,
        name: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val setting = Validators.requireSettingName(name)
        val command = "settings${userFlag(userId)} delete ${scope.cliValue} ${q(setting)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("删除系统设置")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    /**
     * 立即重启设备。命令会放到后台子进程执行并立即返回成功，
     * 随后设备重启将导致 Root Shell 断开，这是预期行为。
     */
    @JvmOverloads
    fun reboot(mode: RootRebootMode = RootRebootMode.NORMAL): RootAdminResult<Unit> = runValidated {
        val arg = mode.cliArgument?.let { " $it" } ?: ""
        val command = "(reboot$arg) >/dev/null 2>&1 &"
        val result = executor.execute(command, defaultTimeoutMs)
        result.toFailure("重启设备")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    /** 立即关机（`svc power shutdown`）。调用前请由宿主 App 做二次确认。 */
    fun shutdown(): RootAdminResult<Unit> = runValidated {
        val result = executor.execute("(svc power shutdown) >/dev/null 2>&1 &", defaultTimeoutMs)
        result.toFailure("关机")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun getSelinuxMode(timeoutMs: Long = defaultTimeoutMs): RootAdminResult<SelinuxMode> = runValidated {
        val result = executor.execute("getenforce", timeoutMs)
        result.toFailure("读取 SELinux 状态")?.let { return@runValidated it }
        val mode = RootParsers.parseSelinux(result.stdout)
            ?: return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.PARSE_ERROR,
                "无法解析 SELinux 状态",
                result.output
            )
        RootAdminResult.success(mode)
    }

    @JvmOverloads
    fun setSelinuxMode(
        mode: SelinuxMode,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        if (mode == SelinuxMode.DISABLED) {
            return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "setenforce 不支持 Disabled 模式，仅支持 Enforcing / Permissive"
            )
        }
        val value = if (mode == SelinuxMode.ENFORCING) "1" else "0"
        val result = executor.execute("setenforce $value", timeoutMs)
        result.toFailure("设置 SELinux 模式")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    /**
     * 重新挂载指定分区为可读写（或只读）。
     * 该操作有较高系统风险，调用前请由宿主 App 做二次确认。
     */
    @JvmOverloads
    fun remount(
        mountPoint: String = "/system",
        readOnly: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        val point = Validators.requireAbsolutePath(mountPoint, allowRoot = true)
        val mode = if (readOnly) "ro" else "rw"
        val result = executor.execute("mount -o remount,$mode ${q(point)}", timeoutMs)
        result.toFailure("重新挂载分区")?.let { return@runValidated it }
        RootAdminResult.success(result.output)
    }

    @JvmOverloads
    fun remountSystem(
        readOnly: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = remount("/system", readOnly, timeoutMs)
}
