@file:OptIn(ExperimentalRootAdminApi::class)

package cn.panda.utils.library.rootadmin.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootDetectorTest {

    @Test
    fun buildSuCandidatesAddsPathEntriesAndDedupes() {
        val candidates = RootDetector.buildSuCandidates(
            defaultPaths = listOf("/sbin/su", "/system/bin/su"),
            pathEnv = "/system/bin:/vendor/bin/:/sbin"
        )
        assertEquals("/sbin/su", candidates.first())
        assertTrue(candidates.contains("/system/bin/su"))
        assertTrue(candidates.contains("/vendor/bin/su"))
        assertTrue(candidates.contains("/sbin/su"))
        assertEquals(candidates.size, candidates.distinct().size)
        assertEquals("/su", candidates.last())
    }

    @Test
    fun findSuPathRequiresExistingAndExecutable() {
        val path = RootDetector.findSuPathInternal(
            paths = listOf("/sbin/su", "/system/xbin/su"),
            pathEnv = null,
            exists = { it == "/system/xbin/su" },
            executable = { it == "/system/xbin/su" }
        )
        assertEquals("/system/xbin/su", path)

        val none = RootDetector.findSuPathInternal(
            paths = listOf("/sbin/su"),
            pathEnv = null,
            exists = { it == "/sbin/su" },
            executable = { false }
        )
        assertNull(none)
    }

    @Test
    fun detectInternalIdentifiesManagerAndSu() {
        val su = "/system/bin/su"
        val magiskDir = "/data/adb/magisk"
        val result = RootDetector.detectInternal(
            suPaths = listOf("/sbin/su", su),
            pathEnv = null,
            exists = { it == su || it == magiskDir },
            executable = { it == su }
        )
        assertTrue(result.isAvailable)
        assertEquals(RootAvailability.AVAILABLE, result.availability)
        assertEquals(su, result.suPath)
        assertEquals(RootManagerType.MAGISK, result.manager)
        assertEquals(listOf(magiskDir), result.managerPaths)
        assertTrue(result.checkedPaths.contains(su))
    }

    @Test
    fun detectInternalReportsUnavailableWhenNoSu() {
        val result = RootDetector.detectInternal(
            suPaths = listOf("/sbin/su"),
            pathEnv = null,
            exists = { it == "/data/adb/ksu" },
            executable = { false }
        )
        assertEquals(RootAvailability.UNAVAILABLE, result.availability)
        assertNull(result.suPath)
        assertEquals(RootManagerType.KERNELSU, result.manager)
        assertFalse(result.isAvailable)
    }

    @Test
    fun detectInternalFallsBackToOtherManagerForUnknownSuLocation() {
        val su = "/custom/su"
        val result = RootDetector.detectInternal(
            suPaths = listOf(su),
            pathEnv = null,
            exists = { it == su },
            executable = { it == su }
        )
        assertEquals(RootAvailability.AVAILABLE, result.availability)
        assertEquals(RootManagerType.OTHER, result.manager)
    }

    @Test
    fun evaluateGrantGrantedWhenUidZero() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult("id", exitCode = 0, stdout = "uid=0(root) gid=0(root) groups=0(root)\n"),
            15_000L
        )
        assertEquals(RootGrantStatus.GRANTED, result.status)
        assertEquals(0, result.uid)
        assertTrue(result.isGranted)
        assertEquals(0, result.exitCode)
    }

    @Test
    fun evaluateGrantDeniedWhenUidNonZero() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult("id", exitCode = 0, stdout = "uid=10123(u0_a123) gid=10123(u0_a123)\n"),
            15_000L
        )
        assertEquals(RootGrantStatus.DENIED, result.status)
        assertEquals(10123, result.uid)
        assertFalse(result.isGranted)
    }

    @Test
    fun evaluateGrantTimeout() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult("id", exitCode = -1, timedOut = true, error = "执行超时（15000ms）"),
            15_000L
        )
        assertEquals(RootGrantStatus.TIMEOUT, result.status)
        assertFalse(result.isGranted)
        assertNull(result.exitCode)
    }

    @Test
    fun evaluateGrantUnavailableForMissingSu() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult(
                "id",
                exitCode = -1,
                error = "Cannot run program \"su\": error=2, No such file or directory"
            ),
            15_000L
        )
        assertEquals(RootGrantStatus.UNAVAILABLE, result.status)
    }

    @Test
    fun evaluateGrantDeniedForNonZeroExitWithPermissionError() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult("id", exitCode = 1, stderr = "Permission denied\n"),
            15_000L
        )
        assertEquals(RootGrantStatus.DENIED, result.status)
        assertEquals(1, result.exitCode)
    }

    @Test
    fun evaluateGrantUnavailableForInaccessibleSuMessage() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult("id", exitCode = 127, stderr = "su: inaccessible or not found\n"),
            15_000L
        )
        assertEquals(RootGrantStatus.UNAVAILABLE, result.status)
    }

    @Test
    fun evaluateGrantErrorWhenOutputUnparseable() {
        val result = RootDetector.evaluateGrantInternal(
            RootCommandResult("id", exitCode = 0, stdout = "something unexpected\n"),
            15_000L
        )
        assertEquals(RootGrantStatus.ERROR, result.status)
    }

    @Test
    fun defaultSuPathsContainCommonLocations() {
        assertTrue(RootDetector.DEFAULT_SU_PATHS.contains("/system/bin/su"))
        assertTrue(RootDetector.DEFAULT_SU_PATHS.contains("/system/xbin/su"))
        assertTrue(RootDetector.DEFAULT_SU_PATHS.contains("/data/adb/magisk/su"))
    }
}
