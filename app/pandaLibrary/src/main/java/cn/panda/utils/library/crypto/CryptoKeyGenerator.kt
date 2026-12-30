package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.randomBytes
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** AES / HMAC / RSA / EC 随机密钥生成。 */
object CryptoKeyGenerator {

    @JvmStatic
    @JvmOverloads
    fun generateAesKey(keySizeBits: Int = CryptoConstants.DEFAULT_AES_BITS): CryptoResult<SecretKey> =
        cryptoCall(CryptoErrorCode.KEY_GENERATION_FAILED, "AES key generation failed") {
            if (keySizeBits != 128 && keySizeBits != 256) {
                fail(CryptoErrorCode.INVALID_ARGUMENT, "AES key size must be 128 or 256 bits")
            }
            val generator = KeyGenerator.getInstance("AES")
            generator.init(keySizeBits, SecureRandom())
            generator.generateKey()
        }

    @JvmStatic
    @JvmOverloads
    fun generateHmacKey(keySizeBits: Int = CryptoConstants.DEFAULT_HMAC_BITS): CryptoResult<SecretKey> =
        cryptoCall(CryptoErrorCode.KEY_GENERATION_FAILED, "HMAC key generation failed") {
            if (keySizeBits < CryptoConstants.MIN_HMAC_BITS || keySizeBits > CryptoConstants.MAX_HMAC_BITS ||
                keySizeBits % 8 != 0
            ) {
                fail(CryptoErrorCode.INVALID_ARGUMENT, "HMAC key size must be 128..512 bits and a multiple of 8")
            }
            SecretKeySpec(randomBytes(keySizeBits / 8), "HmacSHA256")
        }

    @JvmStatic
    @JvmOverloads
    fun generateRsaKeyPair(keySizeBits: Int = CryptoConstants.DEFAULT_RSA_BITS): CryptoResult<KeyPair> =
        cryptoCall(CryptoErrorCode.KEY_GENERATION_FAILED, "RSA key pair generation failed") {
            if (keySizeBits != 2048 && keySizeBits != 3072 && keySizeBits != 4096) {
                fail(CryptoErrorCode.INVALID_ARGUMENT, "RSA key size must be 2048, 3072 or 4096 bits")
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(keySizeBits, SecureRandom())
            generator.generateKeyPair()
        }

    @JvmStatic
    @JvmOverloads
    fun generateEcKeyPair(curve: EcCurve = EcCurve.P256): CryptoResult<KeyPair> =
        cryptoCall(CryptoErrorCode.KEY_GENERATION_FAILED, "EC key pair generation failed") {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec(curve.jcaName), SecureRandom())
            generator.generateKeyPair()
        }
}
