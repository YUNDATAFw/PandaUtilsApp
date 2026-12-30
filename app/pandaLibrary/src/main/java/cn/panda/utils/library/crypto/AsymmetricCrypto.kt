package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.requireRsaPrivateKey
import cn.panda.utils.library.crypto.internal.requireRsaPublicKey
import java.security.GeneralSecurityException
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * RSA-OAEP 非对称加解密：SHA-256 + MGF1-SHA256。
 *
 * RSA-OAEP 仅用于加密短数据（例如密钥或短口令），最大长度由模数字节数决定：
 * 2048 位 190 字节、3072 位 318 字节、4096 位 446 字节。
 */
object AsymmetricCrypto {
    private const val TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"

    private fun oaepSpec(): OAEPParameterSpec =
        OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)

    @JvmStatic
    fun rsaOaepEncrypt(plaintext: ByteArray, publicKey: PublicKey): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "RSA-OAEP encryption failed") {
            val rsa = requireRsaPublicKey(publicKey)
            val keyBytes = (rsa.modulus.bitLength() + 7) / 8
            val maxPlaintext = keyBytes - 2 * 32 - 2
            if (plaintext.size > maxPlaintext) {
                fail(
                    CryptoErrorCode.PAYLOAD_TOO_LARGE,
                    "RSA-OAEP plaintext is too large: max $maxPlaintext bytes for this key"
                )
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.ENCRYPT_MODE, rsa, oaepSpec(), SecureRandom())
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.INVALID_KEY, "Invalid RSA public key")
            }
            cipher.doFinal(plaintext)
        }

    @JvmStatic
    fun rsaOaepDecrypt(ciphertext: ByteArray, privateKey: PrivateKey): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "RSA-OAEP decryption failed") {
            val rsa = requireRsaPrivateKey(privateKey)
            val keyBytes = (rsa.modulus.bitLength() + 7) / 8
            if (ciphertext.isEmpty() || ciphertext.size != keyBytes) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "RSA-OAEP decryption failed")
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.DECRYPT_MODE, rsa, oaepSpec())
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.INVALID_KEY, "Invalid RSA private key")
            }
            try {
                cipher.doFinal(ciphertext)
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "RSA-OAEP decryption failed")
            }
        }
}
