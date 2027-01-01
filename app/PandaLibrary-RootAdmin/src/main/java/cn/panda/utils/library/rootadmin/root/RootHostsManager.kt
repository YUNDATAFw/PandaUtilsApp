package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.Validators
import cn.panda.utils.library.rootadmin.root.internal.runValidated

/**
 * hosts 文件管理（默认 `/system/etc/hosts`）。
 *
 * 写入 `/system/etc/hosts` 前通常需要先调用 [RootSystemManager.remountSystem] 将 /system 重新挂载为可读写。
 */
@ExperimentalRootAdminApi
class RootHostsManager @JvmOverloads constructor(
    private val files: RootFileManager,
    val hostsPath: String = DEFAULT_HOSTS_PATH
) {
    fun read(): RootAdminResult<String> = files.readText(hostsPath)

    fun write(content: String): RootAdminResult<Unit> =
        files.writeText(
            path = hostsPath,
            text = content,
            createParents = false,
            mode = "644",
            owner = "root:root"
        )

    fun addEntry(ip: String, hostname: String): RootAdminResult<Unit> = runValidated {
        val address = Validators.requireIpAddress(ip)
        val host = Validators.requireHostname(hostname)
        val content = when (val read = read()) {
            is RootAdminResult.Success -> read.value
            is RootAdminResult.Failure -> return@runValidated read
        }
        val kept = content.lineSequence()
            .filter { line -> !lineHasHostname(line, host) }
            .filter { it.isNotEmpty() || content.isNotEmpty() }
            .toMutableList()
        while (kept.isNotEmpty() && kept.last().isEmpty()) kept.removeAt(kept.size - 1)
        kept.add("$address\t$host")
        val newContent = kept.joinToString("\n") + "\n"
        when (val write = write(newContent)) {
            is RootAdminResult.Success -> RootAdminResult.success(Unit)
            is RootAdminResult.Failure -> write
        }
    }

    fun removeHost(hostname: String): RootAdminResult<Unit> = runValidated {
        val host = Validators.requireHostname(hostname)
        val content = when (val read = read()) {
            is RootAdminResult.Success -> read.value
            is RootAdminResult.Failure -> return@runValidated read
        }
        val lines = content.split('\n').toMutableList()
        if (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1)
        val kept = lines.filter { line -> !lineHasHostname(line, host) }
        val newContent = if (kept.isEmpty()) "" else kept.joinToString("\n") + "\n"
        when (val write = write(newContent)) {
            is RootAdminResult.Success -> RootAdminResult.success(Unit)
            is RootAdminResult.Failure -> write
        }
    }

    fun restoreDefault(): RootAdminResult<Unit> = write(DEFAULT_CONTENT)

    internal fun lineHasHostname(line: String, hostname: String): Boolean {
        val withoutComment = line.substringBefore('#').trim()
        if (withoutComment.isEmpty()) return false
        val tokens = withoutComment.split(Regex("\\s+"))
        if (tokens.size < 2) return false
        return tokens.drop(1).any { it.equals(hostname, ignoreCase = true) }
    }

    companion object {
        const val DEFAULT_HOSTS_PATH: String = "/system/etc/hosts"
        const val DEFAULT_CONTENT: String = "127.0.0.1 localhost\n::1 localhost\n"
    }
}
