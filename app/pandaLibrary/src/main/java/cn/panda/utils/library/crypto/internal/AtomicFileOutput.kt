package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 在同一目录创建临时文件，完整成功后替换目标；失败时清理临时文件并尽量保留原目标。
 */
internal fun withAtomicOutput(source: File, target: File, block: (File) -> Unit) {
    val sourceCanonical = try {
        source.canonicalFile
    } catch (e: IOException) {
        fail(CryptoErrorCode.IO_ERROR, "Unable to resolve source file path")
    }
    val targetCanonical = try {
        target.canonicalFile
    } catch (e: IOException) {
        fail(CryptoErrorCode.IO_ERROR, "Unable to resolve target file path")
    }
    if (sourceCanonical == targetCanonical) {
        fail(CryptoErrorCode.INVALID_ARGUMENT, "Source and target must be different files")
    }
    if (!source.isFile) {
        fail(CryptoErrorCode.IO_ERROR, "Source file does not exist or is not a regular file")
    }
    if (target.isDirectory) {
        fail(CryptoErrorCode.INVALID_ARGUMENT, "Target path is a directory")
    }
    val absoluteTarget = target.absoluteFile
    val parent = absoluteTarget.parentFile
        ?: fail(CryptoErrorCode.INVALID_ARGUMENT, "Target file has no parent directory")
    if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
        fail(CryptoErrorCode.IO_ERROR, "Unable to create target directory")
    }
    if (!parent.isDirectory) {
        fail(CryptoErrorCode.IO_ERROR, "Target parent is not a directory")
    }
    val temp = File(parent, ".${absoluteTarget.name}.${UUID.randomUUID()}.tmp")
    var success = false
    try {
        block(temp)
        replaceTarget(temp, absoluteTarget)
        success = true
    } finally {
        if (!success && temp.exists()) temp.delete()
    }
}

private fun replaceTarget(temp: File, target: File) {
    if (temp.renameTo(target)) return
    val parent = target.parentFile
        ?: fail(CryptoErrorCode.IO_ERROR, "Unable to replace target file")
    val backup = File(parent, ".${target.name}.${UUID.randomUUID()}.bak")
    val hadTarget = target.exists()
    if (hadTarget && !target.renameTo(backup)) {
        fail(CryptoErrorCode.IO_ERROR, "Unable to replace target file")
    }
    if (!temp.renameTo(target)) {
        if (hadTarget) backup.renameTo(target)
        fail(CryptoErrorCode.IO_ERROR, "Unable to replace target file")
    }
    if (hadTarget) backup.delete()
}
