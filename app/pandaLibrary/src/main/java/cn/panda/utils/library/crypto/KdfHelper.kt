package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.KdfInternals
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.passwordToUtf8
import cn.panda.utils.library.crypto.internal.randomBytes
import cn.panda.utils.library.crypto.internal.validateIterations
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** PBKDF2-HMAC-SHA256 密钥派生工具。 */
object KdfHelper {

    @JvmStatic
    @JvmOverloads
    fun deriveKeyBytes(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        keySizeBits: Int = 256
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.INVALID_ARGUMENT, "PBKDF2 key derivation failed") {
            if (password.isEmpty()) fail(CryptoErrorCode.INVALID_ARGUMENT, "Password must not be empty")
            validateIterations(iterations)
            validateDerivedKeyBits(keySizeBits)
            validateSalt(salt)
            val passwordBytes = passwordToUtf8(password)
            try {
                KdfInternals.pbkdf2HmacSha256(passwordBytes, salt, iterations, keySizeBits / 8)
            } finally {
                passwordBytes.fill(0)
            }
        }

    @JvmStatic
    @JvmOverloads
    fun deriveKeyBytes(
        password: String,
        salt: ByteArray,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        keySizeBits: Int = 256
    ): CryptoResult<ByteArray> {
        val chars = password.toCharArray()
        return try {
            deriveKeyBytes(chars, salt, iterations, keySizeBits)
        } finally {
            chars.fill('\u0000')
        }
    }

    @JvmStatic
    @JvmOverloads
    fun deriveAesKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        keySizeBits: Int = 256
    ): CryptoResult<SecretKey> {
        if (keySizeBits != 128 && keySizeBits != 256) {
            return CryptoResult.failure(CryptoErrorCode.INVALID_ARGUMENT, "AES key size must be 128 or 256 bits")
        }
        return when (val result = deriveKeyBytes(password, salt, iterations, keySizeBits)) {
            is CryptoResult.Success -> {
                val bytes = result.value
                try {
                    CryptoResult.Success(SecretKeySpec(bytes, "AES") as SecretKey)
                } finally {
                    bytes.fill(0)
                }
            }
            is CryptoResult.Failure -> result
        }
    }

    @JvmStatic
    @JvmOverloads
    fun deriveAesKey(
        password: String,
        salt: ByteArray,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        keySizeBits: Int = 256
    ): CryptoResult<SecretKey> {
        val chars = password.toCharArray()
        return try {
            deriveAesKey(chars, salt, iterations, keySizeBits)
        } finally {
            chars.fill('\u0000')
        }
    }

    @JvmStatic
    @JvmOverloads
    fun generateSalt(size: Int = CryptoConstants.SALT_BYTES): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.INVALID_ARGUMENT, "Salt generation failed") {
            if (size !in CryptoConstants.MIN_SALT_BYTES..CryptoConstants.MAX_SALT_BYTES) {
                fail(
                    CryptoErrorCode.INVALID_ARGUMENT,
                    "Salt size must be between ${CryptoConstants.MIN_SALT_BYTES} and ${CryptoConstants.MAX_SALT_BYTES} bytes"
                )
            }
            randomBytes(size)
        }

    private fun validateDerivedKeyBits(keySizeBits: Int) {
        if (keySizeBits < CryptoConstants.MIN_DERIVED_KEY_BITS ||
            keySizeBits > CryptoConstants.MAX_DERIVED_KEY_BITS ||
            keySizeBits % 8 != 0
        ) {
            fail(
                CryptoErrorCode.INVALID_ARGUMENT,
                "Derived key size must be ${CryptoConstants.MIN_DERIVED_KEY_BITS}..${CryptoConstants.MAX_DERIVED_KEY_BITS} bits and a multiple of 8"
            )
        }
    }

    private fun validateSalt(salt: ByteArray) {
        if (salt.size !in CryptoConstants.MIN_SALT_BYTES..CryptoConstants.MAX_SALT_BYTES) {
            fail(
                CryptoErrorCode.INVALID_ARGUMENT,
                "Salt size must be between ${CryptoConstants.MIN_SALT_BYTES} and ${CryptoConstants.MAX_SALT_BYTES} bytes"
            )
        }
    }
}
