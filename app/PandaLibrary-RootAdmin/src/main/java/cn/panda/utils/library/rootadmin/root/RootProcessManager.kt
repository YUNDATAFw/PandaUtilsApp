package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.RootParsers
import cn.panda.utils.library.rootadmin.root.internal.ShellQuote
import cn.panda.utils.library.rootadmin.root.internal.Validators
import cn.panda.utils.library.rootadmin.root.internal.runValidated
import cn.panda.utils.library.rootadmin.root.internal.toFailure

/** 以 root 身份查看和结束进程。 */
@ExperimentalRootAdminApi
class RootProcessManager @JvmOverloads constructor(
    private val executor: RootCommandExecutor,
    private val defaultTimeoutMs: Long = 15_000L
) {
    private fun q(value: String): String = ShellQuote.quote(value)

    @JvmOverloads
    fun listProcesses(timeoutMs: Long = defaultTimeoutMs): RootAdminResult<List<RootProcessInfo>> = runValidated {
        val primary = executor.execute("ps -A -o PID,PPID,USER,NAME", timeoutMs)
        if (primary.timedOut || primary.error != null) {
            return@runValidated primary.toFailure("列出进程")!!
        }
        if (primary.isSuccess) {
            return@runValidated RootAdminResult.success(RootParsers.parseProcesses(primary.stdout))
        }
        val fallback = executor.execute("ps -A", timeoutMs)
        fallback.toFailure("列出进程")?.let { return@runValidated it }
        RootAdminResult.success(RootParsers.parseProcesses(fallback.stdout))
    }

    @JvmOverloads
    fun findProcesses(
        query: String,
        exact: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<List<RootProcessInfo>> = runValidated {
        require(query.isNotBlank()) { "查询关键字不能为空" }
        require(!query.contains('\u0000')) { "查询关键字不能包含 NUL 字符" }
        when (val all = listProcesses(timeoutMs)) {
            is RootAdminResult.Failure -> all
            is RootAdminResult.Success -> {
                val matched = all.value.filter { info ->
                    if (exact) info.name == query else info.name.contains(query, ignoreCase = true)
                }
                RootAdminResult.success(matched)
            }
        }
    }

    @JvmOverloads
    fun getPidOf(
        processName: String,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<List<Int>> = runValidated {
        val name = Validators.requireProcessName(processName)
        val result = executor.execute("pidof ${q(name)}", timeoutMs)
        result.toFailure("查询进程 PID", requireZeroExit = false)?.let { return@runValidated it }
        if (result.exitCode != 0) {
            RootAdminResult.success(emptyList())
        } else {
            RootAdminResult.success(RootParsers.parsePidOf(result.stdout))
        }
    }

    @JvmOverloads
    fun kill(
        pid: Int,
        signal: Int = 15,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        require(pid > 1) { "拒绝结束 PID=$pid（不允许操作 0/1 号进程）" }
        require(signal in 1..64) { "signal 必须在 1..64 之间：$signal" }
        val result = executor.execute("kill -$signal $pid", timeoutMs)
        result.toFailure("结束进程")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }
}
