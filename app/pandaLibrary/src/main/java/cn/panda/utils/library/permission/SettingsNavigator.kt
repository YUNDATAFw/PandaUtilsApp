package cn.panda.utils.library.permission

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

enum class SettingsJumpStatus {
    OPENED,
    FAILED
}

enum class SettingsJumpError(val code: String) {
    NO_ACTIVITY("no_activity"),
    SECURITY("security"),
    INVALID("invalid"),
    ALL_FAILED("all_failed")
}

/** 系统设置页跳转结果；[usedFallback] 表示专用页面打不开后回退到了通用/应用详情页。 */
class SettingsJumpResult(
    val status: SettingsJumpStatus,
    val usedFallback: Boolean,
    val openedAction: String?,
    val error: SettingsJumpError?,
    val message: String,
    val attemptedActions: List<String>
) {
    val isSuccess: Boolean get() = status == SettingsJumpStatus.OPENED

    companion object {
        @JvmStatic
        fun opened(
            action: String,
            usedFallback: Boolean,
            attemptedActions: List<String>
        ): SettingsJumpResult = SettingsJumpResult(
            status = SettingsJumpStatus.OPENED,
            usedFallback = usedFallback,
            openedAction = action,
            error = null,
            message = if (usedFallback) "已回退打开系统设置页：$action" else "已打开系统设置页：$action",
            attemptedActions = attemptedActions
        )

        @JvmStatic
        fun failed(
            attemptedActions: List<String>,
            error: SettingsJumpError = SettingsJumpError.ALL_FAILED,
            message: String = "无法打开系统设置页，已尝试的页面均不可用"
        ): SettingsJumpResult = SettingsJumpResult(
            status = SettingsJumpStatus.FAILED,
            usedFallback = false,
            openedAction = null,
            error = error,
            message = message,
            attemptedActions = attemptedActions
        )
    }
}

/**
 * 设置页跳转的统一失败处理：按顺序尝试候选页面，全部失败时返回结构化失败结果，
 * 不向业务方抛出 ActivityNotFoundException / SecurityException。
 */
object SettingsNavigator {

    @JvmStatic
    fun openAppDetails(context: Context): SettingsJumpResult =
        openIntentCandidates(context, listOf(appDetailsIntent(context)))

    @JvmStatic
    fun openNotificationSettings(context: Context): SettingsJumpResult {
        val intents = ArrayList<Intent>()
        if (Build.VERSION.SDK_INT >= 26) {
            intents += Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        return openIntentCandidates(context, intents)
    }

    @JvmStatic
    fun openLocationSettings(context: Context): SettingsJumpResult =
        openIntentCandidates(context, listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))

    @JvmStatic
    fun openAction(context: Context, action: String): SettingsJumpResult =
        openIntentCandidates(context, listOf(Intent(action)))

    @JvmStatic
    fun open(context: Context, intents: List<Intent>): SettingsJumpResult =
        openIntentCandidates(context, intents)

    private fun openIntentCandidates(context: Context, primary: List<Intent>): SettingsJumpResult {
        val app = context.applicationContext ?: context
        val candidates = ArrayList<NavigatorCandidate>()
        for (intent in primary) {
            candidates += NavigatorCandidate(intent, isFallback = false)
        }
        val appDetailsAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        if (candidates.none { it.intent.action == appDetailsAction }) {
            candidates += NavigatorCandidate(appDetailsIntent(app), isFallback = true)
        }
        return openFirstAvailable(
            items = candidates,
            actionOf = { it.intent.action ?: "unknown" },
            fallbackOf = { it.isFallback },
            tryOpen = { candidate ->
                try {
                    val intent = candidate.intent
                    if (app !is Activity) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    app.startActivity(intent)
                    null
                } catch (_: ActivityNotFoundException) {
                    SettingsJumpError.NO_ACTIVITY
                } catch (_: SecurityException) {
                    SettingsJumpError.SECURITY
                } catch (_: RuntimeException) {
                    SettingsJumpError.INVALID
                }
            }
        )
    }

    private fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))

    private data class NavigatorCandidate(val intent: Intent, val isFallback: Boolean)
}

internal fun <T> openFirstAvailable(
    items: List<T>,
    actionOf: (T) -> String,
    fallbackOf: (T) -> Boolean,
    tryOpen: (T) -> SettingsJumpError?
): SettingsJumpResult {
    val attempted = ArrayList<String>()
    var lastError: SettingsJumpError? = null
    for (item in items) {
        val action = actionOf(item)
        attempted += action
        val error = tryOpen(item)
        if (error == null) {
            return SettingsJumpResult.opened(
                action = action,
                usedFallback = fallbackOf(item),
                attemptedActions = attempted.toList()
            )
        }
        lastError = error
    }
    return SettingsJumpResult.failed(
        attemptedActions = attempted.toList(),
        error = lastError ?: SettingsJumpError.ALL_FAILED
    )
}
