@file:OptIn(ExperimentalRootAdminApi::class)

package cn.panda.utils.library.rootadmin.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicInteger

class RootShellTest {

    @Test
    fun executeRejectsBlankCommand() {
        val launcher = CountingLauncher { FakeShellProcess() }
        RootShell(RootShellOptions(rejectMainThread = false), launcher).use { shell ->
            val result = shell.execute("   ", 1000L)
            assertEquals(-1, result.exitCode)
            assertFalse(result.isSuccess)
            assertTrue(result.error!!.contains("不能为空"))
            assertEquals(0, launcher.count.get())
        }
    }

    @Test
    fun persistentShellReturnsStdoutStderrAndExitCode() {
        val launcher = CountingLauncher {
            FakeShellProcess(
                stdout = "hello root\n",
                stderr = "some warning\n",
                exitCode = 7
            )
        }
        RootShell(RootShellOptions(rejectMainThread = false), launcher).use { shell ->
            val first = shell.execute("echo hello root", 2000L)
            assertEquals(7, first.exitCode)
            assertEquals("hello root\n", first.stdout)
            assertEquals("some warning\n", first.stderr)
            assertTrue(first.error == null)

            val second = shell.execute("id", 2000L)
            assertEquals(7, second.exitCode)
            assertEquals(1, launcher.count.get())
            assertTrue(shell.isRunning)
        }
        assertEquals(1, launcher.count.get())
    }

    @Test
    fun timeoutReturnsTimedOutAndNextCallRestartsProcess() {
        val launcher = CountingLauncher { index ->
            if (index == 0) {
                FakeShellProcess(respond = false)
            } else {
                FakeShellProcess(stdout = "recovered\n", exitCode = 0)
            }
        }
        RootShell(RootShellOptions(rejectMainThread = false), launcher).use { shell ->
            val timedOut = shell.execute("sleep 100", 150L)
            assertTrue(timedOut.timedOut)
            assertTrue(timedOut.exitCode == -1)
            assertTrue(timedOut.error!!.contains("超时"))

            val recovered = shell.execute("echo ok", 2000L)
            assertFalse(recovered.timedOut)
            assertEquals(0, recovered.exitCode)
            assertEquals("recovered\n", recovered.stdout)
            assertEquals(2, launcher.count.get())
        }
    }

    @Test
    fun executeAfterCloseFails() {
        val launcher = CountingLauncher { FakeShellProcess() }
        val shell = RootShell(RootShellOptions(rejectMainThread = false), launcher)
        shell.close()
        val result = shell.execute("id", 1000L)
        assertEquals(-1, result.exitCode)
        assertTrue(result.error!!.contains("已关闭"))
        assertEquals(0, launcher.count.get())
    }

    @Test
    fun executeOnceRejectsBlankCommand() {
        val result = RootShell.oneShot("  ", timeoutMs = 1000L, rejectMainThread = false)
        assertEquals(-1, result.exitCode)
        assertTrue(result.error!!.contains("不能为空"))
    }

    @Test
    fun shellOptionsValidateArguments() {
        try {
            RootShellOptions(defaultTimeoutMs = 0L)
            throw AssertionError("defaultTimeoutMs=0 应失败")
        } catch (_: IllegalArgumentException) {
        }
        try {
            RootShellOptions(maxOutputBytes = 10)
            throw AssertionError("maxOutputBytes=10 应失败")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun launcherFailureReturnsErrorResult() {
        val shell = RootShell(
            RootShellOptions(rejectMainThread = false),
            CountingLauncher { throw IllegalStateException("no su") }
        )
        shell.use {
            val result = it.execute("id", 500L)
            assertNotNull(result.error)
            assertTrue(result.error!!.contains("启动 su 进程失败"))
            assertFalse(it.isRunning)
        }
    }

    @Test
    fun executorAdapterUsesExplicitTimeout() {
        var recordedTimeout = -1L
        val executor = RootCommandExecutor { command, timeoutMs ->
            recordedTimeout = timeoutMs
            RootCommandResult(command, exitCode = 0, stdout = "ok")
        }
        val result = executor.execute("id", 1234L)
        assertEquals(1234L, recordedTimeout)
        assertEquals("ok", result.stdout)
    }

    private class CountingLauncher(
        private val factory: (Int) -> Process
    ) : ShellLauncher {
        val count = AtomicInteger(0)
        override fun launch(suPath: String): Process = factory(count.getAndIncrement())
    }

    private class FakeShellProcess(
        private val respond: Boolean = true,
        private val stdout: String = "",
        private val stderr: String = "",
        private val exitCode: Int = 0
    ) : Process() {
        private val stdinIn = PipedInputStream(64 * 1024)
        private val stdinOut = PipedOutputStream(stdinIn)
        private val stdoutIn = PipedInputStream(64 * 1024)
        private val stdoutOut = PipedOutputStream(stdoutIn)

        @Volatile
        private var exited = false

        init {
            val thread = Thread {
                try {
                    val reader = BufferedReader(InputStreamReader(stdinIn, Charsets.UTF_8))
                    val script = StringBuilder()
                    while (true) {
                        val line = reader.readLine() ?: break
                        script.append(line).append('\n')
                        if (line.startsWith("rm -f ")) {
                            if (respond) {
                                val token = Regex("__PANDA_DONE_([A-Za-z0-9]+)__")
                                    .find(script)?.groupValues?.get(1)
                                if (token != null) {
                                    val payload = buildString {
                                        append("\n__PANDA_DONE_").append(token).append("__ ")
                                        append(exitCode).append('\n')
                                        append(stdout)
                                        append("\n__PANDA_OUT_").append(token).append("__\n")
                                        append(stderr)
                                        append("\n__PANDA_ERR_").append(token).append("__\n")
                                    }
                                    stdoutOut.write(payload.toByteArray(Charsets.UTF_8))
                                    stdoutOut.flush()
                                }
                            }
                            script.setLength(0)
                        }
                    }
                } catch (_: Throwable) {
                    // 管道关闭属于正常结束
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        override fun getOutputStream(): OutputStream = stdinOut

        override fun getInputStream(): InputStream = stdoutIn

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int {
            while (!exited) {
                try {
                    Thread.sleep(10)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            return exitCode
        }

        override fun exitValue(): Int {
            if (!exited) throw IllegalThreadStateException()
            return exitCode
        }

        override fun destroy() {
            exited = true
            runCatching { stdinOut.close() }
            runCatching { stdoutOut.close() }
            runCatching { stdoutIn.close() }
            runCatching { stdinIn.close() }
        }
    }
}
