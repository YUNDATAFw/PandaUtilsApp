package cn.panda.utils.library.permission

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts

/** 权限申请结果回调（Kotlin lambda / Java 均可使用）。 */
fun interface PermissionResultCallback {
    fun onResult(result: PermissionRequestResult)
}

/**
 * 基于 `ActivityResultContracts.RequestMultiplePermissions` 的权限申请封装。
 *
 * 生命周期约束：必须在 Activity/Fragment 进入 STARTED 之前（通常在 `onCreate` 中）调用 [register]；
 * 若在过晚时机注册，[register] 不会崩溃，而是返回一个在 [request] 时给出 `LAUNCH_FAILED` 的实例。
 *
 * 失败处理约定：
 * - 空请求 -> 立即返回 `EMPTY_REQUEST`；
 * - 全部未在 Manifest 声明 -> 立即返回 `NOT_DECLARED`，不会拉起系统弹窗；
 * - 全部为普通/签名/系统权限而非运行时权限 -> 立即返回 `NOT_RUNTIME_PERMISSION`；
 * - 混合请求中非运行时权限不会送入系统弹窗，会出现在 `notRuntime` 并附带当前状态；
 * - 用户拒绝/部分授权 -> 正常回调，结果中区分 `granted` / `denied`。
 */
class PermissionRequester private constructor(
    private val context: Context,
    private val launcher: ActivityResultLauncher<Array<String>>?,
    private val callback: PermissionResultCallback,
    private val registerError: String?
) {
    private var pendingRequested: List<String>? = null
    private var pendingDeclared: Set<String> = emptySet()
    private var pendingRuntime: Set<String> = emptySet()
    private var pendingNotDeclared: List<String> = emptyList()

    /**
     * 发起权限申请。
     *
     * @return 若在拉起系统弹窗前就失败（参数/注册/启动异常），返回结构化失败结果；
     *         若成功拉起系统权限弹窗，返回 null，最终结果通过 [PermissionResultCallback] 回调。
     */
    fun request(permissions: Collection<String>): PermissionRequestResult? {
        val requested = PermissionRequestValidator.normalize(permissions)
        if (requested.isEmpty()) {
            return PermissionRequestResult.error(
                requested = emptyList(),
                error = PermissionRequestError.EMPTY_REQUEST,
                message = "权限列表为空"
            )
        }
        if (launcher == null) {
            return PermissionRequestResult.error(
                requested = requested,
                error = PermissionRequestError.LAUNCH_FAILED,
                message = registerError ?: "权限申请器尚未成功注册"
            )
        }
        if (pendingRequested != null) {
            return PermissionRequestResult.error(
                requested = requested,
                error = PermissionRequestError.LAUNCH_FAILED,
                message = "上一次权限申请尚未回调，请等待结果后再发起新的申请"
            )
        }

        val declaredSet = ManifestPermissionScanner.declaredPermissions(context).toSet()
        val declared = requested.filter { it in declaredSet }
        val notDeclared = requested.filter { it !in declaredSet }
        if (declared.isEmpty()) {
            return evaluatePermissionRequest(
                requested = requested,
                declared = emptySet(),
                runtime = emptySet(),
                rawResults = emptyMap(),
                currentStatus = { PermissionStatus.DENIED },
                error = PermissionRequestError.NOT_DECLARED,
                message = "请求的权限均未在 AndroidManifest.xml 中声明：${notDeclared.joinToString()}"
            )
        }
        val runtime = declared.filter { PermissionHelper.isRuntimePermission(context, it) }.toSet()
        val notRuntime = declared.filter { it !in runtime }
        if (runtime.isEmpty()) {
            return evaluatePermissionRequest(
                requested = requested,
                declared = declared.toSet(),
                runtime = emptySet(),
                rawResults = emptyMap(),
                currentStatus = { PermissionHelper.status(context, it) },
                error = PermissionRequestError.NOT_RUNTIME_PERMISSION,
                message = "请求的权限不是可直接申请的运行时权限：${notRuntime.joinToString()}"
            )
        }

        pendingRequested = requested
        pendingDeclared = declared.toSet()
        pendingRuntime = runtime
        pendingNotDeclared = notDeclared
        return try {
            launcher.launch(runtime.toTypedArray())
            null
        } catch (t: Throwable) {
            clearPending()
            PermissionRequestResult.error(
                requested = requested,
                error = PermissionRequestError.LAUNCH_FAILED,
                message = "拉起权限申请失败：${t.javaClass.simpleName}: ${t.message}",
                notDeclared = notDeclared,
                notRuntime = notRuntime
            )
        }
    }

    /** 取消当前待回调请求（结果不会再回调给业务方）。 */
    fun cancelPending() {
        clearPending()
    }

    private fun handleCallback(rawResults: Map<String, Boolean>) {
        val requested = pendingRequested ?: return
        val declared = pendingDeclared
        val runtime = pendingRuntime
        val notDeclared = pendingNotDeclared
        clearPending()
        val result = evaluatePermissionRequest(
            requested = requested,
            declared = declared,
            runtime = runtime,
            rawResults = rawResults,
            currentStatus = { PermissionHelper.status(context, it) },
            error = null,
            message = if (notDeclared.isEmpty()) {
                "权限申请已完成"
            } else {
                "权限申请已完成，以下权限未在 Manifest 声明：${notDeclared.joinToString()}"
            }
        )
        callback.onResult(result)
    }

    private fun clearPending() {
        pendingRequested = null
        pendingDeclared = emptySet()
        pendingRuntime = emptySet()
        pendingNotDeclared = emptyList()
    }

    companion object {
        @JvmStatic
        fun register(
            caller: ActivityResultCaller,
            context: Context,
            callback: PermissionResultCallback
        ): PermissionRequester {
            val appContext = context.applicationContext ?: context
            return try {
                var requester: PermissionRequester? = null
                val launcher = caller.registerForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { rawResults ->
                    requester?.handleCallback(rawResults)
                }
                requester = PermissionRequester(appContext, launcher, callback, null)
                requester
            } catch (t: Throwable) {
                PermissionRequester(
                    context = appContext,
                    launcher = null,
                    callback = callback,
                    registerError = "注册权限申请器失败（请在 onCreate/STARTED 之前注册）：${t.javaClass.simpleName}: ${t.message}"
                )
            }
        }

        /** Activity 场景的便捷重载。 */
        @JvmStatic
        fun register(
            activity: ComponentActivity,
            callback: PermissionResultCallback
        ): PermissionRequester = register(activity, activity, callback)
    }
}
