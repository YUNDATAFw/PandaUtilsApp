package cn.panda.utils.library.permission

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process

enum class AppOpMode {
    ALLOWED,
    IGNORED,
    ERRORED,
    FOREGROUND,
    DEFAULT,
    UNKNOWN
}

/** AppOps 细粒度操作定义；可以通过 [AppOps.custom] 传入任意原始 op 字符串。 */
data class AppOp(
    val id: String,
    val opString: String,
    val minApi: Int = 1
)

object AppOps {
    @JvmField val CAMERA = AppOp("camera", AppOpsManager.OPSTR_CAMERA)
    @JvmField val MICROPHONE = AppOp("microphone", AppOpsManager.OPSTR_RECORD_AUDIO)
    @JvmField val FINE_LOCATION = AppOp("fine_location", AppOpsManager.OPSTR_FINE_LOCATION)
    @JvmField val COARSE_LOCATION = AppOp("coarse_location", AppOpsManager.OPSTR_COARSE_LOCATION)
    @JvmField val READ_CONTACTS = AppOp("read_contacts", AppOpsManager.OPSTR_READ_CONTACTS)
    @JvmField val WRITE_CONTACTS = AppOp("write_contacts", AppOpsManager.OPSTR_WRITE_CONTACTS)
    @JvmField val READ_CALENDAR = AppOp("read_calendar", AppOpsManager.OPSTR_READ_CALENDAR)
    @JvmField val WRITE_CALENDAR = AppOp("write_calendar", AppOpsManager.OPSTR_WRITE_CALENDAR)
    @JvmField val CALL_PHONE = AppOp("call_phone", AppOpsManager.OPSTR_CALL_PHONE)
    @JvmField val READ_PHONE_STATE = AppOp("read_phone_state", AppOpsManager.OPSTR_READ_PHONE_STATE)
    @JvmField val READ_SMS = AppOp("read_sms", AppOpsManager.OPSTR_READ_SMS)
    @JvmField val READ_EXTERNAL_STORAGE =
        AppOp("read_external_storage", AppOpsManager.OPSTR_READ_EXTERNAL_STORAGE)
    @JvmField val WRITE_EXTERNAL_STORAGE =
        AppOp("write_external_storage", AppOpsManager.OPSTR_WRITE_EXTERNAL_STORAGE)
    @JvmField val SYSTEM_ALERT_WINDOW =
        AppOp("system_alert_window", AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW)
    @JvmField val GET_USAGE_STATS = AppOp("get_usage_stats", AppOpsManager.OPSTR_GET_USAGE_STATS)
    @JvmField val WRITE_SETTINGS = AppOp("write_settings", AppOpsManager.OPSTR_WRITE_SETTINGS)
    @JvmField val POST_NOTIFICATION =
        AppOp("post_notification", "android:post_notification", minApi = 33)

    @JvmStatic
    fun custom(id: String, opString: String, minApi: Int = 1): AppOp =
        AppOp(id, opString, minApi)
}

class AppOpResult(
    val op: AppOp,
    val mode: AppOpMode,
    val error: String? = null
) {
    val isSuccess: Boolean get() = error == null
    val isAllowed: Boolean get() = error == null && mode == AppOpMode.ALLOWED
}

/**
 * AppOps 细粒度权限查询（只查询，不修改 AppOps，不通过 Root 修改系统状态）。
 *
 * 低版本不存在对应 op、系统服务不可用、权限不足或查询抛异常时统一返回
 * `mode = UNKNOWN` 并在 `error` 中说明原因，不会崩溃。
 */
object AppOpsHelper {

    @JvmStatic
    fun check(context: Context, op: AppOp): AppOpResult =
        checkForPackage(context, op, context.packageName, Process.myUid())

    @JvmStatic
    fun checkRaw(context: Context, opString: String, minApi: Int = 1): AppOpResult =
        checkForPackage(
            context = context,
            op = AppOp(opString, opString, minApi),
            packageName = context.packageName,
            uid = Process.myUid()
        )

    @JvmStatic
    fun checkForPackage(
        context: Context,
        op: AppOp,
        packageName: String,
        uid: Int
    ): AppOpResult {
        if (Build.VERSION.SDK_INT < op.minApi) {
            return AppOpResult(
                op = op,
                mode = AppOpMode.UNKNOWN,
                error = "AppOp ${op.id} requires API ${op.minApi}, current API ${Build.VERSION.SDK_INT}"
            )
        }
        val app = context.applicationContext ?: context
        val appOps = try {
            app.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        } catch (t: Throwable) {
            null
        }
        if (appOps == null) {
            return AppOpResult(op, AppOpMode.UNKNOWN, "AppOpsManager 不可用")
        }
        return try {
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                appOps.unsafeCheckOpNoThrow(op.opString, uid, packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(op.opString, uid, packageName)
            }
            AppOpResult(op, mapMode(mode))
        } catch (t: Throwable) {
            AppOpResult(
                op = op,
                mode = AppOpMode.UNKNOWN,
                error = "${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    @JvmStatic
    fun openSettings(context: Context): SettingsJumpResult =
        SettingsNavigator.openAppDetails(context)

    internal fun mapMode(mode: Int): AppOpMode = when (mode) {
        AppOpsManager.MODE_ALLOWED -> AppOpMode.ALLOWED
        AppOpsManager.MODE_IGNORED -> AppOpMode.IGNORED
        AppOpsManager.MODE_ERRORED -> AppOpMode.ERRORED
        AppOpsManager.MODE_FOREGROUND -> AppOpMode.FOREGROUND
        AppOpsManager.MODE_DEFAULT -> AppOpMode.DEFAULT
        else -> AppOpMode.UNKNOWN
    }
}
