package cn.panda.utils.library.permission

import android.Manifest
import android.os.Build
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions

/**
 * 常见权限预设，按 Android API 版本自动映射为实际需要申请的权限名。
 *
 * 所有带 `apiLevel` 参数的方法都便于单元测试与显式指定目标版本；
 * 默认使用当前设备的 [Build.VERSION.SDK_INT]。
 */
object PermissionPresets {

    @JvmField val CAMERA: List<String> = listOf(Manifest.permission.CAMERA)
    @JvmField val MICROPHONE: List<String> = listOf(Manifest.permission.RECORD_AUDIO)
    @JvmField val CONTACTS: List<String> = listOf(
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.WRITE_CONTACTS
    )
    @JvmField val CALENDAR: List<String> = listOf(
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.WRITE_CALENDAR
    )
    @JvmField val PHONE: List<String> = listOf(
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.CALL_PHONE
    )
    @JvmField val SMS: List<String> = listOf(
        Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.READ_SMS
    )

    /** 定位：同时返回粗略与精确定位，兼容 Android 12+ 精确/粗略成对申请的约束。 */
    @JvmField val LOCATION: List<String> = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    @JvmField val LOCATION_COARSE: List<String> = listOf(
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    @JvmField val BLUETOOTH: List<String> = bluetooth(Build.VERSION.SDK_INT)

    /** 通知权限：Android 13（API 33）及以上需要申请，低版本无需申请返回空列表。 */
    @JvmStatic
    fun notification(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        if (apiLevel >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()

    /** 定位：粗略 + 精确；Android 12+ 必须成对申请精确与粗略定位。 */
    @JvmStatic
    fun location(apiLevel: Int = Build.VERSION.SDK_INT): List<String> = LOCATION

    /** 后台定位：Android 10（API 29）起为独立权限，需先获得前台定位。 */
    @JvmStatic
    fun backgroundLocation(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        if (apiLevel >= 29) listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else emptyList()

    /** 蓝牙权限：与 [BtPermissions.requiredForApi] 保持同一套版本规则。 */
    @JvmStatic
    fun bluetooth(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        BtPermissions.requiredForApi(apiLevel)

    /** 活动识别：Android 10（API 29）起为运行时权限。 */
    @JvmStatic
    fun activityRecognition(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        if (apiLevel >= 29) listOf(Manifest.permission.ACTIVITY_RECOGNITION) else emptyList()

    /** 读取图片：API 34+ 可同时声明部分照片授权权限。 */
    @JvmStatic
    fun mediaImages(
        apiLevel: Int = Build.VERSION.SDK_INT,
        includePartial: Boolean = true
    ): List<String> = when {
        apiLevel >= 34 && includePartial -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        apiLevel >= 33 -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** 读取视频：API 34+ 可同时声明部分照片/视频授权权限。 */
    @JvmStatic
    fun mediaVideo(
        apiLevel: Int = Build.VERSION.SDK_INT,
        includePartial: Boolean = true
    ): List<String> = when {
        apiLevel >= 34 && includePartial -> listOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        apiLevel >= 33 -> listOf(Manifest.permission.READ_MEDIA_VIDEO)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** 读取音频：API 33+ 使用 READ_MEDIA_AUDIO，低版本使用存储读取权限。 */
    @JvmStatic
    fun mediaAudio(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        if (apiLevel >= 33) {
            listOf(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    /** 媒体读取（图片 + 视频）：API 34+ 默认包含部分授权权限。 */
    @JvmStatic
    fun mediaVisual(
        apiLevel: Int = Build.VERSION.SDK_INT,
        includePartial: Boolean = true
    ): List<String> = when {
        apiLevel >= 34 && includePartial -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        apiLevel >= 33 -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** 旧版“存储读取”语义预设：API 33+ 展开为媒体权限，低版本展开为存储读取权限。 */
    @JvmStatic
    fun storageRead(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        mediaVisual(apiLevel) + mediaAudio(apiLevel)

    /**
     * 旧版“存储写入”语义预设：
     * Android 10（API 29）起分区存储生效，不再把 WRITE_EXTERNAL_STORAGE 当作有效权限；
     * API 28 及以下返回 WRITE_EXTERNAL_STORAGE。
     */
    @JvmStatic
    fun storageWrite(apiLevel: Int = Build.VERSION.SDK_INT): List<String> =
        if (apiLevel <= 28) listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE) else emptyList()
}
