package cn.panda.utils.library.rootadmin.root.internal

import cn.panda.utils.library.rootadmin.root.RootFileStat
import cn.panda.utils.library.rootadmin.root.RootProcessInfo
import cn.panda.utils.library.rootadmin.root.RootUserInfo
import cn.panda.utils.library.rootadmin.root.SelinuxMode

/** Root 命令输出解析器（全部为纯函数，便于 JVM 单元测试）。 */
internal object RootParsers {

    fun parseStat(path: String, stdout: String): RootFileStat? {
        val line = stdout.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val parts = line.split('|', limit = 5)
        if (parts.size < 5) return null
        val size = parts[0].trim().toLongOrNull() ?: return null
        val mode = parts[1].trim()
        val uid = parts[2].trim().toIntOrNull() ?: return null
        val gid = parts[3].trim().toIntOrNull() ?: return null
        val type = parts[4].trim()
        if (mode.isEmpty() || type.isEmpty()) return null
        return RootFileStat(path = path, size = size, mode = mode, uid = uid, gid = gid, type = type)
    }

    fun parseLs(stdout: String): List<String> =
        stdout.split('\n')
            .map { it.removeSuffix("\r") }
            .filter { it.isNotEmpty() }

    fun parsePmPath(stdout: String): String? =
        stdout.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("package:") }
            ?.removePrefix("package:")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun parsePackageList(stdout: String): List<String> =
        stdout.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    private val APP_OP_MODE_REGEX = Regex("\\b(allow|ignore|deny|default|foreground|errored|ask)\\b", RegexOption.IGNORE_CASE)

    fun parseAppOpMode(stdout: String): String? {
        val match = APP_OP_MODE_REGEX.find(stdout) ?: return null
        return match.groupValues[1].lowercase()
    }

    private val USER_INFO_REGEX = Regex("UserInfo\\{(\\d+):(.*):([0-9a-fA-F]+)\\}")

    fun parseUsers(stdout: String): List<RootUserInfo> =
        stdout.lineSequence().mapNotNull { rawLine ->
            val line = rawLine.trim()
            val match = USER_INFO_REGEX.find(line) ?: return@mapNotNull null
            val id = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val name = match.groupValues[2]
            val flags = match.groupValues[3].toIntOrNull(16) ?: 0
            RootUserInfo(id = id, name = name, flags = flags, raw = line)
        }.toList()

    private val PS_HEADER_TOKENS = setOf("PID", "PPID", "USER", "NAME")

    fun parseProcesses(stdout: String): List<RootProcessInfo> {
        val result = mutableListOf<RootProcessInfo>()
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            // 兼容 `ps -A -o PID,PPID,USER,NAME`
            val tokens = line.split(Regex("\\s+"), limit = 4)
            if (tokens.size >= 4) {
                val pid = tokens[0].toIntOrNull()
                val ppid = tokens[1].toIntOrNull()
                if (pid != null && ppid != null) {
                    result.add(RootProcessInfo(pid = pid, ppid = ppid, user = tokens[2], name = tokens[3]))
                    continue
                }
            }
            if (tokens.any { it in PS_HEADER_TOKENS }) continue
            // 兼容标准 `ps -A`：USER PID PPID VSZ RSS WCHAN ADDR S NAME
            val fallback = Regex("^(\\S+)\\s+(\\d+)\\s+(\\d+)\\s+\\S+\\s+\\S+\\s+\\S+\\s+\\S+\\s+\\S+\\s+(.+)$")
                .find(line) ?: continue
            val pid = fallback.groupValues[2].toIntOrNull() ?: continue
            val ppid = fallback.groupValues[3].toIntOrNull() ?: continue
            result.add(
                RootProcessInfo(
                    pid = pid,
                    ppid = ppid,
                    user = fallback.groupValues[1],
                    name = fallback.groupValues[4].trim()
                )
            )
        }
        return result
    }

    fun parsePidOf(stdout: String): List<Int> =
        stdout.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }

    fun parseSelinux(stdout: String): SelinuxMode? = when (stdout.trim().lowercase()) {
        "enforcing" -> SelinuxMode.ENFORCING
        "permissive" -> SelinuxMode.PERMISSIVE
        "disabled" -> SelinuxMode.DISABLED
        else -> null
    }

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun parseSha256(stdout: String): String? {
        val token = stdout.trim().split(Regex("\\s+")).firstOrNull() ?: return null
        return token.lowercase().takeIf { SHA256_REGEX.matches(it) }
    }

    fun parseSettingsValue(stdout: String): String = stdout.trim()
}
