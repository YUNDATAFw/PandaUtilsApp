package cn.panda.utils.library.permission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigatorTest {

    private data class Candidate(val action: String, val fallback: Boolean)

    @Test
    fun opensPrimaryWhenAvailable() {
        val result = openFirstAvailable(
            items = listOf(
                Candidate("primary", false),
                Candidate("fallback", true)
            ),
            actionOf = { it.action },
            fallbackOf = { it.fallback },
            tryOpen = { if (it.action == "primary") null else SettingsJumpError.NO_ACTIVITY }
        )
        assertTrue(result.isSuccess)
        assertFalse(result.usedFallback)
        assertEquals("primary", result.openedAction)
        assertEquals(listOf("primary"), result.attemptedActions)
        assertNull(result.error)
    }

    @Test
    fun fallsBackWhenPrimaryFailsAndReportsAttempts() {
        val result = openFirstAvailable(
            items = listOf(
                Candidate("primary", false),
                Candidate("fallback", true)
            ),
            actionOf = { it.action },
            fallbackOf = { it.fallback },
            tryOpen = { if (it.action == "primary") SettingsJumpError.NO_ACTIVITY else null }
        )
        assertTrue(result.isSuccess)
        assertTrue(result.usedFallback)
        assertEquals("fallback", result.openedAction)
        assertEquals(listOf("primary", "fallback"), result.attemptedActions)
        assertTrue(result.message.contains("回退"))
    }

    @Test
    fun triesAllCandidatesAndReturnsLastError() {
        val result = openFirstAvailable(
            items = listOf(
                Candidate("primary", false),
                Candidate("secondary", false),
                Candidate("fallback", true)
            ),
            actionOf = { it.action },
            fallbackOf = { it.fallback },
            tryOpen = {
                when (it.action) {
                    "primary" -> SettingsJumpError.NO_ACTIVITY
                    "secondary" -> SettingsJumpError.INVALID
                    else -> SettingsJumpError.SECURITY
                }
            }
        )
        assertFalse(result.isSuccess)
        assertEquals(SettingsJumpStatus.FAILED, result.status)
        assertEquals(SettingsJumpError.SECURITY, result.error)
        assertEquals(listOf("primary", "secondary", "fallback"), result.attemptedActions)
        assertNull(result.openedAction)
    }

    @Test
    fun emptyCandidateListFailsWithFallbackError() {
        val result = openFirstAvailable<String>(
            items = emptyList(),
            actionOf = { it },
            fallbackOf = { false },
            tryOpen = { null }
        )
        assertFalse(result.isSuccess)
        assertEquals(SettingsJumpError.ALL_FAILED, result.error)
        assertTrue(result.attemptedActions.isEmpty())
    }
}
