package cn.panda.utils.library.permission

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 设备管理员（Device Admin）状态查询与激活页跳转。
 *
 * 宿主 App 需要声明并配置自己的 `DeviceAdminReceiver` 及其 `device_admin.xml` 策略文件。
 */
object DeviceAdminHelper {

    @JvmStatic
    fun isActive(context: Context, admin: ComponentName): Boolean {
        val app = context.applicationContext ?: context
        val dpm = app.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return try {
            dpm.isAdminActive(admin)
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    @JvmOverloads
    fun openActivate(
        context: Context,
        admin: ComponentName,
        explanation: String? = null
    ): SettingsJumpResult {
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
        if (!explanation.isNullOrBlank()) {
            intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation)
        }
        return SettingsNavigator.open(context, listOf(intent))
    }

    @JvmStatic
    fun openSettings(context: Context): SettingsJumpResult =
        SettingsNavigator.openAction(context, Settings.ACTION_SECURITY_SETTINGS)
}
