package cn.panda.utils.library.rootadmin.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult

/**
 * 设备管理员基础工具（对应普通 Device Admin 权限）。
 *
 * 本模块不内置任何 `DeviceAdminReceiver` 与 `device_admin.xml`：
 * 宿主 App 需要自行声明 Receiver 并在 `res/xml/` 中配置所需 `uses-policies`，
 * 然后通过 [componentFor] 构造 ComponentName 传入。
 */
@Suppress("DEPRECATION")
class DeviceAdminManager @JvmOverloads constructor(
    context: Context,
    private val admin: ComponentName? = null
) {
    private val appContext: Context = context.applicationContext ?: context
    private val dpm: DevicePolicyManager? =
        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    /** 原始 DevicePolicyManager，高级场景可直接使用。 */
    val service: DevicePolicyManager? get() = dpm

    val adminComponent: ComponentName? get() = admin

    /** 是否已激活指定设备管理员组件（默认使用构造时传入的 admin）。 */
    @JvmOverloads
    fun isAdminActive(component: ComponentName? = admin): Boolean {
        val comp = component ?: return false
        val policy = dpm ?: return false
        return try {
            policy.isAdminActive(comp)
        } catch (_: Throwable) {
            false
        }
    }

    fun getActiveAdmins(): RootAdminResult<List<ComponentName>> = withDpm("查询已激活的设备管理员") { policy ->
        policy.activeAdmins?.toList() ?: emptyList()
    }

    fun isDeviceOwnerApp(): Boolean = withDpmBoolean("判断 Device Owner") { policy ->
        policy.isDeviceOwnerApp(appContext.packageName)
    }

    fun isProfileOwnerApp(): Boolean = withDpmBoolean("判断 Profile Owner") { policy ->
        policy.isProfileOwnerApp(appContext.packageName)
    }

    fun isDeviceOwnerOrProfileOwner(): Boolean = isDeviceOwnerApp() || isProfileOwnerApp()

    /** 拉起系统“激活设备管理员”页面。 */
    @JvmOverloads
    fun activate(explanation: String? = null): RootAdminResult<Unit> {
        val comp = admin ?: return RootAdminResult.failure(
            RootAdminErrorCode.INVALID_ARGUMENT,
            "未提供 DeviceAdminReceiver 的 ComponentName"
        )
        return openActivation(appContext, comp, explanation)
    }

    /** 取消激活当前设备管理员；未激活时返回 Success(false)。 */
    fun deactivate(): RootAdminResult<Boolean> = withAdmin("取消设备管理员") { policy, comp ->
        if (!policy.isAdminActive(comp)) {
            false
        } else {
            policy.removeActiveAdmin(comp)
            true
        }
    }

    /** 立即锁屏。 */
    @JvmOverloads
    fun lockNow(flags: Int = 0): RootAdminResult<Unit> = withAdmin("锁屏") { policy, _ ->
        policy.lockNow(flags)
    }

    /**
     * 恢复出厂设置（会清除设备数据）。
     * 调用前请由宿主 App 做二次确认；可选 flags 见 [WipeFlags]。
     */
    @JvmOverloads
    fun wipeData(flags: Int = WipeFlags.NONE): RootAdminResult<Unit> = withAdmin("恢复出厂设置") { policy, _ ->
        policy.wipeData(flags)
    }

    fun setCameraDisabled(disabled: Boolean): RootAdminResult<Unit> = withAdmin("设置相机禁用") { policy, comp ->
        policy.setCameraDisabled(comp, disabled)
    }

    fun isCameraDisabled(): RootAdminResult<Boolean> = withAdmin("查询相机禁用状态") { policy, comp ->
        policy.getCameraDisabled(comp)
    }

    fun setKeyguardDisabledFeatures(flags: Int): RootAdminResult<Unit> =
        withAdmin("设置 Keyguard 禁用特性") { policy, comp ->
            policy.setKeyguardDisabledFeatures(comp, flags)
        }

    fun getKeyguardDisabledFeatures(): RootAdminResult<Int> =
        withAdmin("查询 Keyguard 禁用特性") { policy, comp ->
            policy.getKeyguardDisabledFeatures(comp)
        }

    fun setPasswordQuality(quality: PasswordQuality): RootAdminResult<Unit> =
        withAdmin("设置密码质量") { policy, comp ->
            policy.setPasswordQuality(comp, quality.dpmValue)
        }

    fun getPasswordQuality(): RootAdminResult<PasswordQuality> =
        withAdmin("查询密码质量") { policy, comp ->
            val value = policy.getPasswordQuality(comp)
            PasswordQuality.entries.firstOrNull { it.dpmValue == value }
                ?: throw IllegalStateException("未知密码质量值：$value")
        }

    /**
     * Android 12+ 推荐使用密码复杂度（[setRequiredPasswordComplexity]）；
     * 该接口在 API 31+ 生效，旧版本返回 NOT_SUPPORTED。
     */
    fun setRequiredPasswordComplexity(complexity: PasswordComplexity): RootAdminResult<Unit> {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            return RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "setRequiredPasswordComplexity 需要 Android 12（API 31）及以上"
            )
        }
        return withAdmin("设置密码复杂度") { policy, _ ->
            policy.setRequiredPasswordComplexity(complexity.dpmValue)
        }
    }

    /** 一次性应用密码策略集合；任一步骤抛异常则返回失败（可能部分字段已生效）。 */
    fun applyPasswordPolicy(policy: DevicePasswordPolicy): RootAdminResult<Unit> {
        val validated = try {
            policy.validate()
        } catch (e: IllegalArgumentException) {
            return RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, e.message ?: "密码策略参数非法")
        }
        return withAdmin("应用密码策略") { p, comp ->
            p.setPasswordQuality(comp, validated.quality.dpmValue)
            p.setPasswordMinimumLength(comp, validated.minLength)
            p.setPasswordMinimumLetters(comp, validated.minLetters)
            p.setPasswordMinimumUpperCase(comp, validated.minUpperCase)
            p.setPasswordMinimumLowerCase(comp, validated.minLowerCase)
            p.setPasswordMinimumNumeric(comp, validated.minNumeric)
            p.setPasswordMinimumSymbols(comp, validated.minSymbols)
            p.setPasswordMinimumNonLetter(comp, validated.minNonLetter)
            validated.maxFailedAttemptsForWipe?.let { p.setMaximumFailedPasswordsForWipe(comp, it) }
            validated.maxTimeToLockMs?.let { p.setMaximumTimeToLock(comp, it) }
            Unit
        }
    }

    fun setMaximumFailedPasswordsForWipe(count: Int): RootAdminResult<Unit> {
        if (count < 0) {
            return RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, "count 不能为负数：$count")
        }
        return withAdmin("设置最大错误密码次数") { policy, comp ->
            policy.setMaximumFailedPasswordsForWipe(comp, count)
        }
    }

    fun setMaximumTimeToLock(timeoutMs: Long): RootAdminResult<Unit> {
        if (timeoutMs < 0L) {
            return RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, "timeoutMs 不能为负数：$timeoutMs")
        }
        return withAdmin("设置最大锁屏超时") { policy, comp ->
            policy.setMaximumTimeToLock(comp, timeoutMs)
        }
    }

    private inline fun <T> withDpm(
        action: String,
        block: (DevicePolicyManager) -> T
    ): RootAdminResult<T> {
        val policy = dpm ?: return RootAdminResult.failure(
            RootAdminErrorCode.NOT_SUPPORTED,
            "设备不支持 DevicePolicyManager"
        )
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

    private inline fun <T> withAdmin(
        action: String,
        block: (DevicePolicyManager, ComponentName) -> T
    ): RootAdminResult<T> {
        val policy = dpm ?: return RootAdminResult.failure(
            RootAdminErrorCode.NOT_SUPPORTED,
            "设备不支持 DevicePolicyManager"
        )
        val comp = admin ?: return RootAdminResult.failure(
            RootAdminErrorCode.INVALID_ARGUMENT,
            "未提供 DeviceAdminReceiver 的 ComponentName"
        )
        return try {
            RootAdminResult.success(block(policy, comp))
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

    private inline fun withDpmBoolean(
        action: String,
        block: (DevicePolicyManager) -> Boolean
    ): Boolean = when (val result = withDpm(action, block)) {
        is RootAdminResult.Success -> result.value
        is RootAdminResult.Failure -> false
    }

    private fun securityFailure(action: String, e: SecurityException): RootAdminResult.Failure {
        val lower = (e.message ?: "").lowercase()
        val code = when {
            lower.contains("not active") || lower.contains("not an active") || lower.contains("not a device admin") ->
                RootAdminErrorCode.NOT_DEVICE_ADMIN

            lower.contains("device owner") || lower.contains("profile owner") || lower.contains("not allowed") ->
                RootAdminErrorCode.NOT_DEVICE_OWNER

            else -> RootAdminErrorCode.PERMISSION_DENIED
        }
        return RootAdminResult.Failure(code, "$action 失败：权限不足", e.message)
    }

    companion object {
        /** 由宿主 App 的 Receiver 类构造 ComponentName。 */
        @JvmStatic
        fun componentFor(context: Context, receiverClass: Class<out DeviceAdminReceiver>): ComponentName =
            ComponentName(context, receiverClass)

        /** 构造系统“激活设备管理员”Intent（需宿主自行 startActivity）。 */
        @JvmStatic
        @JvmOverloads
        fun buildActivationIntent(admin: ComponentName, explanation: String? = null): Intent {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            if (!explanation.isNullOrBlank()) {
                intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation)
            }
            return intent
        }

        /** 打开系统“激活设备管理员”页面。 */
        @JvmStatic
        @JvmOverloads
        fun openActivation(
            context: Context,
            admin: ComponentName,
            explanation: String? = null
        ): RootAdminResult<Unit> = try {
            val intent = buildActivationIntent(admin, explanation)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            RootAdminResult.success(Unit)
        } catch (e: ActivityNotFoundException) {
            RootAdminResult.failure(
                RootAdminErrorCode.NOT_SUPPORTED,
                "系统未提供设备管理员激活页面",
                e.message
            )
        } catch (t: Throwable) {
            RootAdminResult.failure(
                RootAdminErrorCode.ERROR,
                "打开设备管理员激活页失败：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }
}
