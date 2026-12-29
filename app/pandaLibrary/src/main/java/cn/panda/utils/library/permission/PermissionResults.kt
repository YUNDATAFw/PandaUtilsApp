package cn.panda.utils.library.permission

/** 权限申请在发起阶段可能出现的失败原因；用户拒绝属于正常回调，不在此列。 */
enum class PermissionRequestError(val code: String) {
    EMPTY_REQUEST("empty_request"),
    NOT_DECLARED("not_declared"),
    NOT_RUNTIME_PERMISSION("not_runtime_permission"),
    LAUNCH_FAILED("launch_failed")
}

/**
 * 一次权限申请的结果快照。
 *
 * - [results] 仅包含已在 Manifest 声明且本次参与状态判定的权限；
 * - 未在 Manifest 声明的权限放在 [notDeclared]，不会被当作普通拒绝；
 * - 已声明但不是运行时权限的权限放在 [notRuntime]，不会送入系统权限弹窗，
 *   其状态取当前 `checkSelfPermission` 结果；
 * - [error] 非空表示申请未能正常完成（空请求、全部未声明、全部非运行时权限、拉起失败等）。
 */
class PermissionRequestResult(
    val requested: List<String>,
    val results: Map<String, PermissionStatus>,
    val notDeclared: List<String>,
    val notRuntime: List<String>,
    val error: PermissionRequestError?,
    val message: String
) {
    val isSuccess: Boolean get() = error == null

    val granted: List<String> =
        requested.filter { !notDeclared.contains(it) && results[it] == PermissionStatus.GRANTED }

    val denied: List<String> =
        requested.filter { !notDeclared.contains(it) && results[it] == PermissionStatus.DENIED }

    val allGranted: Boolean
        get() = error == null &&
            requested.isNotEmpty() &&
            requested.all { results[it] == PermissionStatus.GRANTED }

    companion object {
        @JvmStatic
        fun error(
            requested: List<String>,
            error: PermissionRequestError,
            message: String,
            notDeclared: List<String> = emptyList(),
            notRuntime: List<String> = emptyList(),
            results: Map<String, PermissionStatus> = emptyMap()
        ): PermissionRequestResult = PermissionRequestResult(
            requested = requested,
            results = results,
            notDeclared = notDeclared,
            notRuntime = notRuntime,
            error = error,
            message = message
        )
    }
}

internal object PermissionRequestValidator {
    fun normalize(permissions: Collection<String>): List<String> =
        permissions.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
}

internal fun evaluatePermissionRequest(
    requested: List<String>,
    declared: Set<String>,
    runtime: Set<String>,
    rawResults: Map<String, Boolean>,
    currentStatus: (String) -> PermissionStatus,
    error: PermissionRequestError? = null,
    message: String = ""
): PermissionRequestResult {
    val notDeclared = requested.filter { it !in declared }
    val notRuntime = requested.filter { it in declared && it !in runtime }
    val results = LinkedHashMap<String, PermissionStatus>()
    for (permission in requested) {
        if (permission !in declared) continue
        val status = if (permission in runtime) {
            PermissionStatus.fromGranted(rawResults[permission] == true)
        } else {
            currentStatus(permission)
        }
        results[permission] = status
    }
    return PermissionRequestResult(
        requested = requested,
        results = results,
        notDeclared = notDeclared,
        notRuntime = notRuntime,
        error = error,
        message = message
    )
}
