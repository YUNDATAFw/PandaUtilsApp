package cn.panda.utils.library.permission

import cn.panda.utils.library.permission.root.ExperimentalRootApi
import cn.panda.utils.library.permission.root.RootCheckStatus
import cn.panda.utils.library.permission.root.RootCommandOutput
import cn.panda.utils.library.permission.root.RootGrantResult
import cn.panda.utils.library.permission.root.RootGrantRunner
import cn.panda.utils.library.permission.root.RootGrantStatus
import cn.panda.utils.library.permission.root.RootHelper
import cn.panda.utils.library.permission.root.RootOutputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalRootApi::class)
class RootHelperTest {

    @Test
    fun buildCandidatesIncludesDefaultsPathAndSu() {
        val candidates = RootOutputParser.buildSuCandidates(
            listOf("/system/bin/su"),
            "/vendor/bin:/custom/bin:/system/bin"
        )
        assertEquals("/system/bin/su", candidates.first())
        assertTrue(candidates.contains("/vendor/bin/su"))
        assertTrue(candidates.contains("/custom/bin/su"))
        assertTrue(candidates.contains("/su"))
        assertEquals(candidates.size, candidates.distinct().size)
    }

    @Test
    fun findSuPathRequiresExistsAndExecutable() {
        val candidates = listOf("/a/su", "/b/su", "/c/su")
        val found = RootOutputParser.findSuPath(
            candidates = candidates,
            exists = { it == "/b/su" || it == "/c/su" },
            executable = { it == "/c/su" }
        )
        assertEquals("/c/su", found)
        assertNull(
            RootOutputParser.findSuPath(
                candidates = candidates,
                exists = { false },
                executable = { true }
            )
        )
    }

    @Test
    fun detectAvailabilityReportsFoundAndMissing() {
        val found = RootHelper.detectAvailabilityInternal(
            paths = listOf("/sbin/su", "/system/bin/su"),
            pathEnv = null,
            exists = { it == "/system/bin/su" },
            executable = { true }
        )
        assertEquals(RootCheckStatus.AVAILABLE, found.status)
        assertEquals("/system/bin/su", found.suPath)
        assertTrue(found.isAvailable)

        val missing = RootHelper.detectAvailabilityInternal(
            paths = listOf("/sbin/su"),
            pathEnv = "",
            exists = { false },
            executable = { true }
        )
        assertEquals(RootCheckStatus.UNAVAILABLE, missing.status)
        assertNull(missing.suPath)
        assertFalse(missing.isAvailable)
    }

    @Test
    fun evaluateGrantRecognizesSuccess() {
        assertEquals(
            RootGrantStatus.GRANTED,
            RootOutputParser.evaluateGrant(
                exitCode = 0,
                stdout = "uid=0(root) gid=0(root) groups=0(root)",
                stderr = "",
                timedOut = false,
                startError = null
            )
        )
    }

    @Test
    fun evaluateGrantHandlesDenialUnavailableTimeoutAndError() {
        assertEquals(
            RootGrantStatus.DENIED,
            RootOutputParser.evaluateGrant(
                exitCode = 1,
                stdout = "",
                stderr = "Permission denied",
                timedOut = false,
                startError = null
            )
        )
        assertEquals(
            RootGrantStatus.UNAVAILABLE,
            RootOutputParser.evaluateGrant(
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = false,
                startError = "Cannot run program \"su\": error=2, No such file or directory"
            )
        )
        assertEquals(
            RootGrantStatus.TIMEOUT,
            RootOutputParser.evaluateGrant(
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = true,
                startError = "Timed out"
            )
        )
        assertEquals(
            RootGrantStatus.ERROR,
            RootOutputParser.evaluateGrant(
                exitCode = 0,
                stdout = "unexpected output",
                stderr = "",
                timedOut = false,
                startError = null
            )
        )
    }

    @Test
    fun requestGrantWithFakeRunnerCoversBranches() {
        val granted = RootHelper.requestGrant(
            runner = RootGrantRunner {
                RootCommandOutput(0, "uid=0(root) gid=0(root)", "")
            },
            timeoutMs = 1000L
        )
        assertEquals(RootGrantStatus.GRANTED, granted.status)
        assertTrue(granted.isGranted)
        assertTrue(granted.output.contains("uid=0"))

        val denied = RootHelper.requestGrant(
            runner = RootGrantRunner {
                RootCommandOutput(1, "", "Permission denied")
            },
            timeoutMs = 1000L
        )
        assertEquals(RootGrantStatus.DENIED, denied.status)
        assertFalse(denied.isGranted)

        val timedOut = RootHelper.requestGrant(
            runner = RootGrantRunner {
                RootCommandOutput(-1, "", "", timedOut = true, error = "Timed out")
            },
            timeoutMs = 1000L
        )
        assertEquals(RootGrantStatus.TIMEOUT, timedOut.status)
        assertNull(timedOut.exitCode)

        val error = RootHelper.requestGrant(
            runner = RootGrantRunner {
                throw IllegalStateException("boom")
            },
            timeoutMs = 1000L
        )
        assertEquals(RootGrantStatus.ERROR, error.status)
        assertTrue(error.message.contains("boom"))
    }
}
