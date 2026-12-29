package cn.panda.utils.library.permission

/**
 * 普通 Android 权限状态（两态模型）。
 *
 * 说明：Android 在首次申请前无法可靠区分“从未申请”和“永久拒绝”，
 * 因此本库只提供 [GRANTED] / [DENIED] 两态。需要判断是否应展示说明或引导去设置时，
 * 调用方可以结合 [PermissionHelper.shouldShowRationale] 自行决定。
 */
enum class PermissionStatus {
    GRANTED,
    DENIED;

    companion object {
        @JvmStatic
        fun fromGranted(granted: Boolean): PermissionStatus =
            if (granted) GRANTED else DENIED
    }
}
