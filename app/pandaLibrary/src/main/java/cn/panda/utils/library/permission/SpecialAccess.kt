package cn.panda.utils.library.permission

/** 无法通过普通运行时权限弹窗授予的特殊访问权限 / 特殊设置页。 */
enum class SpecialAccess {
    OVERLAY,
    ACCESSIBILITY,
    INSTALL_UNKNOWN_APPS,
    MANAGE_ALL_FILES,
    WRITE_SETTINGS,
    NOTIFICATION_LISTENER,
    IGNORE_BATTERY_OPTIMIZATION,
    EXACT_ALARM,
    USAGE_ACCESS,
    DEVICE_ADMIN;

    companion object {
        @JvmStatic
        fun fromPermission(permission: String?): SpecialAccess? = when (permission) {
            android.Manifest.permission.SYSTEM_ALERT_WINDOW -> OVERLAY
            android.Manifest.permission.BIND_ACCESSIBILITY_SERVICE -> ACCESSIBILITY
            android.Manifest.permission.REQUEST_INSTALL_PACKAGES -> INSTALL_UNKNOWN_APPS
            android.Manifest.permission.MANAGE_EXTERNAL_STORAGE -> MANAGE_ALL_FILES
            android.Manifest.permission.WRITE_SETTINGS -> WRITE_SETTINGS
            android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE -> NOTIFICATION_LISTENER
            android.Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS -> IGNORE_BATTERY_OPTIMIZATION
            android.Manifest.permission.SCHEDULE_EXACT_ALARM -> EXACT_ALARM
            android.Manifest.permission.USE_EXACT_ALARM -> EXACT_ALARM
            android.Manifest.permission.PACKAGE_USAGE_STATS -> USAGE_ACCESS
            android.Manifest.permission.BIND_DEVICE_ADMIN -> DEVICE_ADMIN
            else -> null
        }
    }
}

enum class SpecialAccessStatus {
    GRANTED,
    DENIED,
    UNSUPPORTED
}

internal fun isSpecialAccessSupportedOn(access: SpecialAccess, apiLevel: Int): Boolean = when (access) {
    SpecialAccess.INSTALL_UNKNOWN_APPS -> apiLevel >= 26
    SpecialAccess.MANAGE_ALL_FILES -> apiLevel >= 30
    SpecialAccess.EXACT_ALARM -> apiLevel >= 31
    else -> apiLevel >= 23
}
