package cn.panda.utils.library

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException

/**
 * 通用哈希计算工具。
 *
 * 提供 MD5、SHA-1、SHA-384、SHA-512 与 SHA-256 摘要计算，支持字节数组、字符串、
 * 文件与输入流，并统一输出小写十六进制字符串。
 *
 * 说明：
 * - [hashHex] 系列使用小写十六进制输出；[digest] 返回原始摘要字节。
 * - 文件与输入流方法读取失败时返回 `null`；输入流由调用方负责关闭，本工具不会关闭它。
 * - MD5 / SHA-1 仅适合校验或兼容旧系统，不应用于安全场景；安全场景请使用 SHA-256 及以上。
 */
object HashUtils {

    /** 支持的哈希算法及对应的 JCA 名称。 */
    enum class Algorithm(val jcaName: String) {
        MD5("MD5"),
        SHA1("SHA-1"),
        SHA256("SHA-256"),
        SHA384("SHA-384"),
        SHA512("SHA-512")
    }

    private const val BUFFER_SIZE = 8192
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    /**
     * 计算字节数组的原始摘要。
     *
     * @param data 输入数据
     * @param algorithm 哈希算法，默认 SHA-256
     * @return 原始摘要字节数组
     */
    @JvmStatic
    @JvmOverloads
    fun digest(data: ByteArray, algorithm: Algorithm = Algorithm.SHA256): ByteArray {
        return newDigest(algorithm).digest(data)
    }

    /**
     * 计算字节数组的小写十六进制哈希值。
     */
    @JvmStatic
    @JvmOverloads
    fun hashHex(data: ByteArray, algorithm: Algorithm = Algorithm.SHA256): String {
        return bytesToHex(digest(data, algorithm))
    }

    /**
     * 计算字符串的小写十六进制哈希值。
     *
     * @param text 源字符串
     * @param algorithm 哈希算法，默认 SHA-256
     * @param charset 字符串编码，默认 UTF-8
     */
    @JvmStatic
    @JvmOverloads
    fun hashHex(
        text: String,
        algorithm: Algorithm = Algorithm.SHA256,
        charset: Charset = StandardCharsets.UTF_8
    ): String {
        return hashHex(text.toByteArray(charset), algorithm)
    }

    /**
     * 计算文件的小写十六进制哈希值。
     *
     * @return 读取失败时返回 `null`
     */
    @JvmStatic
    @JvmOverloads
    fun hashHex(file: File, algorithm: Algorithm = Algorithm.SHA256): String? {
        return try {
            FileInputStream(file).use { input -> hashHex(input, algorithm) }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 计算输入流的小写十六进制哈希值。
     *
     * 注意：本方法不会关闭 [input]，由调用方负责关闭。
     *
     * @return 读取失败时返回 `null`
     */
    @JvmStatic
    @JvmOverloads
    fun hashHex(input: InputStream, algorithm: Algorithm = Algorithm.SHA256): String? {
        return try {
            val digest = newDigest(algorithm)
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
            bytesToHex(digest.digest())
        } catch (e: IOException) {
            null
        }
    }

    // ==================== 常用算法便捷方法 ====================

    @JvmStatic
    fun md5(data: ByteArray): String = hashHex(data, Algorithm.MD5)

    @JvmStatic
    fun md5(text: String): String = hashHex(text, Algorithm.MD5)

    @JvmStatic
    fun md5(file: File): String? = hashHex(file, Algorithm.MD5)

    @JvmStatic
    fun sha1(data: ByteArray): String = hashHex(data, Algorithm.SHA1)

    @JvmStatic
    fun sha1(text: String): String = hashHex(text, Algorithm.SHA1)

    @JvmStatic
    fun sha1(file: File): String? = hashHex(file, Algorithm.SHA1)

    @JvmStatic
    fun sha256(data: ByteArray): String = hashHex(data, Algorithm.SHA256)

    @JvmStatic
    fun sha256(text: String): String = hashHex(text, Algorithm.SHA256)

    @JvmStatic
    fun sha256(file: File): String? = hashHex(file, Algorithm.SHA256)

    @JvmStatic
    fun sha384(data: ByteArray): String = hashHex(data, Algorithm.SHA384)

    @JvmStatic
    fun sha384(text: String): String = hashHex(text, Algorithm.SHA384)

    @JvmStatic
    fun sha384(file: File): String? = hashHex(file, Algorithm.SHA384)

    @JvmStatic
    fun sha512(data: ByteArray): String = hashHex(data, Algorithm.SHA512)

    @JvmStatic
    fun sha512(text: String): String = hashHex(text, Algorithm.SHA512)

    @JvmStatic
    fun sha512(file: File): String? = hashHex(file, Algorithm.SHA512)

    // ==================== 校验 ====================

    /**
     * 校验字节数组的十六进制哈希是否与期望值一致（忽略大小写与首尾空白）。
     */
    @JvmStatic
    @JvmOverloads
    fun verify(
        data: ByteArray,
        expectedHex: String,
        algorithm: Algorithm = Algorithm.SHA256
    ): Boolean {
        return constantTimeEqualsHex(hashHex(data, algorithm), expectedHex)
    }

    /**
     * 校验字符串的十六进制哈希是否与期望值一致（忽略大小写与首尾空白）。
     */
    @JvmStatic
    @JvmOverloads
    fun verify(
        text: String,
        expectedHex: String,
        algorithm: Algorithm = Algorithm.SHA256,
        charset: Charset = StandardCharsets.UTF_8
    ): Boolean {
        return constantTimeEqualsHex(hashHex(text, algorithm, charset), expectedHex)
    }

    /**
     * 校验文件的十六进制哈希是否与期望值一致（忽略大小写与首尾空白）。
     */
    @JvmStatic
    @JvmOverloads
    fun verify(
        file: File,
        expectedHex: String,
        algorithm: Algorithm = Algorithm.SHA256
    ): Boolean {
        val actual = hashHex(file, algorithm) ?: return false
        return constantTimeEqualsHex(actual, expectedHex)
    }

    // ==================== 内部实现 ====================

    private fun newDigest(algorithm: Algorithm): MessageDigest {
        return try {
            MessageDigest.getInstance(algorithm.jcaName)
        } catch (e: NoSuchAlgorithmException) {
            throw IllegalStateException("不支持的哈希算法: ${algorithm.jcaName}", e)
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        var index = 0
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            chars[index++] = HEX_CHARS[value ushr 4]
            chars[index++] = HEX_CHARS[value and 0x0F]
        }
        return String(chars)
    }

    private fun constantTimeEqualsHex(actualHex: String, expectedHex: String): Boolean {
        val expected = expectedHex.trim().lowercase()
        if (actualHex.length != expected.length) return false
        val actualBytes = actualHex.toByteArray(StandardCharsets.US_ASCII)
        val expectedBytes = expected.toByteArray(StandardCharsets.US_ASCII)
        return ByteArrayUtils.constantTimeEquals(actualBytes, expectedBytes)
    }
}
