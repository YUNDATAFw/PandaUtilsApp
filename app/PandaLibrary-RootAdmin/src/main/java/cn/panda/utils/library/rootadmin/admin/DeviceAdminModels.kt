package cn.panda.utils.library.rootadmin.admin

import android.app.admin.DevicePolicyManager

/** 设备管理员密码质量（对应 [DevicePolicyManager.PASSWORD_QUALITY_*]）。 */
enum class PasswordQuality(val dpmValue: Int) {
    UNSPECIFIED(DevicePolicyManager.PASSWORD_QUALITY_UNSPECIFIED),
    SOMETHING(DevicePolicyManager.PASSWORD_QUALITY_SOMETHING),
    NUMERIC(DevicePolicyManager.PASSWORD_QUALITY_NUMERIC),
    NUMERIC_COMPLEX(DevicePolicyManager.PASSWORD_QUALITY_NUMERIC_COMPLEX),
    ALPHABETIC(DevicePolicyManager.PASSWORD_QUALITY_ALPHABETIC),
    ALPHANUMERIC(DevicePolicyManager.PASSWORD_QUALITY_ALPHANUMERIC),
    COMPLEX(DevicePolicyManager.PASSWORD_QUALITY_COMPLEX),

    @Suppress("DEPRECATION")
    BIOMETRIC_WEAK(DevicePolicyManager.PASSWORD_QUALITY_BIOMETRIC_WEAK)
}

/** Android 12+ Device Owner 密码复杂度等级（对应 [DevicePolicyManager.PASSWORD_COMPLEXITY_*]）。 */
enum class PasswordComplexity(val dpmValue: Int) {
    NONE(DevicePolicyManager.PASSWORD_COMPLEXITY_NONE),
    LOW(DevicePolicyManager.PASSWORD_COMPLEXITY_LOW),
    MEDIUM(DevicePolicyManager.PASSWORD_COMPLEXITY_MEDIUM),
    HIGH(DevicePolicyManager.PASSWORD_COMPLEXITY_HIGH)
}

/**
 * 密码策略集合，由 [DeviceAdminManager.applyPasswordPolicy] 一次性应用。
 * 数值均不能为负；为 0 表示不限制对应项（仍会写入 0）。
 */
data class DevicePasswordPolicy(
    val quality: PasswordQuality = PasswordQuality.UNSPECIFIED,
    val minLength: Int = 0,
    val minLetters: Int = 0,
    val minUpperCase: Int = 0,
    val minLowerCase: Int = 0,
    val minNumeric: Int = 0,
    val minSymbols: Int = 0,
    val minNonLetter: Int = 0,
    val maxFailedAttemptsForWipe: Int? = null,
    val maxTimeToLockMs: Long? = null
) {
    fun validate(): DevicePasswordPolicy {
        require(minLength >= 0) { "minLength 不能为负数" }
        require(minLetters >= 0) { "minLetters 不能为负数" }
        require(minUpperCase >= 0) { "minUpperCase 不能为负数" }
        require(minLowerCase >= 0) { "minLowerCase 不能为负数" }
        require(minNumeric >= 0) { "minNumeric 不能为负数" }
        require(minSymbols >= 0) { "minSymbols 不能为负数" }
        require(minNonLetter >= 0) { "minNonLetter 不能为负数" }
        maxFailedAttemptsForWipe?.let { require(it >= 0) { "maxFailedAttemptsForWipe 不能为负数" } }
        maxTimeToLockMs?.let { require(it >= 0L) { "maxTimeToLockMs 不能为负数" } }
        return this
    }
}

/** Keyguard 禁用特性位标记（多个 flag 可按位或组合）。 */
@Suppress("DEPRECATION")
object KeyguardDisableFlags {
    const val NONE: Int = DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE
    const val WIDGETS_ALL: Int = DevicePolicyManager.KEYGUARD_DISABLE_WIDGETS_ALL
    const val SECURE_CAMERA: Int = DevicePolicyManager.KEYGUARD_DISABLE_SECURE_CAMERA
    const val SECURE_NOTIFICATIONS: Int = DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS
    const val UNREDACTED_NOTIFICATIONS: Int = DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS
    const val TRUST_AGENTS: Int = DevicePolicyManager.KEYGUARD_DISABLE_TRUST_AGENTS
    const val FINGERPRINT: Int = DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT
    const val REMOTE_INPUT: Int = DevicePolicyManager.KEYGUARD_DISABLE_REMOTE_INPUT
    const val SHORTCUTS_ALL: Int = DevicePolicyManager.KEYGUARD_DISABLE_SHORTCUTS_ALL
    const val FACE: Int = DevicePolicyManager.KEYGUARD_DISABLE_FACE
    const val IRIS: Int = DevicePolicyManager.KEYGUARD_DISABLE_IRIS
    const val BIOMETRICS: Int = DevicePolicyManager.KEYGUARD_DISABLE_BIOMETRICS
    const val ALL: Int = DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_ALL
}

/** 恢复出厂（wipeData）flags，可按位或组合。 */
@Suppress("DEPRECATION")
object WipeFlags {
    const val NONE: Int = 0

    /** 同时清除外部存储（SD 卡）数据。 */
    const val EXTERNAL_STORAGE: Int = DevicePolicyManager.WIPE_EXTERNAL_STORAGE

    /** 清除恢复出厂保护数据（FRP）。 */
    const val RESET_PROTECTION_DATA: Int = DevicePolicyManager.WIPE_RESET_PROTECTION_DATA

    /** 同时清除 eUICC（eSIM）数据。 */
    const val EUICC: Int = DevicePolicyManager.WIPE_EUICC
}

/** LockTask 特性位标记（多个 flag 可按位或组合）。 */
object LockTaskFeatures {
    const val NONE: Int = DevicePolicyManager.LOCK_TASK_FEATURE_NONE
    const val SYSTEM_INFO: Int = DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
    const val NOTIFICATIONS: Int = DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS
    const val HOME: Int = DevicePolicyManager.LOCK_TASK_FEATURE_HOME
    const val OVERVIEW: Int = DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW
    const val GLOBAL_ACTIONS: Int = DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS
    const val KEYGUARD: Int = DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD
    const val BLOCK_ACTIVITY_START_IN_TASK: Int = DevicePolicyManager.LOCK_TASK_FEATURE_BLOCK_ACTIVITY_START_IN_TASK
}

/** 权限授予状态（Device Owner / Profile Owner）。 */
enum class PermissionGrantState(val dpmValue: Int) {
    DEFAULT(DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT),
    GRANTED(DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED),
    DENIED(DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED);

    companion object {
        @JvmStatic
        fun fromDpmValue(value: Int): PermissionGrantState? = entries.firstOrNull { it.dpmValue == value }
    }
}

/** 权限策略（Device Owner / Profile Owner）。 */
enum class PermissionPolicy(val dpmValue: Int) {
    PROMPT(DevicePolicyManager.PERMISSION_POLICY_PROMPT),
    AUTO_GRANT(DevicePolicyManager.PERMISSION_POLICY_AUTO_GRANT),
    AUTO_DENY(DevicePolicyManager.PERMISSION_POLICY_AUTO_DENY)
}

/** 常用用户限制常量（[DevicePolicyManager.addUserRestriction]）。 */
object UserRestrictions {
    const val DISALLOW_CAMERA = "no_camera"
    const val DISALLOW_CAMERA_TOGGLE = "disallow_camera_toggle"
    const val DISALLOW_MICROPHONE_TOGGLE = "disallow_microphone_toggle"

    @JvmField
    val COMMON: List<String> = listOf(
        "no_camera",
        "no_config_wifi",
        "no_config_bluetooth",
        "no_config_tethering",
        "no_config_vpn",
        "no_config_credentials",
        "no_config_date_time",
        "no_install_apps",
        "no_install_unknown_sources",
        "no_uninstall_apps",
        "no_factory_reset",
        "no_add_user",
        "no_remove_user",
        "no_usb_file_transfer",
        "no_debugging_features",
        "no_safe_boot",
        "no_outgoing_calls",
        "no_sms",
        "no_share_location",
        "no_adjust_volume",
        "no_create_windows",
        "no_airplane_mode",
        "no_data_roaming",
        "no_bluetooth",
        "no_bluetooth_sharing",
        "no_network_reset",
        "no_control_apps",
        "no_modify_accounts",
        "no_set_wallpaper",
        "no_system_error_dialogs",
        "no_printing"
    )
}
