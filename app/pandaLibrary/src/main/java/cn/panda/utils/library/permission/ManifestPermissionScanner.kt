package cn.panda.utils.library.permission

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build

enum class PermissionProtection {
    NORMAL,
    DANGEROUS,
    SIGNATURE,
    PRIVILEGED,
    INTERNAL,
    SPECIAL,
    UNKNOWN
}

data class ManifestPermissionEntry(
    val permission: String,
    val status: PermissionStatus,
    val protection: PermissionProtection,
    val protectionLevel: Int,
    val group: String?,
    val label: String?,
    val specialAccess: SpecialAccess?,
    val specialAccessStatus: SpecialAccessStatus?
)

class ManifestScanResult(
    val permissions: List<ManifestPermissionEntry>,
    val error: String?
) {
    val isSuccess: Boolean get() = error == null

    companion object {
        @JvmStatic
        fun failure(message: String): ManifestScanResult =
            ManifestScanResult(emptyList(), message)
    }
}

/**
 * 读取当前 App 在 Manifest 中声明的全部权限并检测授权状态、保护级别与特殊权限关联。
 */
object ManifestPermissionScanner {

    @JvmStatic
    @Suppress("DEPRECATION")
    fun scan(context: Context): ManifestScanResult {
        val app = context.applicationContext ?: context
        val declared = try {
            loadDeclaredPermissions(app)
        } catch (t: Throwable) {
            return ManifestScanResult.failure("读取 Manifest 权限失败：${t.javaClass.simpleName}: ${t.message}")
        }
        val pm = app.packageManager
        val entries = ArrayList<ManifestPermissionEntry>(declared.size)
        for (permission in declared) {
            // -1 表示当前环境未能读取到该权限的 PermissionInfo。
            var protectionLevel = -1
            var group: String? = null
            var label: String? = null
            var info: PermissionInfo? = null
            try {
                @Suppress("DEPRECATION")
                info = pm.getPermissionInfo(permission, 0)
                protectionLevel = info.protectionLevel
                group = info.group
                label = try {
                    info.loadLabel(pm)?.toString()
                } catch (_: Throwable) {
                    null
                }
            } catch (_: PackageManager.NameNotFoundException) {
                // 权限由系统定义但当前环境查不到时归为 UNKNOWN。
            } catch (_: Throwable) {
                // 忽略单条权限元数据读取失败，继续扫描其余权限。
            }
            val specialAccess = SpecialAccess.fromPermission(permission)
            val specialStatus = specialAccess?.let { SpecialAccessHelper.status(app, it) }
            val status = if (specialAccess != null && specialStatus != null &&
                specialStatus != SpecialAccessStatus.UNSUPPORTED
            ) {
                if (specialStatus == SpecialAccessStatus.GRANTED) {
                    PermissionStatus.GRANTED
                } else {
                    PermissionStatus.DENIED
                }
            } else {
                PermissionHelper.status(app, permission)
            }
            entries += ManifestPermissionEntry(
                permission = permission,
                status = status,
                protection = classifyProtection(permission, protectionLevel, specialAccess != null),
                protectionLevel = protectionLevel,
                group = group,
                label = label,
                specialAccess = specialAccess,
                specialAccessStatus = specialStatus
            )
        }
        return ManifestScanResult(entries, null)
    }

    @JvmStatic
    fun declaredPermissions(context: Context): List<String> {
        val app = context.applicationContext ?: context
        return try {
            loadDeclaredPermissions(app)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun protectionOf(context: Context, permission: String): PermissionProtection {
        val app = context.applicationContext ?: context
        val special = SpecialAccess.fromPermission(permission)
        if (special != null) return PermissionProtection.SPECIAL
        return try {
            val info = app.packageManager.getPermissionInfo(permission, 0)
            classifyProtection(permission, info.protectionLevel, hasSpecialAccess = false)
        } catch (_: Throwable) {
            PermissionProtection.UNKNOWN
        }
    }

    @Suppress("DEPRECATION")
    internal fun classifyProtection(
        permission: String,
        protectionLevel: Int,
        hasSpecialAccess: Boolean = SpecialAccess.fromPermission(permission) != null
    ): PermissionProtection {
        val special = SpecialAccess.fromPermission(permission)
        if (hasSpecialAccess || special != null) return PermissionProtection.SPECIAL
        if (protectionLevel < 0) return PermissionProtection.UNKNOWN
        val base = protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
        val flags = protectionLevel and PermissionInfo.PROTECTION_MASK_FLAGS
        return when (base) {
            PermissionInfo.PROTECTION_NORMAL -> PermissionProtection.NORMAL
            PermissionInfo.PROTECTION_DANGEROUS -> PermissionProtection.DANGEROUS
            PermissionInfo.PROTECTION_SIGNATURE,
            PermissionInfo.PROTECTION_SIGNATURE_OR_SYSTEM -> {
                if ((flags and PermissionInfo.PROTECTION_FLAG_PRIVILEGED) != 0) {
                    PermissionProtection.PRIVILEGED
                } else {
                    PermissionProtection.SIGNATURE
                }
            }
            PermissionInfo.PROTECTION_INTERNAL -> PermissionProtection.INTERNAL
            else -> PermissionProtection.UNKNOWN
        }
    }

    private fun loadDeclaredPermissions(context: Context): List<String> {
        val pm = context.packageManager
        val info: PackageInfo = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requested = info.requestedPermissions ?: return emptyList()
        return requested.asSequence()
            .filterNotNull()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }
}
