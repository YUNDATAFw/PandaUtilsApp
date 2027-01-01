package cn.panda.utils.library.rootadmin.root.internal

import android.os.Looper
import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.RootCommandResult
import java.util.concurrent.atomic.AtomicLong

internal object ThreadChecks {
    fun isMainThread(): Boolean = try {
        val main = Looper.getMainLooper() ?: return false
        Looper.myLooper() == main
    } catch (_: Throwable) {
        false
    }
}

/** POSIX shell 单引号转义工具。 */
internal object ShellQuote {
    fun quote(arg: String): String {
        require(!arg.contains('\u0000')) { "shell 参数不能包含 NUL 字符" }
        if (arg.isEmpty()) return "''"
        return "'" + arg.replace("'", "'\\''") + "'"
    }

    fun build(base: String, vararg args: String): String = build(base, args.toList())

    fun build(base: String, args: List<String>): String {
        require(base.isNotBlank()) { "命令不能为空" }
        if (args.isEmpty()) return base
        return buildString {
            append(base)
            for (arg in args) {
                append(' ').append(quote(arg))
            }
        }
    }
}

internal object Ids {
    private val counter = AtomicLong(0L)

    fun nonce(): String = java.lang.Long.toHexString(System.nanoTime()) +
        Integer.toHexString(counter.incrementAndGet().toInt())

    fun token(): String = "${
        java.lang.Long.toHexString(System.nanoTime())
    }${Integer.toHexString(counter.incrementAndGet().toInt())}"
}

internal object Validators {
    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*$")
    private val PERMISSION_REGEX = Regex("^[A-Za-z][A-Za-z0-9_.]*$")
    private val COMPONENT_CLASS_REGEX = Regex("^[A-Za-z0-9_.$]+$")
    private val MODE_REGEX = Regex("^[0-7]{3,4}$")
    private val OWNER_REGEX = Regex("^[A-Za-z0-9_.-]+(:[A-Za-z0-9_.-]+)?$")
    private val PROP_KEY_REGEX = Regex("^[A-Za-z0-9_.-]+$")
    private val SETTING_NAME_REGEX = Regex("^[A-Za-z0-9_.-]+$")
    private val APP_OP_REGEX = Regex("^[A-Za-z][A-Za-z0-9_.:-]*$")
    private val PROCESS_NAME_REGEX = Regex("^[A-Za-z0-9_.:-]+$")
    private val HOSTNAME_REGEX = Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$")
    private val IP_REGEX = Regex("^[0-9A-Fa-f:.]+$")

    fun requireAbsolutePath(path: String, allowRoot: Boolean = false): String {
        require(path.isNotBlank()) { "路径不能为空" }
        require(!path.contains('\u0000')) { "路径不能包含 NUL 字符" }
        require(path.startsWith("/")) { "必须使用绝对路径：$path" }
        if (!allowRoot) {
            require(path != "/") { "不允许直接操作根目录 /" }
        }
        return path
    }

    fun requireMode(mode: String): String {
        require(MODE_REGEX.matches(mode)) { "权限模式必须为 3~4 位八进制数字，例如 644 / 0755：$mode" }
        return mode
    }

    fun requireOwner(owner: String): String {
        require(OWNER_REGEX.matches(owner)) { "owner 必须为 user、uid、uid:gid 或 user:group：$owner" }
        return owner
    }

    fun requirePackageName(packageName: String): String {
        require(PACKAGE_REGEX.matches(packageName)) { "非法包名：$packageName" }
        return packageName
    }

    fun requirePermission(permission: String): String {
        require(PERMISSION_REGEX.matches(permission)) { "非法权限名：$permission" }
        return permission
    }

    fun requireComponentClass(componentClass: String): String {
        require(COMPONENT_CLASS_REGEX.matches(componentClass)) { "非法组件类名：$componentClass" }
        return componentClass
    }

    fun requirePropKey(key: String): String {
        require(PROP_KEY_REGEX.matches(key)) { "非法属性名：$key" }
        return key
    }

    fun requireSettingName(name: String): String {
        require(SETTING_NAME_REGEX.matches(name)) { "非法设置项名称：$name" }
        return name
    }

    fun requireAppOp(op: String): String {
        require(APP_OP_REGEX.matches(op)) { "非法 AppOps 名称：$op" }
        return op
    }

    fun requireProcessName(name: String): String {
        require(PROCESS_NAME_REGEX.matches(name)) { "非法进程名：$name" }
        return name
    }

    fun requireHostname(hostname: String): String {
        require(hostname.isNotBlank() && HOSTNAME_REGEX.matches(hostname)) { "非法主机名：$hostname" }
        return hostname
    }

    fun requireIpAddress(ip: String): String {
        require(ip.isNotBlank() && IP_REGEX.matches(ip)) { "非法 IP 地址：$ip" }
        return ip
    }

    fun requireNonNegative(value: Int, name: String): Int {
        require(value >= 0) { "$name 不能为负数：$value" }
        return value
    }

    fun requireNonNegative(value: Long, name: String): Long {
        require(value >= 0L) { "$name 不能为负数：$value" }
        return value
    }
}

/** Root 命令结果到 RootAdminResult.Failure 的统一映射。 */
internal fun RootCommandResult.toFailure(action: String, requireZeroExit: Boolean = true): RootAdminResult.Failure? {
    if (timedOut) {
        return RootAdminResult.Failure(
            code = RootAdminErrorCode.TIMEOUT,
            message = "$action 超时（${durationMs}ms）",
            detail = stderr.takeIf { it.isNotBlank() }?.trim()
        )
    }
    val err = error
    if (err != null) {
        val lower = "$err\n$stderr".lowercase()
        val code = when {
            lower.contains("cannot run program") ||
                lower.contains("no such file") ||
                lower.contains("not found") ||
                lower.contains("enoent") ||
                lower.contains("unavailable") -> RootAdminErrorCode.ROOT_UNAVAILABLE

            lower.contains("permission denied") ||
                lower.contains("not allowed") ||
                lower.contains("denied") -> RootAdminErrorCode.ROOT_DENIED

            else -> RootAdminErrorCode.COMMAND_FAILED
        }
        return RootAdminResult.Failure(
            code = code,
            message = "$action 失败：$err",
            detail = stderr.takeIf { it.isNotBlank() }?.trim()
        )
    }
    if (requireZeroExit && exitCode != 0) {
        val detail = listOf(stdout.trim(), stderr.trim())
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        return RootAdminResult.Failure(
            code = RootAdminErrorCode.COMMAND_FAILED,
            message = "$action 失败（exit=$exitCode）",
            detail = detail.takeIf { it.isNotBlank() }
        )
    }
    return null
}

internal inline fun <T> runValidated(block: () -> RootAdminResult<T>): RootAdminResult<T> =
    try {
        block()
    } catch (e: IllegalArgumentException) {
        RootAdminResult.failure(RootAdminErrorCode.INVALID_ARGUMENT, e.message ?: "参数非法")
    } catch (t: Throwable) {
        RootAdminResult.failure(
            RootAdminErrorCode.ERROR,
            "${t.javaClass.simpleName}: ${t.message}"
        )
    }

/** 纯 Kotlin Base64 编解码，避免依赖 android.util.Base64 或 API 26 的 java.util.Base64。 */
internal object Base64Codec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) {
            this[ALPHABET[i].code] = i
        }
    }

    fun encode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val has1 = i + 1 < bytes.size
            val has2 = i + 2 < bytes.size
            val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[b0 ushr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (has1) {
                out.append(ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            } else {
                out.append('=')
            }
            if (has2) {
                out.append(ALPHABET[b2 and 0x3F])
            } else {
                out.append('=')
            }
            i += 3
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray {
        val cleaned = StringBuilder(text.length)
        for (ch in text) {
            if (ch == '\r' || ch == '\n' || ch == ' ' || ch == '\t') continue
            cleaned.append(ch)
        }
        if (cleaned.isEmpty()) return ByteArray(0)
        require(cleaned.length % 4 == 0) { "非法 Base64 长度" }
        val padding = when {
            cleaned.endsWith("==") -> 2
            cleaned.endsWith("=") -> 1
            else -> 0
        }
        val out = ByteArray(cleaned.length / 4 * 3 - padding)
        var outIndex = 0
        var i = 0
        while (i < cleaned.length) {
            val c0 = decoded(cleaned[i])
            val c1 = decoded(cleaned[i + 1])
            val c2 = if (cleaned[i + 2] == '=') -1 else decoded(cleaned[i + 2])
            val c3 = if (cleaned[i + 3] == '=') -1 else decoded(cleaned[i + 3])
            require(!(c0 < 0 || c1 < 0)) { "非法 Base64 字符" }
            require((c2 >= 0 || c3 < 0)) { "非法 Base64 填充" }
            val triple = (c0 shl 18) or (c1 shl 12) or ((c2.coerceAtLeast(0)) shl 6) or (c3.coerceAtLeast(0))
            if (outIndex < out.size) out[outIndex++] = ((triple ushr 16) and 0xFF).toByte()
            if (c2 >= 0 && outIndex < out.size) out[outIndex++] = ((triple ushr 8) and 0xFF).toByte()
            if (c3 >= 0 && outIndex < out.size) out[outIndex++] = (triple and 0xFF).toByte()
            i += 4
        }
        return out
    }

    private fun decoded(ch: Char): Int {
        val code = ch.code
        return if (code in DECODE_TABLE.indices) DECODE_TABLE[code] else -1
    }
}
