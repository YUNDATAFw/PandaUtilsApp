package cn.panda.utils.library.permission

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecialAccessTest {

    @Test
    fun fromPermissionMapsKnownPermissions() {
        assertEquals(SpecialAccess.OVERLAY, SpecialAccess.fromPermission(Manifest.permission.SYSTEM_ALERT_WINDOW))
        assertEquals(
            SpecialAccess.INSTALL_UNKNOWN_APPS,
            SpecialAccess.fromPermission(Manifest.permission.REQUEST_INSTALL_PACKAGES)
        )
        assertEquals(
            SpecialAccess.MANAGE_ALL_FILES,
            SpecialAccess.fromPermission(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
        )
        assertEquals(
            SpecialAccess.WRITE_SETTINGS,
            SpecialAccess.fromPermission(Manifest.permission.WRITE_SETTINGS)
        )
        assertEquals(
            SpecialAccess.EXACT_ALARM,
            SpecialAccess.fromPermission(Manifest.permission.SCHEDULE_EXACT_ALARM)
        )
        assertEquals(
            SpecialAccess.EXACT_ALARM,
            SpecialAccess.fromPermission(Manifest.permission.USE_EXACT_ALARM)
        )
        assertEquals(
            SpecialAccess.USAGE_ACCESS,
            SpecialAccess.fromPermission(Manifest.permission.PACKAGE_USAGE_STATS)
        )
        assertNull(SpecialAccess.fromPermission(Manifest.permission.CAMERA))
        assertNull(SpecialAccess.fromPermission(null))
    }

    @Test
    fun supportDependsOnApiLevel() {
        assertFalse(isSpecialAccessSupportedOn(SpecialAccess.INSTALL_UNKNOWN_APPS, 25))
        assertTrue(isSpecialAccessSupportedOn(SpecialAccess.INSTALL_UNKNOWN_APPS, 26))
        assertFalse(isSpecialAccessSupportedOn(SpecialAccess.MANAGE_ALL_FILES, 29))
        assertTrue(isSpecialAccessSupportedOn(SpecialAccess.MANAGE_ALL_FILES, 30))
        assertFalse(isSpecialAccessSupportedOn(SpecialAccess.EXACT_ALARM, 30))
        assertTrue(isSpecialAccessSupportedOn(SpecialAccess.EXACT_ALARM, 31))
        assertTrue(isSpecialAccessSupportedOn(SpecialAccess.OVERLAY, 24))
    }
}
