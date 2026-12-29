package cn.panda.utils.library.permission

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class ManifestPermissionScannerTest {

    @Test
    fun classifyProtectionHandlesBaseLevels() {
        assertEquals(
            PermissionProtection.DANGEROUS,
            ManifestPermissionScanner.classifyProtection("p", 1, hasSpecialAccess = false)
        )
        assertEquals(
            PermissionProtection.NORMAL,
            ManifestPermissionScanner.classifyProtection("p", 0, hasSpecialAccess = false)
        )
        assertEquals(
            PermissionProtection.SIGNATURE,
            ManifestPermissionScanner.classifyProtection("p", 2, hasSpecialAccess = false)
        )
        assertEquals(
            PermissionProtection.PRIVILEGED,
            ManifestPermissionScanner.classifyProtection("p", 2 or 16, hasSpecialAccess = false)
        )
        assertEquals(
            PermissionProtection.INTERNAL,
            ManifestPermissionScanner.classifyProtection("p", 4, hasSpecialAccess = false)
        )
        assertEquals(
            PermissionProtection.UNKNOWN,
            ManifestPermissionScanner.classifyProtection("p", -1, hasSpecialAccess = false)
        )
    }

    @Test
    fun classifyProtectionMarksKnownSpecialPermissions() {
        assertEquals(
            PermissionProtection.SPECIAL,
            ManifestPermissionScanner.classifyProtection(
                Manifest.permission.SYSTEM_ALERT_WINDOW,
                2
            )
        )
        assertEquals(
            PermissionProtection.SPECIAL,
            ManifestPermissionScanner.classifyProtection(
                Manifest.permission.WRITE_SECURE_SETTINGS,
                2,
                hasSpecialAccess = true
            )
        )
    }
}
