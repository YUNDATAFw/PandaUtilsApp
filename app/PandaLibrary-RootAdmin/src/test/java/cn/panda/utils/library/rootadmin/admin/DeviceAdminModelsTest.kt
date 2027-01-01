package cn.panda.utils.library.rootadmin.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DeviceAdminModelsTest {

    @Test
    fun passwordPolicyValidatesNonNegativeValues() {
        val policy = DevicePasswordPolicy(
            quality = PasswordQuality.ALPHANUMERIC,
            minLength = 6,
            minLetters = 1,
            minUpperCase = 1,
            minLowerCase = 1,
            minNumeric = 1,
            minSymbols = 0,
            minNonLetter = 0,
            maxFailedAttemptsForWipe = 5,
            maxTimeToLockMs = 30_000L
        )
        assertEquals(policy, policy.validate())
        DevicePasswordPolicy().validate()

        assertInvalid { DevicePasswordPolicy(minLength = -1).validate() }
        assertInvalid { DevicePasswordPolicy(minLetters = -1).validate() }
        assertInvalid { DevicePasswordPolicy(minUpperCase = -1).validate() }
        assertInvalid { DevicePasswordPolicy(minLowerCase = -1).validate() }
        assertInvalid { DevicePasswordPolicy(minNumeric = -1).validate() }
        assertInvalid { DevicePasswordPolicy(minSymbols = -1).validate() }
        assertInvalid { DevicePasswordPolicy(minNonLetter = -1).validate() }
        assertInvalid { DevicePasswordPolicy(maxFailedAttemptsForWipe = -1).validate() }
        assertInvalid { DevicePasswordPolicy(maxTimeToLockMs = -1L).validate() }
    }

    @Test
    fun permissionGrantStateMapsDpmValues() {
        for (state in PermissionGrantState.entries) {
            assertEquals(state, PermissionGrantState.fromDpmValue(state.dpmValue))
        }
        assertNull(PermissionGrantState.fromDpmValue(-12345))
    }

    @Test
    fun modelEnumsAndConstantsExposeExpectedValues() {
        assertEquals(PasswordQuality.entries.size, PasswordQuality.entries.map { it.dpmValue }.distinct().size)
        assertEquals(3, PermissionPolicy.entries.size)
        assertTrue(KeyguardDisableFlags.ALL != 0)
        assertNotNull(UserRestrictions.COMMON)
        assertTrue(UserRestrictions.COMMON.contains(UserRestrictions.DISALLOW_CAMERA))
        assertTrue(UserRestrictions.COMMON.distinct().size == UserRestrictions.COMMON.size)
        assertEquals(0, LockTaskFeatures.NONE)
        assertEquals(0, WipeFlags.NONE)
    }

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            fail("应抛出 IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
