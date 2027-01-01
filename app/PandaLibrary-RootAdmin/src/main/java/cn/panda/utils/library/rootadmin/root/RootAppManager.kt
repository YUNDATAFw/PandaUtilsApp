package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.RootParsers
import cn.panda.utils.library.rootadmin.root.internal.ShellQuote
import cn.panda.utils.library.rootadmin.root.internal.Validators
import cn.panda.utils.library.rootadmin.root.internal.runValidated
import cn.panda.utils.library.rootadmin.root.internal.toFailure

/**
 * 以 root 身份管理应用：安装/卸载、冻结/解冻、强停、清数据、权限授予、AppOps、组件启停等。
 *
 * 所有方法只返回结果，不做二次确认；卸载系统应用、清数据等高风险操作由宿主 App 自行确认。
 */
@ExperimentalRootAdminApi
class RootAppManager @JvmOverloads constructor(
    private val executor: RootCommandExecutor,
    private val defaultTimeoutMs: Long = 15_000L
) {
    private fun q(value: String): String = ShellQuote.quote(value)

    private fun userFlag(userId: Int?): String {
        if (userId == null) return ""
        require(userId >= 0) { "userId 不能为负数：$userId" }
        return " --user $userId"
    }

    private fun successFailure(
        result: RootCommandResult,
        action: String,
        requireSuccessWord: Boolean = false
    ): RootAdminResult<String> {
        result.toFailure(action)?.let { return it }
        val combined = listOf(result.stdout.trim(), result.stderr.trim())
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (requireSuccessWord) {
            if (combined.contains("Failure", ignoreCase = true) || !combined.contains("Success", ignoreCase = true)) {
                return RootAdminResult.failure(
                    RootAdminErrorCode.COMMAND_FAILED,
                    "$action 失败",
                    combined.takeIf { it.isNotEmpty() }
                )
            }
        }
        return RootAdminResult.success(combined)
    }

    @JvmOverloads
    fun installApk(
        apkPath: String,
        reinstall: Boolean = true,
        grantPermissions: Boolean = false,
        downgrade: Boolean = false,
        timeoutMs: Long = 60_000L
    ): RootAdminResult<String> = runValidated {
        val path = Validators.requireAbsolutePath(apkPath, allowRoot = false)
        val command = buildString {
            append("pm install")
            if (reinstall) append(" -r")
            if (grantPermissions) append(" -g")
            if (downgrade) append(" -d")
            append(' ').append(q(path))
        }
        successFailure(executor.execute(command, timeoutMs), "安装 APK", requireSuccessWord = true)
    }

    @JvmOverloads
    fun uninstall(
        packageName: String,
        keepData: Boolean = false,
        userId: Int? = null,
        timeoutMs: Long = 60_000L
    ): RootAdminResult<String> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val command = buildString {
            append("pm uninstall")
            if (keepData) append(" -k")
            append(userFlag(userId))
            append(' ').append(q(pkg))
        }
        successFailure(executor.execute(command, timeoutMs), "卸载应用", requireSuccessWord = true)
    }

    @JvmOverloads
    fun setEnabled(
        packageName: String,
        enabled: Boolean,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val base = if (enabled) "pm enable" else "pm disable-user"
        val command = "$base${userFlag(userId)} ${q(pkg)}"
        successFailure(executor.execute(command, timeoutMs), if (enabled) "启用应用" else "停用应用")
    }

    @JvmOverloads
    fun forceStop(
        packageName: String,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val result = executor.execute("am force-stop ${q(pkg)}", timeoutMs)
        result.toFailure("强制停止应用")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun clearData(
        packageName: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val command = "pm clear${userFlag(userId)} ${q(pkg)}"
        successFailure(executor.execute(command, timeoutMs), "清除应用数据", requireSuccessWord = true)
    }

    @JvmOverloads
    fun grantPermission(
        packageName: String,
        permission: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val perm = Validators.requirePermission(permission)
        val command = "pm grant${userFlag(userId)} ${q(pkg)} ${q(perm)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("授予权限")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun revokePermission(
        packageName: String,
        permission: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val perm = Validators.requirePermission(permission)
        val command = "pm revoke${userFlag(userId)} ${q(pkg)} ${q(perm)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("撤销权限")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun getAppOp(
        packageName: String,
        op: String,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val opName = Validators.requireAppOp(op)
        val command = "cmd appops get${userFlag(userId)} ${q(pkg)} ${q(opName)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("查询 AppOps")?.let { return@runValidated it }
        val mode = RootParsers.parseAppOpMode(result.stdout)
            ?: return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.NOT_FOUND,
                "未找到 AppOps 模式：$opName",
                result.output
            )
        RootAdminResult.success(mode)
    }

    @JvmOverloads
    fun setAppOp(
        packageName: String,
        op: String,
        mode: RootAppOpMode,
        userId: Int? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val opName = Validators.requireAppOp(op)
        val command = "cmd appops set${userFlag(userId)} ${q(pkg)} ${q(opName)} ${mode.cliValue}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("设置 AppOps")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun getPackagePath(
        packageName: String,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val result = executor.execute("pm path ${q(pkg)}", timeoutMs)
        result.toFailure("查询 APK 路径")?.let { return@runValidated it }
        val path = RootParsers.parsePmPath(result.stdout)
            ?: return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.NOT_FOUND,
                "未找到应用或无法解析 APK 路径：$pkg",
                result.output
            )
        RootAdminResult.success(path)
    }

    @JvmOverloads
    fun isInstalled(
        packageName: String,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Boolean> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val result = executor.execute("pm path ${q(pkg)}", timeoutMs)
        result.toFailure("查询应用是否安装")?.let { return@runValidated it }
        RootAdminResult.success(RootParsers.parsePmPath(result.stdout) != null)
    }

    @JvmOverloads
    fun listPackages(
        onlySystem: Boolean = false,
        onlyThirdParty: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<List<String>> = runValidated {
        require(!(onlySystem && onlyThirdParty)) { "onlySystem 与 onlyThirdParty 不能同时为 true" }
        val flag = when {
            onlySystem -> " -s"
            onlyThirdParty -> " -3"
            else -> ""
        }
        val result = executor.execute("pm list packages$flag", timeoutMs)
        result.toFailure("列出应用包")?.let { return@runValidated it }
        RootAdminResult.success(RootParsers.parsePackageList(result.stdout))
    }

    @JvmOverloads
    fun listUsers(timeoutMs: Long = defaultTimeoutMs): RootAdminResult<List<RootUserInfo>> = runValidated {
        val result = executor.execute("pm list users", timeoutMs)
        result.toFailure("列出系统用户")?.let { return@runValidated it }
        val users = RootParsers.parseUsers(result.stdout)
        if (users.isEmpty() && result.stdout.isNotBlank()) {
            return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.PARSE_ERROR,
                "无法解析用户列表",
                result.output
            )
        }
        RootAdminResult.success(users)
    }

    @JvmOverloads
    fun setComponentEnabled(
        packageName: String,
        componentClass: String,
        enabled: Boolean,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val cls = Validators.requireComponentClass(componentClass)
        val component = "$pkg/$cls"
        val verb = if (enabled) "enable" else "disable"
        val result = executor.execute("pm $verb ${q(component)}", timeoutMs)
        result.toFailure(if (enabled) "启用组件" else "停用组件")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }
}
