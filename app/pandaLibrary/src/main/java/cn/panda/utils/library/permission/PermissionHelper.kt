package cn.panda.utils.library.permission

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * 权限状态查询、基础判定与常见能力检查（不内置 UI，不自动弹权限框）。
 */
object PermissionHelper {

    @JvmStatic
    fun isGranted(context: Context, permission: String): Boolean =
        status(context, permission) == PermissionStatus.GRANTED

    @JvmStatic
    fun status(context: Context, permission: String): PermissionStatus {
        if (permission.isBlank()) return PermissionStatus.DENIED
        return try {
            val granted = ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
            PermissionStatus.fromGranted(granted)
        } catch (_: Throwable) {
            PermissionStatus.DENIED
        }
    }

    @JvmStatic
    fun statuses(context: Context, permissions: Collection<String>): Map<String, PermissionStatus> {
        val result = LinkedHashMap<String, PermissionStatus>()
        for (permission in permissions) {
            if (!result.containsKey(permission)) {
                result[permission] = status(context, permission)
            }
        }
        return result
    }

    @JvmStatic
    fun missing(context: Context, permissions: Collection<String>): List<String> =
        permissions.asSequence()
            .distinct()
            .filter { status(context, it) != PermissionStatus.GRANTED }
            .toList()

    @JvmStatic
    fun declaredPermissions(context: Context): List<String> =
        ManifestPermissionScanner.declaredPermissions(context)

    @JvmStatic
    fun isDeclared(context: Context, permission: String): Boolean =
        declaredPermissions(context).contains(permission)

    @JvmStatic
    fun shouldShowRationale(activity: Activity, permission: String): Boolean =
        try {
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        } catch (_: Throwable) {
            false
        }

    /** 权限保护级别是否为运行时（dangerous）权限。 */
    @JvmStatic
    fun isRuntimePermission(context: Context, permission: String): Boolean =
        ManifestPermissionScanner.protectionOf(context, permission) == PermissionProtection.DANGEROUS

    /**
     * 是否可以直接通过系统权限弹窗申请：
     * 必须是 Manifest 已声明且保护级别为 dangerous 的权限。
     */
    @JvmStatic
    fun isDirectlyRequestable(context: Context, permission: String): Boolean =
        isDeclared(context, permission) && isRuntimePermission(context, permission)

    @JvmStatic
    fun isSpecialAccessGranted(context: Context, access: SpecialAccess): Boolean =
        SpecialAccessHelper.isGranted(context, access)

    /**
     * Android 14（API 34）部分照片/视频授权检测：
     * 声明并申请 READ_MEDIA_VISUAL_USER_SELECTED 后，用户选择“部分允许”时，
     * 完整媒体权限为 DENIED，而该权限为 GRANTED。
     */
    @JvmStatic
    fun hasPartialMediaAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val visualSelected = isGranted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        if (!visualSelected) return false
        val imagesGranted = isGranted(context, Manifest.permission.READ_MEDIA_IMAGES)
        val videoGranted = isGranted(context, Manifest.permission.READ_MEDIA_VIDEO)
        return !imagesGranted || !videoGranted
    }

    /** 图片/视频是否至少具有完整或部分访问权限。 */
    @JvmStatic
    fun hasAnyVisualMediaAccess(context: Context): Boolean =
        isGranted(context, Manifest.permission.READ_MEDIA_IMAGES) ||
            isGranted(context, Manifest.permission.READ_MEDIA_VIDEO) ||
            (Build.VERSION.SDK_INT >= 34 &&
                isGranted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) ||
            (Build.VERSION.SDK_INT < 33 &&
                isGranted(context, Manifest.permission.READ_EXTERNAL_STORAGE))

    /** 系统级/特权权限（如 WRITE_SECURE_SETTINGS）通常无法由普通应用直接申请。 */
    @JvmStatic
    fun isPrivilegedPermission(context: Context, permission: String): Boolean {
        val protection = ManifestPermissionScanner.protectionOf(context, permission)
        return protection == PermissionProtection.SIGNATURE ||
            protection == PermissionProtection.PRIVILEGED ||
            protection == PermissionProtection.INTERNAL ||
            permission == Manifest.permission.WRITE_SECURE_SETTINGS
    }
}
