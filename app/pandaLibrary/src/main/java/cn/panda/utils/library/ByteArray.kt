package cn.panda.utils.library

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * 字节数组 (ByteArray) 工具类
 *
 * 提供了 ByteArray 与基础数据类型、字符串、Hex、Base64 之间的转换工具，
 * 以及数组的合并、比较、截取等常用操作。
 *
 * @author YourName
 * @since 1.0.0
 */
object ByteArrayUtils {

    private const val HEX_ARRAY = "0123456789ABCDEF"

    // ==========================================
    // 类型转换 (基本类型 <-> ByteArray)
    // ==========================================

    /**
     * Int 转 ByteArray (大端模式)
     */
    fun intToBytes(value: Int): ByteArray {
        return ByteBuffer.allocate(4).putInt(value).array()
    }

    /**
     * ByteArray 转 Int (大端模式)
     */
    fun bytesToInt(bytes: ByteArray): Int {
        return ByteBuffer.wrap(bytes).int
    }

    /**
     * Long 转 ByteArray (大端模式)
     */
    fun longToBytes(value: Long): ByteArray {
        return ByteBuffer.allocate(8).putLong(value).array()
    }

    /**
     * ByteArray 转 Long (大端模式)
     */
    fun bytesToLong(bytes: ByteArray): Long {
        return ByteBuffer.wrap(bytes).long
    }

    /**
     * Short 转 ByteArray
     */
    fun shortToBytes(value: Short): ByteArray {
        return ByteBuffer.allocate(2).putShort(value).array()
    }

    /**
     * ByteArray 转 Short
     */
    fun bytesToShort(bytes: ByteArray): Short {
        return ByteBuffer.wrap(bytes).short
    }

    // ==========================================
    // 编码转换 (String <-> ByteArray)
    // ==========================================

    /**
     * 字符串转 ByteArray
     *
     * @param text 源字符串
     * @param charset 字符集，默认 UTF-8
     * @return 转换后的字节数组
     */
    @JvmOverloads
    fun stringToBytes(text: String, charset: Charset = StandardCharsets.UTF_8): ByteArray {
        return text.toByteArray(charset)
    }

    /**
     * ByteArray 转字符串
     *
     * @param bytes 字节数组
     * @param charset 字符集，默认 UTF-8
     * @return 转换后的字符串
     */
    @JvmOverloads
    fun bytesToString(bytes: ByteArray, charset: Charset = StandardCharsets.UTF_8): String {
        return String(bytes, charset)
    }

    // ==========================================
    // 格式转换 (Hex <-> ByteArray)
    // ==========================================

    /**
     * ByteArray 转 Hex 字符串
     *
     * 将字节数组转换为大写的十六进制字符串表示。
     *
     * @param bytes 字节数组
     * @return Hex 字符串 (例如: "A1B2C3")
     */
    fun bytesToHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        for (j in bytes.indices) {
            val v = bytes[j].toInt() and 0xFF
            hexChars[j * 2] = HEX_ARRAY[v ushr 4]
            hexChars[j * 2 + 1] = HEX_ARRAY[v and 0x0F]
        }
        return String(hexChars)
    }

    /**
     * Hex 字符串转 ByteArray
     *
     * 将十六进制字符串转换为字节数组。
     *
     * @param hex Hex 字符串 (支持带 0x 前缀或空格，会自动清理)
     * @return 字节数组，如果输入无效则抛出异常
     */
    fun hexToBytes(hex: String): ByteArray {
        // 移除 0x 前缀和空格
        val cleanHex = hex.replace("0x", "", ignoreCase = true).replace("\\s".toRegex(), "")
        val len = cleanHex.length
        val data = ByteArray(len / 2)
        for (i in data.indices) {
            val firstIndex = i * 2
            val secondIndex = i * 2 + 1
            val high = cleanHex.substring(firstIndex, firstIndex + 1).toInt(16)
            val low = cleanHex.substring(secondIndex, secondIndex + 1).toInt(16)
            data[i] = ((high shl 4) + low).toByte()
        }
        return data
    }

    // ==========================================
    // 编码转换 (Base64 <-> ByteArray)
    // ==========================================

    /**
     * ByteArray 转 Base64 字符串
     *
     * @param bytes 字节数组
     * @param flags Base64 标志位，默认为 NO_WRAP
     * @return Base64 编码后的字符串
     */
    @JvmOverloads
    fun bytesToBase64(bytes: ByteArray, flags: Int = Base64.NO_WRAP): String {
        return Base64.encodeToString(bytes, flags)
    }

    /**
     * Base64 字符串转 ByteArray
     *
     * @param base64 Base64 字符串
     * @param flags Base64 标志位
     * @return 字节数组，解码失败返回 null
     */
    @JvmOverloads
    fun base64ToBytes(base64: String, flags: Int = Base64.NO_WRAP): ByteArray? {
        return try {
            Base64.decode(base64, flags)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    // ==========================================
    // 数组操作 (合并、截取、填充)
    // ==========================================

    /**
     * 合并多个字节数组
     *
     * 将传入的所有 ByteArray 按顺序合并成一个数组。
     *
     * @param arrays 可变参数数组
     * @return 合并后的字节数组
     */
    fun concat(vararg arrays: ByteArray): ByteArray {
        val totalLength = arrays.sumOf { it.size }
        val result = ByteArray(totalLength)
        var offset = 0
        for (array in arrays) {
            array.copyInto(result, offset)
            offset += array.size
        }
        return result
    }

    /**
     * 截取字节数组片段
     *
     * @param bytes 原数组
     * @param startIndex 起始索引
     * @param length 截取长度，-1 表示截取到末尾
     * @return 截取后的数组，如果参数越界则返回空数组
     */
    fun slice(bytes: ByteArray, startIndex: Int, length: Int = -1): ByteArray {
        return try {
            val actualLength = if (length == -1) bytes.size - startIndex else length
            bytes.copyOfRange(startIndex, startIndex + actualLength)
        } catch (e: IndexOutOfBoundsException) {
            ByteArray(0)
        }
    }

    /**
     * 在数组末尾填充字节
     *
     * 常用于加密算法的 Padding。
     *
     * @param bytes 原数组
     * @param targetLength 目标长度
     * @param padByte 填充的字节，默认为 0x00
     * @return 填充后的数组（如果原数组更长则直接返回原数组）
     */
    @JvmOverloads
    fun pad(bytes: ByteArray, targetLength: Int, padByte: Byte = 0x00): ByteArray {
        return if (bytes.size >= targetLength) {
            bytes
        } else {
            bytes + ByteArray(targetLength - bytes.size) { padByte }
        }
    }

    // ==========================================
    // 比较与哈希
    // ==========================================

    /**
     * 比较两个字节数组是否相等
     *
     * 使用恒定时间比较以防止时序攻击（Timing Attack）。
     *
     * @param a 数组 A
     * @param b 数组 B
     * @return true 如果内容完全一致
     */
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var result = 0
        for (i in a.indices) {
            result = result or (a[i].toInt() xor b[i].toInt())
        }
        return result == 0
    }

    /**
     * 计算字节数组的 MD5 哈希值
     *
     * @param bytes 输入数据
     * @return MD5 哈希值的字节数组
     */
    fun md5(bytes: ByteArray): ByteArray? {
        return try {
            MessageDigest.getInstance("MD5").digest(bytes)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 计算字节数组的 SHA-256 哈希值
     *
     * @param bytes 输入数据
     * @return SHA-256 哈希值的字节数组
     */
    fun sha256(bytes: ByteArray): ByteArray? {
        return try {
            MessageDigest.getInstance("SHA-256").digest(bytes)
        } catch (e: Exception) {
            null
        }
    }

    // ==========================================
    // 辅助工具
    // ==========================================

    /**
     * 将字节数组转换为二进制字符串表示
     *
     * 主要用于调试，查看每一位的值。
     *
     * @param bytes 字节数组
     * @return 二进制字符串，每字节间用空格分隔
     */
    fun bytesToBinaryString(bytes: ByteArray): String {
        return bytes.joinToString(" ") { String.format("%8s", Integer.toBinaryString(it.toInt() and 0xFF)).replace(' ', '0') }
    }
}
