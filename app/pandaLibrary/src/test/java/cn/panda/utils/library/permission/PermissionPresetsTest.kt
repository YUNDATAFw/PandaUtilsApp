package cn.panda.utils.library.permission

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionPresetsTest {

    @Test
    fun notificationPresetDependsOnApi33() {
        assertTrue(PermissionPresets.notification(32).isEmpty())
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            PermissionPresets.notification(33)
        )
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            PermissionPresets.notification(35)
        )
    }

    @Test
    fun storageWritePresetStopsAtApi29() {
        assertEquals(
            listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            PermissionPresets.storageWrite(28)
        )
        assertTrue(PermissionPresets.storageWrite(29).isEmpty())
        assertTrue(PermissionPresets.storageWrite(35).isEmpty())
    }

    @Test
    fun mediaPresetsMapByApiLevel() {
        assertEquals(
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            PermissionPresets.mediaImages(32)
        )
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_IMAGES),
            PermissionPresets.mediaImages(33)
        )
        assertEquals(
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ),
            PermissionPresets.mediaImages(34)
        )
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_IMAGES),
            PermissionPresets.mediaImages(34, includePartial = false)
        )
        assertEquals(
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            ),
            PermissionPresets.mediaVisual(33)
        )
        assertEquals(
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ),
            PermissionPresets.mediaVisual(34)
        )
    }

    @Test
    fun audioAndStorageReadMapByApiLevel() {
        assertEquals(
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            PermissionPresets.mediaAudio(32)
        )
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_AUDIO),
            PermissionPresets.mediaAudio(33)
        )
        val storage33 = PermissionPresets.storageRead(33)
        assertTrue(storage33.contains(Manifest.permission.READ_MEDIA_IMAGES))
        assertTrue(storage33.contains(Manifest.permission.READ_MEDIA_VIDEO))
        assertTrue(storage33.contains(Manifest.permission.READ_MEDIA_AUDIO))
        assertFalse(storage33.contains(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        val storage34 = PermissionPresets.storageRead(34)
        assertTrue(storage34.contains(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    }

    @Test
    fun bluetoothPresetMatchesBtPermissionsRules() {
        assertEquals(
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            ),
            PermissionPresets.bluetooth(30)
        )
        assertEquals(
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ),
            PermissionPresets.bluetooth(31)
        )
    }

    @Test
    fun backgroundLocationAndActivityRecognitionStartAtApi29() {
        assertTrue(PermissionPresets.backgroundLocation(28).isEmpty())
        assertEquals(
            listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            PermissionPresets.backgroundLocation(29)
        )
        assertTrue(PermissionPresets.activityRecognition(28).isEmpty())
        assertEquals(
            listOf(Manifest.permission.ACTIVITY_RECOGNITION),
            PermissionPresets.activityRecognition(29)
        )
    }
}
