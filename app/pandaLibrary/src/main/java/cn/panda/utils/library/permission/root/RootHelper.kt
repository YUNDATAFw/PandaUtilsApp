package cn.panda.utils.library.permission.root

import android.os.Looper
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * 实验性 Root 能力（强制 [ExperimentalRootApi] OptIn）。
 *
 * 仅提供两项能力：
 * 1. [detectAvailability]：检查常见 `su` 路径与 PATH，不主动触发 Root 授权弹窗；
 * 2. [requestGrant]：后台执行 `su -c id` 请求授权并解析结果。
 *
 * 不提供通用 Root Shell，不通过 Root 执行 `pm grant` / `appops` / `settings` 等修改命令。
 * 注意：尚未经过真机 Root 环境验证，当前仅通过假执行器完成单元测试分支覆盖。
 */
@ExperimentalRootApi
object RootHelper {

    @JvmField
    val DEFAULT_SU_PATHS: List<String> = listOf(
        "/sbin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/system/sbin/su",
        "/vendor/bin/su",
        "/su/bin/su",
        "/data/local/bin/su",
        "/data/local/xbin/su",
        "/magisk/.core/bin/su"
    )

    @JvmStatic
    fun detectAvailability(): RootCheckResult {
        if (isMainThread()) {
            return RootCheckResult(
                status = RootCheckStatus.ERROR,
                suPath = null,
                checkedPaths = emptyList(),
                message = "Root 可用性检测不能在主线程执行，请切换到后台线程"
            )
        }
        return try {
            detectAvailabilityInternal(
                paths = DEFAULT_SU_PATHS,
                pathEnv = System.getenv("PATH"),
                exists = { File(it).exists() },
                executable = { File(it).canExecute() }
            )
        } catch (t: Throwable) {
            RootCheckResult(
                status = RootCheckStatus.ERROR,
                suPath = null,
                checkedPaths = emptyList(),
                message = "Root 可用性检测异常：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    @JvmStatic
    @JvmOverloads
    fun requestGrant(timeoutMs: Long = 15_000L): RootGrantResult =
        requestGrant(ProcessRootGrantRunner(), timeoutMs)

    /** 可注入执行器的重载，便于单元测试覆盖授权/拒绝/超时/失败分支。 */
    @JvmStatic
    @JvmOverloads
    fun requestGrant(runner: RootGrantRunner, timeoutMs: Long = 15_000L): RootGrantResult {
        if (isMainThread()) {
            return RootGrantResult(
                status = RootGrantStatus.ERROR,
                message = "Root 授权请求不能在主线程执行，请切换到后台线程",
                output = "",
                exitCode = null,
                elapsedMs = 0L
            )
        }
        val safeTimeout = timeoutMs.coerceAtLeast(1L)
        val startedAt = System.currentTimeMillis()
        return try {
            val output = runner.runSuId(safeTimeout)
            val status = RootOutputParser.evaluateGrant(
                exitCode = output.exitCode,
                stdout = output.stdout,
                stderr = output.stderr,
                timedOut = output.timedOut,
                startError = output.error
            )
            val combined = buildList {
                if (output.stdout.isNotBlank()) add(output.stdout.trim())
                if (output.stderr.isNotBlank()) add(output.stderr.trim())
            }.joinToString("\n")
            RootGrantResult(
                status = status,
                message = RootOutputParser.messageFor(status, output),
                output = combined,
                exitCode = output.exitCode.takeIf { !output.timedOut && output.error == null },
                elapsedMs = System.currentTimeMillis() - startedAt
            )
        } catch (t: Throwable) {
            RootGrantResult(
                status = RootGrantStatus.ERROR,
                message = "Root 授权请求异常：${t.javaClass.simpleName}: ${t.message}",
                output = "",
                exitCode = null,
                elapsedMs = System.currentTimeMillis() - startedAt
            )
        }
    }

    internal fun detectAvailabilityInternal(
        paths: List<String>,
        pathEnv: String?,
        exists: (String) -> Boolean,
        executable: (String) -> Boolean
    ): RootCheckResult {
        val candidates = RootOutputParser.buildSuCandidates(paths, pathEnv)
        val found = RootOutputParser.findSuPath(candidates, exists, executable)
        return if (found != null) {
            RootCheckResult(
                status = RootCheckStatus.AVAILABLE,
                suPath = found,
                checkedPaths = candidates,
                message = "检测到 su 可执行文件：$found（未请求授权）"
            )
        } else {
            RootCheckResult(
                status = RootCheckStatus.UNAVAILABLE,
                suPath = null,
                checkedPaths = candidates,
                message = "未发现可用的 su 可执行文件"
            )
        }
    }

    private fun isMainThread(): Boolean = runCatching {
        val main = Looper.getMainLooper() ?: return@runCatching false
        Looper.myLooper() == main
    }.getOrDefault(false)
}

internal object RootOutputParser {

    fun buildSuCandidates(defaultPaths: List<String>, pathEnv: String?): List<String> {
        val candidates = LinkedHashSet<String>()
        candidates.addAll(defaultPaths)
        if (!pathEnv.isNullOrBlank()) {
            // Android 的 PATH 分隔符固定为 ':'（不依赖运行单元测试的桌面系统 File.pathSeparator）。
            for (dir in pathEnv.split(':')) {
                val trimmed = dir.trim()
                if (trimmed.isNotEmpty()) {
                    candidates.add(if (trimmed.endsWith('/')) "${trimmed}su" else "$trimmed/su")
                }
            }
        }
        candidates.add("/su")
        return candidates.toList()
    }

    fun findSuPath(
        candidates: List<String>,
        exists: (String) -> Boolean,
        executable: (String) -> Boolean
    ): String? {
        for (path in candidates) {
            try {
                if (exists(path) && executable(path)) return path
            } catch (_: Throwable) {
                // 忽略单条路径检查异常，继续尝试其余路径。
            }
        }
        return null
    }

    fun evaluateGrant(
        exitCode: Int?,
        stdout: String,
        stderr: String,
        timedOut: Boolean,
        startError: String?
    ): RootGrantStatus {
        if (timedOut) return RootGrantStatus.TIMEOUT
        if (startError != null) {
            val lower = startError.lowercase()
            return when {
                lower.contains("no such file") ||
                    lower.contains("cannot run program") ||
                    lower.contains("not found") ||
                    lower.contains("enoent") -> RootGrantStatus.UNAVAILABLE
                else -> RootGrantStatus.ERROR
            }
        }
        val combined = "$stdout\n$stderr"
        val lower = combined.lowercase()
        val uidMatch = Regex("""\buid=(\d+)""").find(combined)
        if (uidMatch != null && uidMatch.groupValues[1] == "0") {
            return RootGrantStatus.GRANTED
        }
        if (lower.contains("not found") ||
            lower.contains("inaccessible") ||
            lower.contains("no such file")
        ) {
            return RootGrantStatus.UNAVAILABLE
        }
        if (exitCode == null) return RootGrantStatus.ERROR
        if (exitCode == 0) {
            return if (uidMatch != null) RootGrantStatus.DENIED else RootGrantStatus.ERROR
        }
        return RootGrantStatus.DENIED
    }

    fun messageFor(status: RootGrantStatus, output: RootCommandOutput): String = when (status) {
        RootGrantStatus.GRANTED -> "已获得 Root 授权（uid=0）"
        RootGrantStatus.DENIED -> "Root 授权被拒绝（su 存在但未授予当前应用）"
        RootGrantStatus.UNAVAILABLE -> "设备没有可用的 su（或执行器找不到 su）"
        RootGrantStatus.TIMEOUT -> "Root 授权请求超时"
        RootGrantStatus.ERROR -> "Root 授权请求失败：${output.error ?: "未识别的输出"}"
    }
}

internal class ProcessRootGrantRunner : RootGrantRunner {

    override fun runSuId(timeoutMs: Long): RootCommandOutput {
        var process: Process? = null
        return try {
            val started = ProcessBuilder("su", "-c", "id")
                .redirectErrorStream(false)
                .start()
            process = started
            val stdoutRef = AtomicReference("")
            val stderrRef = AtomicReference("")
            val outThread = Thread {
                stdoutRef.set(readStreamSafely(started.inputStream.bufferedReader()))
            }.apply {
                isDaemon = true
                name = "panda-root-stdout"
                start()
            }
            val errThread = Thread {
                stderrRef.set(readStreamSafely(started.errorStream.bufferedReader()))
            }.apply {
                isDaemon = true
                name = "panda-root-stderr"
                start()
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            var exitCode: Int? = null
            while (System.currentTimeMillis() < deadline) {
                try {
                    exitCode = started.exitValue()
                    break
                } catch (_: IllegalThreadStateException) {
                    try {
                        Thread.sleep(25L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        runCatching { started.destroyForcibly() }
                        return RootCommandOutput(-1, stdoutRef.get(), stderrRef.get(), false, "Interrupted")
                    }
                }
            }
            if (exitCode == null) {
                runCatching { started.destroyForcibly() }
                runCatching { started.inputStream.close() }
                runCatching { started.errorStream.close() }
                runCatching { started.outputStream.close() }
                runCatching { outThread.join(300L) }
                runCatching { errThread.join(300L) }
                return RootCommandOutput(
                    exitCode = -1,
                    stdout = stdoutRef.get(),
                    stderr = stderrRef.get(),
                    timedOut = true,
                    error = "Timed out after ${timeoutMs}ms"
                )
            }
            runCatching { outThread.join(500L) }
            runCatching { errThread.join(500L) }
            RootCommandOutput(exitCode, stdoutRef.get(), stderrRef.get())
        } catch (t: Throwable) {
            runCatching { process?.destroyForcibly() }
            RootCommandOutput(
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = false,
                error = "${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    private fun readStreamSafely(reader: java.io.BufferedReader): String = try {
        reader.use { it.readText() }
    } catch (_: Throwable) {
        ""
    }
}
