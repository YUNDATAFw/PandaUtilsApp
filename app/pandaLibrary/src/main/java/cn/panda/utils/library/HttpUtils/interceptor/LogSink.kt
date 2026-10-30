package cn.panda.utils.library.HttpUtils.interceptor

import android.util.Log

/**
 * `LogCat` 的日志出口（D8）。
 *
 * 之所以不直接用 `System.out`：
 * 1. Android 上 `System.out` 统一落到 `System.out` tag，无法按业务 tag 过滤；
 * 2. JVM 单元测试里 `android.util.Log` 是抛异常的 stub，必须可替换。
 *
 * 默认实现是 [AndroidLogSink]，单元测试注入内存实现即可。
 */
fun interface LogSink {
    fun log(level: LogCat.LogLevel, tag: String, message: String)
}

/** 默认实现：走 `android.util.Log`，logcat 里可按 tag 过滤。 */
class AndroidLogSink : LogSink {
    override fun log(level: LogCat.LogLevel, tag: String, message: String) {
        when (level) {
            LogCat.LogLevel.VERBOSE -> Log.v(tag, message)
            LogCat.LogLevel.DEBUG -> Log.d(tag, message)
            LogCat.LogLevel.INFO -> Log.i(tag, message)
            LogCat.LogLevel.WARN -> Log.w(tag, message)
            LogCat.LogLevel.ERROR -> Log.e(tag, message)
            LogCat.LogLevel.ASSERT -> Log.wtf(tag, message)
            LogCat.LogLevel.NONE -> Unit
        }
    }
}

/**
 * 全局默认 [LogSink] 的持有者。
 *
 * - 应用可在启动时替换为接入了自有日志框架的实现；
 * - 测试在 `@Before` 里换成内存实现，`@After` 调 [reset] 复原。
 */
object LogSinks {

    @Volatile
    var default: LogSink = AndroidLogSink()

    /** 恢复为 [AndroidLogSink]。 */
    fun reset() {
        default = AndroidLogSink()
    }
}
