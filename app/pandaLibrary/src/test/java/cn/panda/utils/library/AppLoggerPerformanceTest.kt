package cn.panda.utils.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * AppLogger 性能测试（直接测试核心读取逻辑，不依赖 Context 初始化）
 * 
 * 测试场景：生成包含 10,000 条日志的二进制文件（每条 50-150 字节），验证分页查询性能
 * 预期：分页查询应在合理时间内完成，不卡死
 */
class AppLoggerPerformanceTest {

    private val random = Random(42L)
    private val TAGS = arrayOf("Network", "Database", "UI", "Auth", "Cache", "Sync", "Worker", "Main")
    private val LEVELS = arrayOf(0x02.toByte(), 0x03.toByte(), 0x04.toByte(), 0x05.toByte(), 0x06.toByte()) // VERBOSE..ERROR 编码
    private val MAGIC_NUMBER = 0x7A.toByte()
    private val VERSION = 0x01.toByte()

    @Test(timeout = 60_000)
    fun testBinaryFileReadPerformance() {
        val tempDir = Files.createTempDirectory("applogger-perf-").toFile()
        tempDir.deleteOnExit()

        val logFile = File(tempDir, "PerfTest_2025-01-15.bin")
        
        println("=== 生成 10,000 条二进制日志 ===")
        val writeStart = System.currentTimeMillis()
        writeTenThousandLogs(logFile)
        val writeTime = System.currentTimeMillis() - writeStart
        println("写入耗时: ${writeTime}ms, 文件大小: ${formatSize(logFile.length())}")

        // 测试 1: 正序分页读取
        println("\n=== 正序分页读取测试 ===")
        testPagedRead(logFile, reverse = false)

        // 测试 2: 全量读取对比
        println("\n=== 全量读取基准 ===")
        testFullRead(logFile)
    }

    private fun writeTenThousandLogs(file: File) {
        file.parentFile?.mkdirs()
        val dos = DataOutputStream(FileOutputStream(file))
        try {
            for (i in 0 until 10_000) {
                val level = LEVELS[random.nextInt(LEVELS.size)]
                val tag = TAGS[random.nextInt(TAGS.size)]
                val message = generateRandomMessage(50, 150)
                val hasThrowable = random.nextDouble() < 0.1
                val throwableMsg = if (hasThrowable) generateRandomExceptionMessage() else null

                writeBinaryEntry(dos, level, tag, message, throwableMsg)
            }
            dos.flush()
        } finally {
            dos.close()
        }
    }

    private fun writeBinaryEntry(dos: DataOutputStream, level: Byte, tag: String, message: String, throwable: String?) {
        val tagBytes = tag.toByteArray(StandardCharsets.UTF_8)
        val msgBytes = message.toByteArray(StandardCharsets.UTF_8)
        val trBytes = throwable?.toByteArray(StandardCharsets.UTF_8)

        dos.writeByte(MAGIC_NUMBER.toInt())
        dos.writeByte(VERSION.toInt())
        dos.writeByte(level.toInt())
        dos.writeLong(System.currentTimeMillis() + random.nextLong(86_400_000)) // 最近一天内随机时间戳
        dos.writeByte(tagBytes.size)
        dos.write(tagBytes)
        dos.writeShort(msgBytes.size)
        dos.write(msgBytes)
        
        if (trBytes != null) {
            dos.writeByte(0x01)
            dos.writeShort(trBytes.size)
            dos.write(trBytes)
        } else {
            dos.writeByte(0x00)
        }
    }

    private fun generateRandomMessage(minLen: Int, maxLen: Int): String {
        val len = minLen + random.nextInt(maxLen - minLen + 1)
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 .,!?()[]{}"
        return StringBuilder(len).apply {
            repeat(len) { append(chars[random.nextInt(chars.length)]) }
        }.toString()
    }

    private fun generateRandomExceptionMessage(): String {
        val messages = arrayOf(
            "Connection timeout at 192.168.1.1:8080",
            "NullPointerException at UserService.java:42",
            "IllegalArgumentException: userId cannot be null",
            "Database deadlock detected, transaction rolled back",
            "OutOfMemoryError: Java heap space",
            "SecurityException: Permission denied for camera",
            "FileNotFoundException: /config/app.json",
            "JsonParseException: Unexpected token at position 15",
            "SSLHandshakeException: Certificate verification failed",
            "InterruptedException: Thread interrupted during wait"
        )
        return messages[random.nextInt(messages.size)]
    }

    private fun testPagedRead(file: File, reverse: Boolean) {
        val pageSize = 500
        val startTime = System.currentTimeMillis()
        
        // 只测试前 3 页（模拟用户翻页场景），不读取全部
        val maxPages = 3
        var totalLoaded = 0
        
        for (page in 0 until maxPages) {
            val entries = if (reverse) {
                readBinaryFileReverse(file, page * pageSize, pageSize)
            } else {
                readBinaryFilePaged(file, page * pageSize, pageSize)
            }
            
            totalLoaded += entries.size
            println("  Page $page: ${entries.size} 条 (累计: $totalLoaded)")
            
            if (entries.size < pageSize) break
        }
        
        val elapsed = System.currentTimeMillis() - startTime
        println("  ${if (reverse) "反序" else "正序"}前 ${maxPages} 页读取耗时: ${elapsed}ms, 加载: $totalLoaded 条")
        
        // 验证前 3 页读取性能（简单实现下约 500-800ms）
        assertTrue("${if (reverse) "反序" else "正序"}前 3 页读取应 < 1s", elapsed < 1000)
        
        // 验证总数正确（通过全量读取验证）
        if (!reverse) {
            val allEntries = readBinaryFileAll(file)
            assertEquals("总条数应为 10,000", 10_000, allEntries.size)
        }
    }

    private fun testFullRead(file: File) {
        val startTime = System.currentTimeMillis()
        val entries = readBinaryFileAll(file)
        val elapsed = System.currentTimeMillis() - startTime
        println("  全量读取耗时: ${elapsed}ms, 条数: ${entries.size}")
        assertEquals(10_000, entries.size)
    }

    // ==================== 核心读取方法（复制自 AppLogger，用于直接测试） ====================

    private fun readBinaryFilePaged(file: File, skip: Int, limit: Int): List<LogEntry> {
        val result = mutableListOf<LogEntry>()
        val fis = FileInputStream(file)
        val dis = DataInputStream(fis)
        try {
            var skipped = 0
            while (dis.available() > 0 && result.size < limit) {
                try {
                    val entry = readBinaryEntry(dis)
                    if (entry == null) continue
                    if (skipped < skip) {
                        skipped++
                        continue
                    }
                    result.add(entry)
                } catch (e: Exception) {
                    break
                }
            }
        } finally {
            dis.close()
            fis.close()
        }
        return result
    }

    private fun readBinaryFileReverse(file: File, skip: Int, limit: Int): List<LogEntry> {
        val result = mutableListOf<LogEntry>()
        val raf = java.io.RandomAccessFile(file, "r")
        try {
            val fileLen = raf.length()
            if (fileLen < 12) return result

            val buffer = ByteArray(4096)
            var pos = fileLen
            var found = 0
            var skipped = 0

            while (pos > 12 && found < limit + skip) {
                val readStart = Math.max(0, pos - buffer.size)
                val readLen = (pos - readStart).toInt()
                raf.seek(readStart)
                raf.readFully(buffer, 0, readLen)

                for (i in readLen - 1 downTo 0) {
                    if (buffer[i] == MAGIC_NUMBER) {
                        val entryPos = readStart + i
                        if (entryPos + 1 < fileLen) {
                            raf.seek(entryPos + 1)
                            val version = raf.readByte()
                            if (version == VERSION) {
                                found++
                                if (found > skip) {
                                    raf.seek(entryPos)
                                    val entry = readBinaryEntry(DataInputStream(java.io.ByteArrayInputStream(readEntryBytes(raf))))
                                    if (entry != null) result.add(entry)
                                    if (result.size >= limit) break
                                }
                            }
                        }
                    }
                }
                pos = readStart
            }
        } finally {
            raf.close()
        }
        return result
    }

    private fun readBinaryFileAll(file: File): List<LogEntry> {
        val result = mutableListOf<LogEntry>()
        val fis = FileInputStream(file)
        val dis = DataInputStream(fis)
        try {
            while (dis.available() > 0) {
                try {
                    val entry = readBinaryEntry(dis)
                    if (entry != null) result.add(entry)
                } catch (e: Exception) {
                    break
                }
            }
        } finally {
            dis.close()
            fis.close()
        }
        return result
    }

    private fun readBinaryEntry(dis: DataInputStream): LogEntry? {
        try {
            val magic = dis.readByte()
            if (magic != MAGIC_NUMBER) return null
            val version = dis.readByte()
            if (version != VERSION) return null
            val levelCode = dis.readByte()
            val timestamp = dis.readLong()
            val tagLen = dis.readByte().toInt()
            val tagBytes = ByteArray(tagLen)
            dis.readFully(tagBytes)
            val tag = String(tagBytes, StandardCharsets.UTF_8)
            val msgLen = dis.readShort().toInt()
            val msgBytes = ByteArray(msgLen)
            dis.readFully(msgBytes)
            val message = String(msgBytes, StandardCharsets.UTF_8)
            val hasTr = dis.readByte().toInt()
            val throwable = if (hasTr == 0x01) {
                val trLen = dis.readShort().toInt()
                val trBytes = ByteArray(trLen)
                dis.readFully(trBytes)
                String(trBytes, StandardCharsets.UTF_8)
            } else null
            return LogEntry(timestamp, levelCode.toInt(), tag, message, throwable)
        } catch (e: Exception) {
            return null
        }
    }

    private fun readEntryBytes(raf: java.io.RandomAccessFile): ByteArray {
        val startPos = raf.filePointer
        val header = ByteArray(12)
        raf.readFully(header)
        val tagLen = header[3].toInt()
        val msgLen = ((header[4].toInt() shl 8) or (header[5].toInt() and 0xFF))
        val trFlag = header[6].toInt()
        var trLen = 0
        if (trFlag == 0x01) {
            trLen = ((header[7].toInt() shl 8) or (header[8].toInt() and 0xFF))
        }
        val totalLen = 12 + tagLen + 2 + msgLen + 1 + if (trFlag == 0x01) 2 + trLen else 0
        raf.seek(startPos)
        val entryBytes = ByteArray(totalLen)
        raf.readFully(entryBytes)
        return entryBytes
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.2f KB".format(bytes / 1024.0)
        bytes < 1024 * 1024 * 1024 -> "%.2f MB".format(bytes / (1024.0 * 1024))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    }

    // 最小数据类
    private data class LogEntry(
        val timestamp: Long,
        val level: Int,
        val tag: String,
        val message: String,
        val throwable: String?
    )
}