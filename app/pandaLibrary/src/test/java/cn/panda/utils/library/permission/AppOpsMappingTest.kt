package cn.panda.utils.library.permission

import org.junit.Assert.assertEquals
import org.junit.Test

class AppOpsMappingTest {

    @Test
    fun mapsAllKnownModes() {
        assertEquals(AppOpMode.ALLOWED, AppOpsHelper.mapMode(0))
        assertEquals(AppOpMode.IGNORED, AppOpsHelper.mapMode(1))
        assertEquals(AppOpMode.ERRORED, AppOpsHelper.mapMode(2))
        assertEquals(AppOpMode.DEFAULT, AppOpsHelper.mapMode(3))
        assertEquals(AppOpMode.FOREGROUND, AppOpsHelper.mapMode(4))
    }

    @Test
    fun mapsUnknownModeSafely() {
        assertEquals(AppOpMode.UNKNOWN, AppOpsHelper.mapMode(-1))
        assertEquals(AppOpMode.UNKNOWN, AppOpsHelper.mapMode(99))
    }

    @Test
    fun customAppOpKeepsDefinition() {
        val op = AppOps.custom("custom", "android:custom_op", minApi = 30)
        assertEquals("custom", op.id)
        assertEquals("android:custom_op", op.opString)
        assertEquals(30, op.minApi)
    }
}
