package cn.panda.utils.library.rootadmin.root

import android.os.Build
import cn.panda.utils.library.rootadmin.root.internal.Ids
import cn.panda.utils.library.rootadmin.root.internal.ShellQuote
import cn.panda.utils.library.rootadmin.root.internal.ThreadChecks
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 持久化 Root Shell 启动器抽象，测试时可注入假进程。 */
internal fun interface ShellLauncher {
    fun launch(suPath: String): Process
}

internal object ProcessCompat {
    fun isAlive(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    } catch (_: Throwable) {
        false
    }

    fun forceDestroy(process: Process) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                process.destroyForcibly()
            } else {
                process.destroy()
            }
        } catch (_: Throwable) {
            try {
                process.destroy()
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    fun waitForExit(process: Process, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(1L)
        while (true) {
            try {
                process.exitValue()
                return true
            } catch (_: IllegalThreadStateException) {
                if (System.currentTimeMillis() >= deadline) return false
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            } catch (_: Throwable) {
                return true
            }
        }
    }
}

/** 生成并解析持久化 Root Shell 的协议文本。 */
internal object RootProtocol {
    fun buildWrappedScript(command: String, token: String, outPath: String, errPath: String): String {
        val qOut = ShellQuote.quote(outPath)
        val qErr = ShellQuote.quote(errPath)
        return buildString {
            append("{\n")
            append(command)
            append("\n} >").append(qOut).append(" 2>").append(qErr).append('\n')
            append("__panda_rc=\$?\n")
            append("printf '\\n__PANDA_DONE_").append(token).append("__ %s\\n' \"\$__panda_rc\"\n")
            append("cat ").append(qOut).append('\n')
            append("printf '\\n__PANDA_OUT_").append(token).append("__\\n'\n")
            append("cat ").append(qErr).append('\n')
            append("printf '\\n__PANDA_ERR_").append(token).append("__\\n'\n")
            append("rm -f ").append(qOut).append(' ').append(qErr).append('\n')
        }
    }
}

/**
 * Root 命令执行器：同时提供持久化 su Shell 与一次性 `su -c` 两种模型。
 *
 * - 持久化模式：懒启动 `su` 进程并复用，所有命令串行执行；命令输出先写入
 *   `/data/local/tmp` 临时文件，再通过带 token 的标记协议回传 stdout / stderr / exitCode。
 * - 一次性模式：[executeOnce] / [oneShot] 每条命令单独启动 `su -c`，实现简单但延迟更高。
 *
 * 注意：所有命令均只在后台线程执行；在主线程调用会直接返回错误结果。
 */
@ExperimentalRootAdminApi
class RootShell internal constructor(
    private val options: RootShellOptions,
    private val launcher: ShellLauncher
) : Closeable, RootCommandExecutor {

    @JvmOverloads
    constructor(options: RootShellOptions = RootShellOptions()) : this(
        options,
        ShellLauncher { suPath -> ProcessBuilder(suPath).start() }
    )

    private val lock = Any()
    private var session: ShellSession? = null

    @Volatile
    private var closed: Boolean = false

    val defaultTimeoutMs: Long get() = options.defaultTimeoutMs
    val maxOutputBytes: Int get() = options.maxOutputBytes
    val suPathOption: String? get() = options.suPath

    val isRunning: Boolean
        get() = synchronized(lock) { session?.isAlive() == true }

    override fun execute(command: String, timeoutMs: Long): RootCommandResult =
        executeInternal(command, timeoutMs)

    /** 使用默认超时执行命令。 */
    fun execute(command: String): RootCommandResult =
        executeInternal(command, options.defaultTimeoutMs)

    private fun executeInternal(command: String, timeoutMs: Long): RootCommandResult {
        val startedAt = System.currentTimeMillis()
        if (command.isBlank()) {
            return RootCommandResult(
                command = command,
                exitCode = -1,
                error = "命令不能为空",
                durationMs = System.currentTimeMillis() - startedAt
            )
        }
        if (options.rejectMainThread && ThreadChecks.isMainThread()) {
            return RootCommandResult(
                command = command,
                exitCode = -1,
                error = "Root 命令不能在主线程执行，请切换到后台线程",
                durationMs = System.currentTimeMillis() - startedAt
            )
        }
        if (closed) {
            return RootCommandResult(
                command = command,
                exitCode = -1,
                error = "RootShell 已关闭",
                durationMs = System.currentTimeMillis() - startedAt
            )
        }
        val safeTimeout = timeoutMs.coerceAtLeast(1L)
        synchronized(lock) {
            if (closed) {
                return RootCommandResult(
                    command = command,
                    exitCode = -1,
                    error = "RootShell 已关闭",
                    durationMs = System.currentTimeMillis() - startedAt
                )
            }
            var current = session
            if (current == null || !current.isAlive()) {
                current?.closeQuietly()
                current = try {
                    val su = options.suPath?.takeIf { it.isNotBlank() }
                        ?: RootDetector.findSuPathInternal()
                        ?: "su"
                    ShellSession(launcher.launch(su), options.maxOutputBytes)
                } catch (t: Throwable) {
                    session = null
                    return RootCommandResult(
                        command = command,
                        exitCode = -1,
                        error = "启动 su 进程失败：${t.javaClass.simpleName}: ${t.message}",
                        durationMs = System.currentTimeMillis() - startedAt
                    )
                }
                session = current
            }
            val active = current
            return try {
                active.execute(command, safeTimeout)
            } catch (e: ShellProtocolException) {
                active.closeQuietly()
                session = null
                RootCommandResult(
                    command = command,
                    exitCode = -1,
                    stdout = e.partialStdout.takeIf { it.isNotEmpty() } ?: "",
                    stderr = e.stderrDetail.takeIf { it.isNotEmpty() } ?: "",
                    timedOut = e is ShellTimeoutException,
                    error = e.userMessage,
                    durationMs = System.currentTimeMillis() - startedAt
                )
            } catch (t: Throwable) {
                active.closeQuietly()
                session = null
                RootCommandResult(
                    command = command,
                    exitCode = -1,
                    error = "Root 命令执行异常：${t.javaClass.simpleName}: ${t.message}",
                    durationMs = System.currentTimeMillis() - startedAt
                )
            }
        }
    }

    /** 使用一次性 `su -c` 执行单条命令，不影响当前持久化会话。 */
    @JvmOverloads
    fun executeOnce(command: String, timeoutMs: Long = options.defaultTimeoutMs): RootCommandResult =
        oneShot(
            command = command,
            timeoutMs = timeoutMs,
            suPath = options.suPath ?: RootDetector.findSuPathInternal() ?: "su",
            maxOutputBytes = options.maxOutputBytes,
            rejectMainThread = options.rejectMainThread
        )

    override fun close() {
        synchronized(lock) {
            closed = true
            session?.closeQuietly()
            session = null
        }
    }

    companion object {
        /** 一次性执行 `su -c command`，适合不需要复用会话的场景。 */
        @JvmStatic
        @JvmOverloads
        fun oneShot(
            command: String,
            timeoutMs: Long = 15_000L,
            suPath: String? = null,
            maxOutputBytes: Int = 1024 * 1024,
            rejectMainThread: Boolean = true
        ): RootCommandResult {
            val startedAt = System.currentTimeMillis()
            if (command.isBlank()) {
                return RootCommandResult(command, exitCode = -1, error = "命令不能为空")
            }
            if (rejectMainThread && ThreadChecks.isMainThread()) {
                return RootCommandResult(
                    command,
                    exitCode = -1,
                    error = "Root 命令不能在主线程执行，请切换到后台线程"
                )
            }
            val safeTimeout = timeoutMs.coerceAtLeast(1L)
            val resolvedSu = suPath?.takeIf { it.isNotBlank() }
                ?: RootDetector.findSuPathInternal()
                ?: "su"
            var process: Process? = null
            return try {
                val started = ProcessBuilder(resolvedSu, "-c", command).start()
                process = started
                val outReader = BoundedStreamReader(started.inputStream, maxOutputBytes)
                val errReader = BoundedStreamReader(started.errorStream, maxOutputBytes)
                val outThread = Thread({ outReader.run() }, "panda-root-oneshot-stdout").apply {
                    isDaemon = true
                    start()
                }
                val errThread = Thread({ errReader.run() }, "panda-root-oneshot-stderr").apply {
                    isDaemon = true
                    start()
                }
                val exited = ProcessCompat.waitForExit(started, safeTimeout)
                if (!exited) {
                    ProcessCompat.forceDestroy(started)
                    runCatching { started.inputStream.close() }
                    runCatching { started.errorStream.close() }
                    runCatching { started.outputStream.close() }
                    joinQuietly(outThread, 300L)
                    joinQuietly(errThread, 300L)
                    RootCommandResult(
                        command = command,
                        exitCode = -1,
                        stdout = outReader.text(),
                        stderr = errReader.text(),
                        timedOut = true,
                        error = "执行超时（${safeTimeout}ms）",
                        durationMs = System.currentTimeMillis() - startedAt
                    )
                } else {
                    joinQuietly(outThread, 800L)
                    joinQuietly(errThread, 800L)
                    val overflow = outReader.overflow || errReader.overflow
                    RootCommandResult(
                        command = command,
                        exitCode = started.exitValue(),
                        stdout = outReader.text(),
                        stderr = errReader.text(),
                        error = if (overflow) "命令输出超过上限（${maxOutputBytes} 字符）" else null,
                        durationMs = System.currentTimeMillis() - startedAt
                    )
                }
            } catch (t: Throwable) {
                process?.let { ProcessCompat.forceDestroy(it) }
                RootCommandResult(
                    command = command,
                    exitCode = -1,
                    stderr = "",
                    error = "${t.javaClass.simpleName}: ${t.message}",
                    durationMs = System.currentTimeMillis() - startedAt
                )
            }
        }

        private fun joinQuietly(thread: Thread, millis: Long) {
            try {
                thread.join(millis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}

private class BoundedStreamReader(
    private val input: InputStream,
    private val maxChars: Int
) {
    private val builder = StringBuilder()
    @Volatile
    var overflow: Boolean = false
        private set

    fun run() {
        try {
            InputStreamReader(input, Charsets.UTF_8).use { reader ->
                val buffer = CharArray(2048)
                while (true) {
                    val n = try {
                        reader.read(buffer)
                    } catch (_: Throwable) {
                        -1
                    }
                    if (n < 0) break
                    if (n == 0) continue
                    synchronized(builder) {
                        val allowed = (maxChars - builder.length).coerceAtLeast(0)
                        if (allowed > 0) {
                            builder.append(buffer, 0, minOf(n, allowed))
                        }
                        if (n > allowed) overflow = true
                    }
                }
            }
        } catch (_: Throwable) {
            // ignore
        }
    }

    fun text(): String = synchronized(builder) { builder.toString() }
}

private sealed class ShellProtocolException(
    message: String,
    val partialStdout: String = ""
) : Exception(message) {
    open val stderrDetail: String = ""
    open val userMessage: String = message
}

private class ShellTimeoutException(
    partial: String,
    private val detail: String,
    private val timeoutMs: Long
) : ShellProtocolException("timeout", partial) {
    override val stderrDetail: String get() = detail
    override val userMessage: String get() = "执行超时（${timeoutMs}ms）"
}

private class ShellClosedException(
    message: String,
    private val detail: String
) : ShellProtocolException(message) {
    override val stderrDetail: String get() = detail
    override val userMessage: String get() = "su 进程已退出或无响应：$message"
}

private class OutputLimitException(
    private val limit: Int,
    partial: String
) : ShellProtocolException("output_limit", partial) {
    override val userMessage: String get() = "命令输出超过上限（${limit} 字符）"
}

/** 持久化 su 会话。所有访问由外层 RootShell 的锁串行化。 */
private class ShellSession(
    private val process: Process,
    private val maxOutputBytes: Int
) {
    private sealed class Chunk {
        class Text(val text: String) : Chunk()
        object Eof : Chunk()
    }

    private val queue = LinkedBlockingQueue<Chunk>(128)
    private val stderrTail = StringBuilder()
    private val stdin = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
    private var pending: String = ""
    private var sequence: Long = 0L

    @Volatile
    private var closed: Boolean = false

    private val stdoutThread: Thread = Thread({ pumpStdout() }, "panda-root-shell-stdout").apply {
        isDaemon = true
        start()
    }
    private val stderrThread: Thread = Thread({ pumpStderr() }, "panda-root-shell-stderr").apply {
        isDaemon = true
        start()
    }

    fun isAlive(): Boolean = !closed && ProcessCompat.isAlive(process)

    fun execute(command: String, timeoutMs: Long): RootCommandResult {
        val startedAt = System.currentTimeMillis()
        val token = Ids.token()
        sequence++
        val base = "/data/local/tmp/panda_root_${Ids.nonce()}_${sequence}_$token"
        val outPath = "$base.out"
        val errPath = "$base.err"
        val script = RootProtocol.buildWrappedScript(command, token, outPath, errPath)
        try {
            stdin.write(script)
            stdin.write("\n")
            stdin.flush()
        } catch (t: Throwable) {
            throw ShellClosedException(
                "写入 su 进程失败：${t.javaClass.simpleName}: ${t.message}",
                stderrTailText()
            )
        }
        val deadline = startedAt + timeoutMs
        val doneMarker = "\n__PANDA_DONE_${token}__ "
        val outMarker = "\n__PANDA_OUT_${token}__\n"
        val errMarker = "\n__PANDA_ERR_${token}__\n"
        readUntil(doneMarker, deadline, 64, command, timeoutMs)
        val exitText = readUntil("\n", deadline, 32, command, timeoutMs)
        val exitCode = exitText.trim().toIntOrNull()
            ?: throw ShellClosedException(
                "无法解析退出码（原始值：${exitText.take(32)}）",
                stderrTailText()
            )
        val stdout = readUntil(outMarker, deadline, maxOutputBytes, command, timeoutMs)
        val stderr = readUntil(errMarker, deadline, maxOutputBytes, command, timeoutMs)
        return RootCommandResult(
            command = command,
            exitCode = exitCode,
            stdout = stdout,
            stderr = stderr,
            durationMs = System.currentTimeMillis() - startedAt
        )
    }

    private fun readUntil(
        marker: String,
        deadline: Long,
        maxChars: Int,
        command: String,
        timeoutMs: Long
    ): String {
        val sb = StringBuilder(pending)
        pending = ""
        while (true) {
            val index = sb.indexOf(marker)
            if (index >= 0) {
                val result = sb.substring(0, index)
                pending = sb.substring(index + marker.length)
                return result
            }
            if (sb.length > maxChars + marker.length) {
                throw OutputLimitException(maxOutputBytes, sb.toString().take(maxOutputBytes))
            }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) {
                throw ShellTimeoutException(sb.toString().take(maxOutputBytes), stderrTailText(), timeoutMs)
            }
            val chunk = try {
                queue.poll(remaining, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw ShellTimeoutException(sb.toString().take(maxOutputBytes), "Interrupted", timeoutMs)
            } ?: throw ShellTimeoutException(sb.toString().take(maxOutputBytes), stderrTailText(), timeoutMs)
            when (chunk) {
                is Chunk.Text -> sb.append(chunk.text)
                Chunk.Eof -> throw ShellClosedException(
                    "读取 su 输出时进程已退出",
                    stderrTailText()
                )
            }
        }
    }

    private fun pumpStdout() {
        try {
            InputStreamReader(process.inputStream, Charsets.UTF_8).use { reader ->
                val buffer = CharArray(2048)
                while (!closed) {
                    val n = try {
                        reader.read(buffer)
                    } catch (_: Throwable) {
                        -1
                    }
                    if (n < 0) break
                    if (n == 0) continue
                    val chunk = Chunk.Text(String(buffer, 0, n))
                    var offered = false
                    while (!closed && !offered) {
                        offered = try {
                            queue.offer(chunk, 50L, TimeUnit.MILLISECONDS)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            false
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // ignore
        } finally {
            if (!closed) {
                try {
                    queue.offer(Chunk.Eof, 200L, TimeUnit.MILLISECONDS)
                } catch (_: Throwable) {
                    // ignore
                }
            }
        }
    }

    private fun pumpStderr() {
        try {
            InputStreamReader(process.errorStream, Charsets.UTF_8).use { reader ->
                val buffer = CharArray(1024)
                while (!closed) {
                    val n = try {
                        reader.read(buffer)
                    } catch (_: Throwable) {
                        -1
                    }
                    if (n < 0) break
                    if (n == 0) continue
                    synchronized(stderrTail) {
                        stderrTail.append(buffer, 0, n)
                        if (stderrTail.length > STDERR_TAIL_LIMIT) {
                            stderrTail.delete(0, stderrTail.length - STDERR_TAIL_LIMIT)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun stderrTailText(): String = synchronized(stderrTail) { stderrTail.toString().trim() }

    fun closeQuietly() {
        if (closed) return
        closed = true
        ProcessCompat.forceDestroy(process)
        runCatching { stdin.close() }
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        queue.clear()
        queue.offer(Chunk.Eof)
        runCatching { stdoutThread.join(200L) }
        runCatching { stderrThread.join(200L) }
    }

    private companion object {
        const val STDERR_TAIL_LIMIT = 8192
    }
}
