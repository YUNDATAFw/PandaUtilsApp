package cn.panda.utils.library.BluetoothUtils.log

import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogSinks

/**
 * 蓝牙组件日志出口，复用本库 [LogSinks.default]。
 *
 * - 默认只记状态迁移与错误，不打印 payload；
 * - 日志中的蓝牙 MAC 地址会被脱敏（EPHEMERAL 身份下尤其必要）；
 * - 所有写日志操作都做异常兜底，绝不因日志失败影响蓝牙主流程或 JVM 单测。
 */
object BtLog {

    private const val TAG = "BluetoothUtils"
    private val MAC_REGEX = Regex("(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")
    private const val MAC_MASK = "**:**:**:**:**:**"

    @JvmStatic
    fun debug(message: String) = emit(LogCat.LogLevel.DEBUG, message)

    @JvmStatic
    fun info(message: String) = emit(LogCat.LogLevel.INFO, message)

    @JvmStatic
    fun warn(message: String, error: Throwable? = null) =
        emit(LogCat.LogLevel.WARN, format(message, error))

    @JvmStatic
    fun error(message: String, error: Throwable? = null) =
        emit(LogCat.LogLevel.ERROR, format(message, error))

    /** 脱敏蓝牙地址，便于日志上报与排障。 */
    @JvmStatic
    fun redact(message: String): String = message.replace(MAC_REGEX, MAC_MASK)

    private fun format(message: String, error: Throwable?): String =
        if (error == null) message else "$message | ${error::class.java.simpleName}: ${error.message}"

    private fun emit(level: LogCat.LogLevel, message: String) {
        try {
            LogSinks.default.log(level, TAG, redact(message))
        } catch (t: Throwable) {
            // 日志出口异常不得影响蓝牙流程；测试环境下 android.util.Log 为抛异常 stub。
        }
    }
}
