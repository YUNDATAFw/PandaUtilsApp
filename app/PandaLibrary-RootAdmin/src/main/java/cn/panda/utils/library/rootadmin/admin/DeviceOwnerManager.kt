package cn.panda.utils.library.rootadmin.admin

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.ThreadChecks
import cn.panda.utils.library.rootadmin.root.internal.Validators
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Device Owner / Profile Owner 专属能力封装。
 *
 * 需要宿主 App 已经是 Device Owner 或 Profile Owner（通常通过 `adb shell dpm set-device-owner` 或企业配置流程）。
 * 所有方法均先校验身份，再调用 DevicePolicyManager；失败不抛异常，统一返回 [RootAdminResult]。
 */
class DeviceOwnerManager(
    context: Context,
    private val admin: ComponentName
) {
    private val appContext: Context = context.applicationContext ?: context
    private val appPackageName: String = appContext.packageName
    private val dpm: DevicePolicyManager? =
        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    /** 原始 DevicePolicyManager，高级场景可直接使用。 */
    val service: DevicePolicyManager? get() = dpm

    val adminComponent: ComponentName get() = admin

    fun isDeviceOwner(): Boolean = try {
        dpm?.isDeviceOwnerApp(appPackageName) == true
    } catch (_: Throwable) {
        false
    }

    fun isProfileOwner(): Boolean = try {
        dpm?.isProfileOwnerApp(appPackageName) == true
    } catch (_: Throwable) {
        false
    }

    fun isDeviceOwnerOrProfileOwner(): Boolean = isDeviceOwner() || isProfileOwner()

    // ---------------------------------------------------------------------
    // 应用隐藏 / 卸载控制 / 权限策略
    // ---------------------------------------------------------------------

    fun setApplicationHidden(packageName: String, hidden: Boolean): RootAdminResult<Boolean> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        withOwner("隐藏/显示应用") { policy ->
            policy.setApplicationHidden(admin, pkg, hidden)
        }
    }

    fun isApplicationHidden(packageName: String): RootAdminResult<Boolean> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        withOwner("查询应用隐藏状态") { policy ->
            policy.isApplicationHidden(admin, pkg)
        }
    }

    fun setUninstallBlocked(packageName: String, blocked: Boolean): RootAdminResult<Unit> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        withOwner("设置禁止卸载") { policy ->
            policy.setUninstallBlocked(admin, pkg, blocked)
        }
    }

    fun isUninstallBlocked(packageName: String): RootAdminResult<Boolean> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        withOwner("查询禁止卸载状态") { policy ->
            policy.isUninstallBlocked(admin, pkg)
        }
    }

    fun setPermissionGrantState(
        packageName: String,
        permission: String,
        state: PermissionGrantState
    ): RootAdminResult<Boolean> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val perm = Validators.requirePermission(permission)
        withOwner("设置权限授予状态") { policy ->
            policy.setPermissionGrantState(admin, pkg, perm, state.dpmValue)
        }
    }

    fun getPermissionGrantState(
        packageName: String,
        permission: String
    ): RootAdminResult<PermissionGrantState> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val perm = Validators.requirePermission(permission)
        withOwner("查询权限授予状态") { policy ->
            val raw = policy.getPermissionGrantState(admin, pkg, perm)
            PermissionGrantState.fromDpmValue(raw)
                ?: throw IllegalStateException("未知权限授予状态：$raw")
        }
    }

    fun setPermissionPolicy(policy: PermissionPolicy): RootAdminResult<Unit> =
        withOwner("设置权限策略") { p ->
            p.setPermissionPolicy(admin, policy.dpmValue)
        }

    // ---------------------------------------------------------------------
    // 用户限制
    // ---------------------------------------------------------------------

    fun addUserRestriction(restriction: String): RootAdminResult<Unit> = runValidated {
        val value = requireRestriction(restriction)
        withOwner("添加用户限制") { policy ->
            policy.addUserRestriction(admin, value)
        }
    }

    fun clearUserRestriction(restriction: String): RootAdminResult<Unit> = runValidated {
        val value = requireRestriction(restriction)
        withOwner("清除用户限制") { policy ->
            policy.clearUserRestriction(admin, value)
        }
    }

    fun getUserRestrictions(): RootAdminResult<Map<String, Boolean>> = withOwner("查询用户限制") { policy ->
        val bundle: Bundle = policy.getUserRestrictions(admin)
        val result = LinkedHashMap<String, Boolean>()
        for (key in bundle.keySet()) {
            result[key] = bundle.getBoolean(key, false)
        }
        result
    }

    // ---------------------------------------------------------------------
    // LockTask
    // ---------------------------------------------------------------------

    fun setLockTaskPackages(packages: List<String>): RootAdminResult<Unit> = runValidated {
        val validated = packages.map { Validators.requirePackageName(it) }
        withOwner("设置 LockTask 白名单") { policy ->
            policy.setLockTaskPackages(admin, validated.toTypedArray())
        }
    }

    fun setLockTaskFeatures(features: Int): RootAdminResult<Unit> {
        if (Build.VERSION.SDK_INT < 28) {
            return RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "setLockTaskFeatures 需要 Android 9（API 28）及以上"
            )
        }
        return withOwner("设置 LockTask 特性") { policy ->
            policy.setLockTaskFeatures(admin, features)
        }
    }

    fun isLockTaskPermitted(packageName: String): RootAdminResult<Boolean> = runValidated {
        val pkg = Validators.requirePackageName(packageName)
        val policy = dpm ?: return@runValidated RootAdminResult.failure(
            RootAdminErrorCode.NOT_SUPPORTED,
            "设备不支持 DevicePolicyManager"
        )
        try {
            RootAdminResult.success(policy.isLockTaskPermitted(pkg))
        } catch (e: SecurityException) {
            securityFailure("查询 LockTask 白名单", e)
        } catch (t: Throwable) {
            RootAdminResult.failure(
                RootAdminErrorCode.ERROR,
                "查询 LockTask 白名单失败：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    // ---------------------------------------------------------------------
    // 组织标识 / 锁屏与状态栏控制 / 时间设置
    // ---------------------------------------------------------------------

    fun setOrganizationName(name: String): RootAdminResult<Unit> = runValidated {
        require(name.isNotBlank()) { "组织名称不能为空" }
        require(!name.contains('\u0000')) { "组织名称不能包含 NUL 字符" }
        withOwner("设置组织名称") { policy ->
            policy.setOrganizationName(admin, name)
        }
    }

    fun setScreenCaptureDisabled(disabled: Boolean): RootAdminResult<Unit> =
        withOwner("设置禁止截屏") { policy ->
            policy.setScreenCaptureDisabled(admin, disabled)
        }

    fun setStatusBarDisabled(disabled: Boolean): RootAdminResult<Boolean> =
        withOwner("设置禁用状态栏") { policy ->
            policy.setStatusBarDisabled(admin, disabled)
        }

    fun setKeyguardDisabled(disabled: Boolean): RootAdminResult<Boolean> =
        withOwner("设置禁用锁屏") { policy ->
            policy.setKeyguardDisabled(admin, disabled)
        }

    @Suppress("DEPRECATION")
    fun setAutoTimeRequired(required: Boolean): RootAdminResult<Unit> =
        withOwner("设置自动时间要求") { policy ->
            policy.setAutoTimeRequired(admin, required)
        }

    fun setAutoTimeEnabled(enabled: Boolean): RootAdminResult<Unit> {
        if (Build.VERSION.SDK_INT < 30) {
            return RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "setAutoTimeEnabled 需要 Android 11（API 30）及以上"
            )
        }
        return withOwner("设置自动时间开关") { policy ->
            policy.setAutoTimeEnabled(admin, enabled)
        }
    }

    fun setAutoTimeZoneEnabled(enabled: Boolean): RootAdminResult<Unit> {
        if (Build.VERSION.SDK_INT < 30) {
            return RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "setAutoTimeZoneEnabled 需要 Android 11（API 30）及以上"
            )
        }
        return withOwner("设置自动时区开关") { policy ->
            policy.setAutoTimeZoneEnabled(admin, enabled)
        }
    }

    fun setAccountManagementDisabled(accountType: String, disabled: Boolean): RootAdminResult<Unit> = runValidated {
        require(accountType.isNotBlank()) { "accountType 不能为空" }
        require(!accountType.contains('\u0000')) { "accountType 不能包含 NUL 字符" }
        withOwner("设置账户管理限制") { policy ->
            policy.setAccountManagementDisabled(admin, accountType, disabled)
        }
    }

    // ---------------------------------------------------------------------
    // Settings 写入（通常仅 Device Owner / Profile Owner 可用）
    // ---------------------------------------------------------------------

    /** 写入 Global 设置（需要 Device Owner）。 */
    fun setGlobalSetting(setting: String, value: String): RootAdminResult<Unit> = runValidated {
        val name = Validators.requireSettingName(setting)
        require(!value.contains('\u0000')) { "设置值不能包含 NUL 字符" }
        withOwner("写入 Global 设置", allowProfileOwner = false) { policy ->
            policy.setGlobalSetting(admin, name, value)
        }
    }

    /** 写入 System 设置（API 28+，通常需要 Device Owner 或 Profile Owner）。 */
    fun setSystemSetting(setting: String, value: String): RootAdminResult<Unit> {
        if (Build.VERSION.SDK_INT < 28) {
            return RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "setSystemSetting 需要 Android 9（API 28）及以上"
            )
        }
        return runValidated {
            val name = Validators.requireSettingName(setting)
            require(!value.contains('\u0000')) { "设置值不能包含 NUL 字符" }
            withOwner("写入 System 设置") { policy ->
                policy.setSystemSetting(admin, name, value)
            }
        }
    }

    /** 写入 Secure 设置（通常需要 Device Owner 或 Profile Owner）。 */
    fun setSecureSetting(setting: String, value: String): RootAdminResult<Unit> = runValidated {
        val name = Validators.requireSettingName(setting)
        require(!value.contains('\u0000')) { "设置值不能包含 NUL 字符" }
        withOwner("写入 Secure 设置") { policy ->
            policy.setSecureSetting(admin, name, value)
        }
    }

    // ---------------------------------------------------------------------
    // 重启 / 静默安装卸载
    // ---------------------------------------------------------------------

    /** 立即重启设备（Device Owner 专属，调用后设备重启，通常不会返回）。 */
    fun reboot(): RootAdminResult<Unit> = withOwner("重启设备", allowProfileOwner = false) { policy ->
        policy.reboot(admin)
    }

    /**
     * 使用 PackageInstaller 静默安装 APK。
     *
     * Android 12+ 会设置 USER_ACTION_NOT_REQUIRED；旧版本可能需要用户确认或使用 Root 模块安装。
     * 必须在后台线程调用。
     */
    @JvmOverloads
    fun installPackage(apkFile: File, timeoutMs: Long = 60_000L): RootAdminResult<String> {
        if (ThreadChecks.isMainThread()) {
            return RootAdminResult.failure(RootAdminErrorCode.MAIN_THREAD, "同步安装不能在主线程执行，请切换到后台线程")
        }
        val ownerResult = requireOwnerResult("静默安装")
        if (ownerResult != null) return ownerResult
        if (!apkFile.isFile || !apkFile.canRead()) {
            return RootAdminResult.failure(
                RootAdminErrorCode.IO_ERROR,
                "APK 文件不存在或不可读",
                apkFile.absolutePath
            )
        }
        return try {
            val installer = appContext.packageManager.packageInstaller
            val action = "$appPackageName.PANDA_ROOTADMIN_INSTALL_RESULT"
            val latch = CountDownLatch(1)
            val statusRef = AtomicInteger(Int.MIN_VALUE)
            val messageRef = AtomicReference<String?>(null)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    statusRef.set(intent?.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE) ?: Int.MIN_VALUE)
                    messageRef.set(intent?.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                    latch.countDown()
                }
            }
            val filter = IntentFilter(action)
            var registered = false
            var sessionId = -1
            var committed = false
            try {
                registerReceiverCompat(receiver, filter)
                registered = true
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    apkFile.inputStream().use { input ->
                        session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
                            input.copyTo(out)
                            session.fsync(out)
                        }
                    }
                    val callback = Intent(action).setPackage(appPackageName)
                    val pendingFlags = PendingIntentFlags.updateCurrent or PendingIntentFlags.mutable
                    val pending = android.app.PendingIntent.getBroadcast(
                        appContext,
                        sessionId,
                        callback,
                        pendingFlags
                    )
                    session.commit(pending.intentSender)
                    committed = true
                }
                val finished = try {
                    latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
                if (!finished) {
                    RootAdminResult.failure(
                        RootAdminErrorCode.TIMEOUT,
                        "静默安装超时（${timeoutMs}ms）",
                        messageRef.get()
                    )
                } else {
                    val status = statusRef.get()
                    val message = messageRef.get()
                    when (status) {
                        PackageInstaller.STATUS_SUCCESS -> RootAdminResult.success(message ?: "Success")
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> RootAdminResult.failure(
                            RootAdminErrorCode.COMMAND_FAILED,
                            "安装需要用户确认（Android 12+ 的 Device Owner 才支持无交互静默安装）",
                            message
                        )
                        else -> RootAdminResult.failure(
                            RootAdminErrorCode.COMMAND_FAILED,
                            "静默安装失败（status=$status）",
                            message
                        )
                    }
                }
            } finally {
                if (sessionId >= 0 && !committed) {
                    runCatching { installer.abandonSession(sessionId) }
                }
                if (registered) {
                    runCatching { appContext.unregisterReceiver(receiver) }
                }
            }
        } catch (e: SecurityException) {
            securityFailure("静默安装", e)
        } catch (t: Throwable) {
            RootAdminResult.failure(
                RootAdminErrorCode.ERROR,
                "静默安装失败：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    @JvmOverloads
    fun installPackage(apkPath: String, timeoutMs: Long = 60_000L): RootAdminResult<String> =
        installPackage(File(apkPath), timeoutMs)

    /**
     * 使用 PackageInstaller 静默卸载指定包名；必须在后台线程调用。
     * 非 Device Owner / Profile Owner、系统不允许或需要用户确认时会返回失败。
     */
    @JvmOverloads
    fun uninstallPackage(packageName: String, timeoutMs: Long = 60_000L): RootAdminResult<Unit> {
        val pkg = try {
            Validators.requirePackageName(packageName)
        } catch (e: IllegalArgumentException) {
            return RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, e.message ?: "非法包名")
        }
        if (ThreadChecks.isMainThread()) {
            return RootAdminResult.failure(RootAdminErrorCode.MAIN_THREAD, "同步卸载不能在主线程执行，请切换到后台线程")
        }
        val ownerResult = requireOwnerResult("静默卸载")
        if (ownerResult != null) return ownerResult
        return try {
            val installer = appContext.packageManager.packageInstaller
            val action = "$appPackageName.PANDA_ROOTADMIN_UNINSTALL_RESULT"
            val latch = CountDownLatch(1)
            val statusRef = AtomicInteger(Int.MIN_VALUE)
            val messageRef = AtomicReference<String?>(null)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    statusRef.set(intent?.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE) ?: Int.MIN_VALUE)
                    messageRef.set(intent?.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                    latch.countDown()
                }
            }
            val filter = IntentFilter(action)
            var registered = false
            try {
                registerReceiverCompat(receiver, filter)
                registered = true
                val callback = Intent(action).setPackage(appPackageName)
                val pendingFlags = PendingIntentFlags.updateCurrent or PendingIntentFlags.mutable
                val pending = android.app.PendingIntent.getBroadcast(
                    appContext,
                    pkg.hashCode(),
                    callback,
                    pendingFlags
                )
                installer.uninstall(pkg, pending.intentSender)
                val finished = try {
                    latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
                if (!finished) {
                    RootAdminResult.failure(
                        RootAdminErrorCode.TIMEOUT,
                        "静默卸载超时（${timeoutMs}ms）",
                        messageRef.get()
                    )
                } else {
                    val status = statusRef.get()
                    val message = messageRef.get()
                    when (status) {
                        PackageInstaller.STATUS_SUCCESS -> RootAdminResult.success(Unit)
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> RootAdminResult.failure(
                            RootAdminErrorCode.COMMAND_FAILED,
                            "卸载需要用户确认，当前设备/版本不允许静默卸载",
                            message
                        )
                        else -> RootAdminResult.failure(
                            RootAdminErrorCode.COMMAND_FAILED,
                            "静默卸载失败（status=$status）",
                            message
                        )
                    }
                }
            } finally {
                if (registered) {
                    runCatching { appContext.unregisterReceiver(receiver) }
                }
            }
        } catch (e: SecurityException) {
            securityFailure("静默卸载", e)
        } catch (t: Throwable) {
            RootAdminResult.failure(
                RootAdminErrorCode.ERROR,
                "静默卸载失败：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private fun requireRestriction(restriction: String): String {
        require(restriction.isNotBlank() && Regex("^[a-z][a-z0-9_]*$").matches(restriction)) {
            "非法用户限制标识：$restriction"
        }
        return restriction
    }

    private fun registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(receiver, filter)
        }
    }

    private object PendingIntentFlags {
        val updateCurrent: Int = android.app.PendingIntent.FLAG_UPDATE_CURRENT
        val mutable: Int = if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0
    }

    private fun requireOwnerResult(action: String): RootAdminResult.Failure? {
        if (dpm == null) {
            return RootAdminResult.Failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "设备不支持 DevicePolicyManager"
            )
        }
        if (!isDeviceOwner() && !isProfileOwner()) {
            return RootAdminResult.Failure(
                RootAdminErrorCode.NOT_DEVICE_OWNER,
                "$action 需要 Device Owner 或 Profile Owner 身份"
            )
        }
        return null
    }

    private inline fun <T> withOwner(
        action: String,
        allowProfileOwner: Boolean = true,
        block: (DevicePolicyManager) -> T
    ): RootAdminResult<T> {
        val policy = dpm ?: return RootAdminResult.failure(
            RootAdminErrorCode.NOT_SUPPORTED,
            "设备不支持 DevicePolicyManager"
        )
        if (!isDeviceOwner() && !(allowProfileOwner && isProfileOwner())) {
            return RootAdminResult.failure(
                RootAdminErrorCode.NOT_DEVICE_OWNER,
                if (allowProfileOwner) "$action 需要 Device Owner 或 Profile Owner 身份"
                else "$action 需要 Device Owner 身份"
            )
        }
        return try {
            RootAdminResult.success(block(policy))
        } catch (e: SecurityException) {
            securityFailure(action, e)
        } catch (e: IllegalArgumentException) {
            RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, "$action 参数非法：${e.message}")
        } catch (e: IllegalStateException) {
            RootAdminResult.failure(RootAdminErrorCode.ERROR, "$action 状态异常：${e.message}")
        } catch (t: Throwable) {
            RootAdminResult.failure(
                RootAdminErrorCode.ERROR,
                "$action 失败：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    private fun securityFailure(action: String, e: SecurityException): RootAdminResult.Failure {
        val lower = (e.message ?: "").lowercase()
        val code = when {
            lower.contains("device owner") || lower.contains("profile owner") || lower.contains("not allowed") ->
                RootAdminErrorCode.NOT_DEVICE_OWNER

            else -> RootAdminErrorCode.PERMISSION_DENIED
        }
        return RootAdminResult.Failure(code, "$action 失败：权限不足", e.message)
    }

    private inline fun <T> runValidated(block: () -> RootAdminResult<T>): RootAdminResult<T> =
        try {
            block()
        } catch (e: IllegalArgumentException) {
            RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, e.message ?: "参数非法")
        } catch (t: Throwable) {
            RootAdminResult.failure(
                RootAdminErrorCode.ERROR,
                "${t.javaClass.simpleName}: ${t.message}"
            )
        }
}
