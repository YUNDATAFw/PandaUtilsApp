package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.cryptoCall
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest

/** SHA-256 / SHA-512 摘要工具，支持字节数组、文件和输入流。 */
object DigestHelper {

    @JvmStatic
    fun digest(algorithm: DigestAlgorithm, data: ByteArray): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DIGEST_FAILED, "Digest failed") {
            MessageDigest.getInstance(algorithm.jcaName).digest(data)
        }

    @JvmStatic
    fun digestFile(algorithm: DigestAlgorithm, file: File): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DIGEST_FAILED, "File digest failed") {
            FileInputStream(file).use { input ->
                digestWithStream(algorithm, input)
            }
        }

    /** 不关闭传入的输入流。 */
    @JvmStatic
    fun digestStream(algorithm: DigestAlgorithm, input: InputStream): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DIGEST_FAILED, "Stream digest failed") {
            digestWithStream(algorithm, input)
        }

    /** 使用常量时间比较校验摘要，长度不匹配或内容不一致均返回 Success(false)。 */
    @JvmStatic
    fun verify(algorithm: DigestAlgorithm, data: ByteArray, expected: ByteArray): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.DIGEST_FAILED, "Digest verification failed") {
            val actual = MessageDigest.getInstance(algorithm.jcaName).digest(data)
            MessageDigest.isEqual(expected, actual)
        }

    /** 校验文件摘要；文件读取失败返回 IO_ERROR。 */
    @JvmStatic
    fun verifyFile(algorithm: DigestAlgorithm, file: File, expected: ByteArray): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.DIGEST_FAILED, "File digest verification failed") {
            FileInputStream(file).use { input ->
                val actual = digestWithStream(algorithm, input)
                MessageDigest.isEqual(expected, actual)
            }
        }

    /** 校验流摘要；不关闭传入的输入流。 */
    @JvmStatic
    fun verifyStream(algorithm: DigestAlgorithm, input: InputStream, expected: ByteArray): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.DIGEST_FAILED, "Stream digest verification failed") {
            val actual = digestWithStream(algorithm, input)
            MessageDigest.isEqual(expected, actual)
        }

    private fun digestWithStream(algorithm: DigestAlgorithm, input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance(algorithm.jcaName)
        val buffer = ByteArray(CryptoConstants.FILE_CHUNK_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return digest.digest()
    }
}
