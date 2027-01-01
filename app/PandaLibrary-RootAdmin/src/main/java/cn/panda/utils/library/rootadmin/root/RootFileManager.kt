package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.Base64Codec
import cn.panda.utils.library.rootadmin.root.internal.Ids
import cn.panda.utils.library.rootadmin.root.internal.RootParsers
import cn.panda.utils.library.rootadmin.root.internal.ShellQuote
import cn.panda.utils.library.rootadmin.root.internal.Validators
import cn.panda.utils.library.rootadmin.root.internal.runValidated
import cn.panda.utils.library.rootadmin.root.internal.toFailure

/**
 * 以 root 身份执行文件系统操作。
 *
 * 所有路径都必须为绝对路径；删除 / 写入 / 移动等破坏性操作拒绝直接根目录 `/`。
 * 写入采用“目标同目录临时文件 + 可选 chmod/chown + mv 覆盖”的原子替换流程，
 * 任一步失败都会清理临时文件（进程被强杀等极端情况除外）。
 */
@ExperimentalRootAdminApi
class RootFileManager @JvmOverloads constructor(
    private val executor: RootCommandExecutor,
    private val defaultTimeoutMs: Long = 15_000L,
    private val defaultMaxReadBytes: Int = DEFAULT_MAX_READ_BYTES
) {
    private fun q(value: String): String = ShellQuote.quote(value)

    fun exists(path: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<Boolean> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = true)
        val result = executor.execute("test -e ${q(p)}", timeoutMs)
        result.toFailure("检查路径是否存在", requireZeroExit = false)?.let { return@runValidated it }
        RootAdminResult.success(result.exitCode == 0)
    }

    fun isDirectory(path: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<Boolean> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = true)
        val result = executor.execute("test -d ${q(p)}", timeoutMs)
        result.toFailure("判断目录", requireZeroExit = false)?.let { return@runValidated it }
        RootAdminResult.success(result.exitCode == 0)
    }

    fun isFile(path: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<Boolean> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = true)
        val result = executor.execute("test -f ${q(p)}", timeoutMs)
        result.toFailure("判断文件", requireZeroExit = false)?.let { return@runValidated it }
        RootAdminResult.success(result.exitCode == 0)
    }

    fun stat(path: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<RootFileStat> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = true)
        val result = executor.execute("stat -c '%s|%a|%u|%g|%F' ${q(p)}", timeoutMs)
        result.toFailure("读取文件信息")?.let { return@runValidated it }
        val parsed = RootParsers.parseStat(p, result.stdout)
            ?: return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.PARSE_ERROR,
                "无法解析 stat 输出",
                result.output
            )
        RootAdminResult.success(parsed)
    }

    fun list(path: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<List<String>> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = true)
        val result = executor.execute("ls -1A ${q(p)}", timeoutMs)
        result.toFailure("列出目录")?.let { return@runValidated it }
        RootAdminResult.success(RootParsers.parseLs(result.stdout))
    }

    @JvmOverloads
    fun readBytes(
        path: String,
        maxBytes: Int = defaultMaxReadBytes,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<ByteArray> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = false)
        require(maxBytes > 0) { "maxBytes 必须大于 0" }
        val result = executor.execute("base64 ${q(p)}", timeoutMs)
        result.toFailure("读取文件")?.let { return@runValidated it }
        val bytes = try {
            Base64Codec.decode(result.stdout)
        } catch (e: IllegalArgumentException) {
            return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.PARSE_ERROR,
                "无法解析 base64 文件内容：${e.message}"
            )
        }
        if (bytes.size > maxBytes) {
            return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.PAYLOAD_TOO_LARGE,
                "文件大小 ${bytes.size} 字节超过读取上限 $maxBytes 字节"
            )
        }
        RootAdminResult.success(bytes)
    }

    @JvmOverloads
    fun readText(
        path: String,
        maxBytes: Int = defaultMaxReadBytes,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<String> = runValidated {
        when (val bytesResult = readBytes(path, maxBytes, timeoutMs)) {
            is RootAdminResult.Success -> RootAdminResult.success(String(bytesResult.value, Charsets.UTF_8))
            is RootAdminResult.Failure -> bytesResult
        }
    }

    @JvmOverloads
    fun writeBytes(
        path: String,
        data: ByteArray,
        createParents: Boolean = true,
        mode: String? = null,
        owner: String? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = false)
        require(!p.endsWith("/")) { "写入目标不能以 / 结尾：$p" }
        mode?.let { Validators.requireMode(it) }
        owner?.let { Validators.requireOwner(it) }
        val parent = p.substringBeforeLast('/').ifEmpty { "/" }
        if (createParents) {
            val mk = executor.execute("mkdir -p ${q(parent)}", timeoutMs)
            mk.toFailure("创建父目录")?.let { return@runValidated it }
        }
        val temp = "$p.panda_tmp_${Ids.nonce()}"
        val init = executor.execute(": > ${q(temp)}", timeoutMs)
        init.toFailure("创建临时文件")?.let { return@runValidated it }

        fun cleanupTemp() {
            executor.execute("rm -f ${q(temp)}", timeoutMs)
        }

        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + WRITE_CHUNK_BYTES, data.size)
            val chunk = data.copyOfRange(offset, end)
            val encoded = Base64Codec.encode(chunk)
            val append = executor.execute(
                "printf '%s' ${q(encoded)} | base64 -d >> ${q(temp)}",
                timeoutMs
            )
            val failure = append.toFailure("写入临时文件")
            if (failure != null) {
                cleanupTemp()
                return@runValidated failure
            }
            offset = end
        }
        if (mode != null) {
            val chmod = executor.execute("chmod ${q(mode)} ${q(temp)}", timeoutMs)
            val failure = chmod.toFailure("设置文件权限")
            if (failure != null) {
                cleanupTemp()
                return@runValidated failure
            }
        }
        if (owner != null) {
            val chown = executor.execute("chown ${q(owner)} ${q(temp)}", timeoutMs)
            val failure = chown.toFailure("设置文件所有者")
            if (failure != null) {
                cleanupTemp()
                return@runValidated failure
            }
        }
        val move = executor.execute("mv -f ${q(temp)} ${q(p)}", timeoutMs)
        val failure = move.toFailure("替换目标文件")
        if (failure != null) {
            cleanupTemp()
            return@runValidated failure
        }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun writeText(
        path: String,
        text: String,
        createParents: Boolean = true,
        mode: String? = null,
        owner: String? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = writeBytes(
        path = path,
        data = text.toByteArray(Charsets.UTF_8),
        createParents = createParents,
        mode = mode,
        owner = owner,
        timeoutMs = timeoutMs
    )

    @JvmOverloads
    fun copy(
        source: String,
        destination: String,
        recursive: Boolean = false,
        createParents: Boolean = true,
        overwrite: Boolean = true,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val src = Validators.requireAbsolutePath(source, allowRoot = false)
        val dst = Validators.requireAbsolutePath(destination, allowRoot = false)
        if (!overwrite) {
            val existsResult = exists(dst, timeoutMs)
            when (existsResult) {
                is RootAdminResult.Failure -> return@runValidated existsResult
                is RootAdminResult.Success -> if (existsResult.value) {
                    return@runValidated RootAdminResult.failure(
                        RootAdminErrorCode.COMMAND_FAILED,
                        "目标已存在：$dst"
                    )
                }
            }
        }
        if (createParents) {
            val parent = dst.substringBeforeLast('/').ifEmpty { "/" }
            val mk = executor.execute("mkdir -p ${q(parent)}", timeoutMs)
            mk.toFailure("创建父目录")?.let { return@runValidated it }
        }
        val command = if (recursive) {
            "cp -R ${q(src)} ${q(dst)}"
        } else {
            "cp ${q(src)} ${q(dst)}"
        }
        val result = executor.execute(command, timeoutMs)
        result.toFailure("复制文件")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun move(
        source: String,
        destination: String,
        createParents: Boolean = true,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val src = Validators.requireAbsolutePath(source, allowRoot = false)
        val dst = Validators.requireAbsolutePath(destination, allowRoot = false)
        if (createParents) {
            val parent = dst.substringBeforeLast('/').ifEmpty { "/" }
            val mk = executor.execute("mkdir -p ${q(parent)}", timeoutMs)
            mk.toFailure("创建父目录")?.let { return@runValidated it }
        }
        val result = executor.execute("mv -f ${q(src)} ${q(dst)}", timeoutMs)
        result.toFailure("移动文件")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun delete(
        path: String,
        recursive: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = false)
        val command = if (recursive) "rm -rf ${q(p)}" else "rm -f ${q(p)}"
        val result = executor.execute(command, timeoutMs)
        result.toFailure("删除文件")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun mkdirs(
        path: String,
        mode: String? = null,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = true)
        mode?.let { Validators.requireMode(it) }
        val result = executor.execute("mkdir -p ${q(p)}", timeoutMs)
        result.toFailure("创建目录")?.let { return@runValidated it }
        if (mode != null) {
            val chmod = executor.execute("chmod ${q(mode)} ${q(p)}", timeoutMs)
            chmod.toFailure("设置目录权限")?.let { return@runValidated it }
        }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun chmod(
        path: String,
        mode: String,
        recursive: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = false)
        val m = Validators.requireMode(mode)
        val flag = if (recursive) "-R " else ""
        val result = executor.execute("chmod $flag${q(m)} ${q(p)}", timeoutMs)
        result.toFailure("修改文件权限")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    @JvmOverloads
    fun chown(
        path: String,
        owner: String,
        recursive: Boolean = false,
        timeoutMs: Long = defaultTimeoutMs
    ): RootAdminResult<Unit> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = false)
        val o = Validators.requireOwner(owner)
        val flag = if (recursive) "-R " else ""
        val result = executor.execute("chown $flag${q(o)} ${q(p)}", timeoutMs)
        result.toFailure("修改文件所有者")?.let { return@runValidated it }
        RootAdminResult.success(Unit)
    }

    fun sha256(path: String, timeoutMs: Long = defaultTimeoutMs): RootAdminResult<String> = runValidated {
        val p = Validators.requireAbsolutePath(path, allowRoot = false)
        val result = executor.execute("sha256sum ${q(p)}", timeoutMs)
        result.toFailure("计算文件 SHA-256")?.let { return@runValidated it }
        val parsed = RootParsers.parseSha256(result.stdout)
            ?: return@runValidated RootAdminResult.failure(
                RootAdminErrorCode.PARSE_ERROR,
                "无法解析 sha256sum 输出",
                result.output
            )
        RootAdminResult.success(parsed)
    }

    companion object {
        const val DEFAULT_MAX_READ_BYTES: Int = 512 * 1024
        internal const val WRITE_CHUNK_BYTES: Int = 32 * 1024
    }
}
