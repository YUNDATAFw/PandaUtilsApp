package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.hmacKeyBytes
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** HMAC-SHA256 计算与常量时间校验。 */
object HmacHelper {

    @JvmStatic
    fun hmacSha256(key: SecretKey, data: ByteArray): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.MAC_FAILED, "HMAC calculation failed") {
            withMac(key) { mac -> mac.doFinal(data) }
        }

    @JvmStatic
    fun hmacSha256File(key: SecretKey, file: File): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.MAC_FAILED, "HMAC file calculation failed") {
            FileInputStream(file).use { input -> hmacWithStream(key, input) }
        }

    /** 不关闭传入的输入流。 */
    @JvmStatic
    fun hmacSha256Stream(key: SecretKey, input: InputStream): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.MAC_FAILED, "HMAC stream calculation failed") {
            hmacWithStream(key, input)
        }

    @JvmStatic
    fun verifySha256(key: SecretKey, data: ByteArray, expected: ByteArray): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.MAC_FAILED, "HMAC verification failed") {
            val actual = withMac(key) { mac -> mac.doFinal(data) }
            MessageDigest.isEqual(expected, actual)
        }

    @JvmStatic
    fun verifySha256File(key: SecretKey, file: File, expected: ByteArray): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.MAC_FAILED, "HMAC file verification failed") {
            val actual = FileInputStream(file).use { input -> hmacWithStream(key, input) }
            MessageDigest.isEqual(expected, actual)
        }

    /** 不关闭传入的输入流。 */
    @JvmStatic
    fun verifySha256Stream(key: SecretKey, input: InputStream, expected: ByteArray): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.MAC_FAILED, "HMAC stream verification failed") {
            val actual = hmacWithStream(key, input)
            MessageDigest.isEqual(expected, actual)
        }

    private fun hmacWithStream(key: SecretKey, input: InputStream): ByteArray =
        withMac(key) { mac ->
            val buffer = ByteArray(CryptoConstants.FILE_CHUNK_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) mac.update(buffer, 0, read)
            }
            mac.doFinal()
        }

    private inline fun <T> withMac(key: SecretKey, block: (Mac) -> T): T {
        val keyBytes = hmacKeyBytes(key)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
            return block(mac)
        } finally {
            keyBytes.fill(0)
        }
    }
}
