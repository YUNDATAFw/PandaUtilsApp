package cn.panda.utils.library.permission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionRequestEvaluatorTest {

    @Test
    fun normalizeTrimsDropsEmptyAndDeduplicates() {
        assertEquals(
            listOf("a", "b"),
            PermissionRequestValidator.normalize(listOf(" a ", "", "b", "a", "   "))
        )
        assertTrue(PermissionRequestValidator.normalize(emptyList()).isEmpty())
    }

    @Test
    fun evaluateAllGranted() {
        val result = evaluatePermissionRequest(
            requested = listOf("p1", "p2"),
            declared = setOf("p1", "p2"),
            runtime = setOf("p1", "p2"),
            rawResults = mapOf("p1" to true, "p2" to true),
            currentStatus = { PermissionStatus.DENIED }
        )
        assertTrue(result.isSuccess)
        assertTrue(result.allGranted)
        assertEquals(listOf("p1", "p2"), result.granted)
        assertTrue(result.denied.isEmpty())
        assertTrue(result.notDeclared.isEmpty())
        assertTrue(result.notRuntime.isEmpty())
    }

    @Test
    fun evaluatePartialDenialKeepsOrderAndStatuses() {
        val result = evaluatePermissionRequest(
            requested = listOf("p1", "p2", "p3"),
            declared = setOf("p1", "p2", "p3"),
            runtime = setOf("p1", "p2", "p3"),
            rawResults = mapOf("p1" to true, "p2" to false, "p3" to true),
            currentStatus = { PermissionStatus.DENIED }
        )
        assertTrue(result.isSuccess)
        assertFalse(result.allGranted)
        assertEquals(listOf("p1", "p3"), result.granted)
        assertEquals(listOf("p2"), result.denied)
        assertEquals(PermissionStatus.GRANTED, result.results["p1"])
        assertEquals(PermissionStatus.DENIED, result.results["p2"])
    }

    @Test
    fun evaluateSeparatesNotDeclaredAndNotRuntime() {
        val result = evaluatePermissionRequest(
            requested = listOf("declaredRuntime", "declaredNonRuntime", "undeclared"),
            declared = setOf("declaredRuntime", "declaredNonRuntime"),
            runtime = setOf("declaredRuntime"),
            rawResults = mapOf("declaredRuntime" to true, "declaredNonRuntime" to false),
            currentStatus = { PermissionStatus.GRANTED }
        )
        assertTrue(result.isSuccess)
        assertEquals(listOf("undeclared"), result.notDeclared)
        assertEquals(listOf("declaredNonRuntime"), result.notRuntime)
        assertFalse(result.results.containsKey("undeclared"))
        assertEquals(PermissionStatus.GRANTED, result.results["declaredNonRuntime"])
        assertEquals(listOf("declaredRuntime", "declaredNonRuntime"), result.granted)
        assertTrue(result.denied.isEmpty())
        assertFalse(result.allGranted)
    }

    @Test
    fun evaluatePropagatesError() {
        val result = evaluatePermissionRequest(
            requested = listOf("p1"),
            declared = setOf("p1"),
            runtime = emptySet(),
            rawResults = emptyMap(),
            currentStatus = { PermissionStatus.DENIED },
            error = PermissionRequestError.NOT_RUNTIME_PERMISSION,
            message = "not runtime"
        )
        assertFalse(result.isSuccess)
        assertEquals(PermissionRequestError.NOT_RUNTIME_PERMISSION, result.error)
        assertEquals("not runtime", result.message)
        assertFalse(result.allGranted)
        assertEquals(listOf("p1"), result.notRuntime)
    }

    @Test
    fun errorFactoryBuildsStructuredFailure() {
        val result = PermissionRequestResult.error(
            requested = listOf("p1"),
            error = PermissionRequestError.EMPTY_REQUEST,
            message = "empty"
        )
        assertFalse(result.isSuccess)
        assertEquals(PermissionRequestError.EMPTY_REQUEST, result.error)
        assertFalse(result.allGranted)
        assertTrue(result.granted.isEmpty())
        assertTrue(result.denied.isEmpty())
    }
}
