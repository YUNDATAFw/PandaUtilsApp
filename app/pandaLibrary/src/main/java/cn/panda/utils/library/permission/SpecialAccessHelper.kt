package cn.panda.utils.library.permission

import android.app.AlarmManager
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

/**
 * 特殊访问权限的状态查询与系统设置页跳转。
 *
 * 仅提供公开 API 的能力查询与跳转，不通过 Root / 反射修改系统状态。
 */
object SpecialAccessHelper {

    @JvmStatic
    fun isGranted(context: Context, access: SpecialAccess): Boolean =
        status(context, access) == SpecialAccessStatus.GRANTED

    @JvmStatic
    fun status(context: Context, access: SpecialAccess): SpecialAccessStatus {
        val app = context.applicationContext ?: context
        // Android 11 及以下不存在精确闹钟特殊权限，精确闹钟可直接使用，视为满足。
        if (access == SpecialAccess.EXACT_ALARM && Build.VERSION.SDK_INT < 31) {
            return SpecialAccessStatus.GRANTED
        }
        if (!isSpecialAccessSupportedOn(access, Build.VERSION.SDK_INT)) {
            return SpecialAccessStatus.UNSUPPORTED
        }
        return try {
            when (access) {
                SpecialAccess.OVERLAY ->
                    if (Settings.canDrawOverlays(app)) SpecialAccessStatus.GRANTED else SpecialAccessStatus.DENIED
                SpecialAccess.ACCESSIBILITY ->
                    if (isAccessibilityServiceEnabled(app)) SpecialAccessStatus.GRANTED else SpecialAccessStatus.DENIED
                SpecialAccess.INSTALL_UNKNOWN_APPS ->
                    if (app.packageManager.canRequestPackageInstalls()) {
                        SpecialAccessStatus.GRANTED
                    } else {
                        SpecialAccessStatus.DENIED
                    }
                SpecialAccess.MANAGE_ALL_FILES ->
                    if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
                        SpecialAccessStatus.GRANTED
                    } else {
                        SpecialAccessStatus.DENIED
                    }
                SpecialAccess.WRITE_SETTINGS ->
                    if (Settings.System.canWrite(app)) SpecialAccessStatus.GRANTED else SpecialAccessStatus.DENIED
                SpecialAccess.NOTIFICATION_LISTENER ->
                    if (isNotificationListenerEnabled(app)) {
                        SpecialAccessStatus.GRANTED
                    } else {
                        SpecialAccessStatus.DENIED
                    }
                SpecialAccess.IGNORE_BATTERY_OPTIMIZATION -> {
                    val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    if (power?.isIgnoringBatteryOptimizations(app.packageName) == true) {
                        SpecialAccessStatus.GRANTED
                    } else {
                        SpecialAccessStatus.DENIED
                    }
                }
                SpecialAccess.EXACT_ALARM -> {
                    if (Build.VERSION.SDK_INT < 31) {
                        SpecialAccessStatus.GRANTED
                    } else {
                        val alarm = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                        if (alarm?.canScheduleExactAlarms() == true) {
                            SpecialAccessStatus.GRANTED
                        } else {
                            SpecialAccessStatus.DENIED
                        }
                    }
                }
                SpecialAccess.USAGE_ACCESS ->
                    if (hasUsageAccess(app)) SpecialAccessStatus.GRANTED else SpecialAccessStatus.DENIED
                SpecialAccess.DEVICE_ADMIN ->
                    // 设备管理员必须由宿主 App 提供 DeviceAdminReceiver 组件，使用 DeviceAdminHelper 查询/激活。
                    SpecialAccessStatus.UNSUPPORTED
            }
        } catch (_: Throwable) {
            SpecialAccessStatus.UNSUPPORTED
        }
    }

    @JvmStatic
    fun openSettings(context: Context, access: SpecialAccess): SettingsJumpResult {
        val app = context.applicationContext ?: context
        val packageUri = Uri.parse("package:${app.packageName}")
        val intents = ArrayList<Intent>()
        when (access) {
            SpecialAccess.OVERLAY -> {
                intents += Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
            }
            SpecialAccess.ACCESSIBILITY -> {
                intents += Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
            SpecialAccess.INSTALL_UNKNOWN_APPS -> {
                if (Build.VERSION.SDK_INT >= 26) {
                    intents += Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)
                }
            }
            SpecialAccess.MANAGE_ALL_FILES -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    intents += Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
                    intents += Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                }
            }
            SpecialAccess.WRITE_SETTINGS -> {
                intents += Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, packageUri)
            }
            SpecialAccess.NOTIFICATION_LISTENER -> {
                intents += Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
            SpecialAccess.IGNORE_BATTERY_OPTIMIZATION -> {
                intents += Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
                intents += Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            }
            SpecialAccess.EXACT_ALARM -> {
                if (Build.VERSION.SDK_INT >= 31) {
                    intents += Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
                }
            }
            SpecialAccess.USAGE_ACCESS -> {
                intents += Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            }
            SpecialAccess.DEVICE_ADMIN -> {
                intents += Intent(Settings.ACTION_SECURITY_SETTINGS)
            }
        }
        return SettingsNavigator.open(context, intents)
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        if (enabled.isBlank()) return false
        return enabled.split(':').any { entry ->
            ComponentName.unflattenFromString(entry)?.packageName == context.packageName
        }
    }

    private fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        if (enabled.isBlank()) return false
        return enabled.split(':').any { entry ->
            ComponentName.unflattenFromString(entry)?.packageName == context.packageName
        }
    }

    private fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}
