package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.CryptoEnvelope
import cn.panda.utils.library.crypto.internal.EnvelopeAlgorithm
import cn.panda.utils.library.crypto.internal.EnvelopeKdf
import cn.panda.utils.library.crypto.internal.KdfInternals
import cn.panda.utils.library.crypto.internal.StreamFileCrypto
import cn.panda.utils.library.crypto.internal.aesKeyBytes
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.randomBytes
import cn.panda.utils.library.crypto.internal.requirePasswordBytes
import cn.panda.utils.library.crypto.internal.validateAad
import cn.panda.utils.library.crypto.internal.validateIterations
import cn.panda.utils.library.crypto.internal.withAtomicOutput
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.MessageDigest
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 对称加解密入口：AES-GCM、AES-CBC-HMAC-SHA256、PBKDF2 口令加密及流式文件加解密。
 *
 * 单条消息返回 "PDCR1." 开头的自描述信封；文件使用 PNDF1 分块流式格式。
 */
object SymmetricCrypto {

    // ==================== 单条消息：密钥模式 ====================

    @JvmStatic
    @JvmOverloads
    fun encrypt(
        plaintext: ByteArray,
        key: SecretKey,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        aad: ByteArray? = null
    ): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "Encryption failed") {
            validateAad(aad)
            val keyBytes = aesKeyBytes(key, algorithm)
            try {
                encryptMessage(
                    plaintext = plaintext,
                    keyBytes = keyBytes,
                    algorithm = algorithm,
                    kdf = EnvelopeKdf.NONE,
                    salt = ByteArray(0),
                    iterations = 0,
                    aad = aad
                )
            } finally {
                keyBytes.fill(0)
            }
        }

    @JvmStatic
    @JvmOverloads
    fun decrypt(
        envelope: String,
        key: SecretKey,
        aad: ByteArray? = null
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed") {
            validateAad(aad)
            val parsed = CryptoEnvelope.decode(envelope)
            if (parsed.algorithm.isKeystore) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Keystore envelope requires AndroidKeyStoreHelper")
            }
            if (parsed.kdf != EnvelopeKdf.NONE) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Envelope is password-protected; use decryptWithPassword")
            }
            val algorithm = parsed.algorithm.symmetric
                ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported symmetric algorithm")
            val keyBytes = aesKeyBytes(key, algorithm)
            try {
                decryptMessage(parsed, keyBytes, aad)
            } finally {
                keyBytes.fill(0)
            }
        }

    // ==================== 单条消息：口令模式 ====================

    @JvmStatic
    @JvmOverloads
    fun encryptWithPassword(
        plaintext: ByteArray,
        password: CharArray,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        aad: ByteArray? = null
    ): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "Password encryption failed") {
            validateAad(aad)
            validateIterations(iterations)
            val passwordBytes = requirePasswordBytes(password)
            val salt = randomBytes(CryptoConstants.SALT_BYTES)
            try {
                val masterKey = KdfInternals.pbkdf2HmacSha256(
                    password = passwordBytes,
                    salt = salt,
                    iterations = iterations,
                    outputLengthBytes = algorithm.keyBytes
                )
                try {
                    encryptMessage(
                        plaintext = plaintext,
                        keyBytes = masterKey,
                        algorithm = algorithm,
                        kdf = EnvelopeKdf.PBKDF2_HMAC_SHA256,
                        salt = salt,
                        iterations = iterations,
                        aad = aad
                    )
                } finally {
                    masterKey.fill(0)
                }
            } finally {
                passwordBytes.fill(0)
            }
        }

    @JvmStatic
    @JvmOverloads
    fun encryptWithPassword(
        plaintext: ByteArray,
        password: String,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        aad: ByteArray? = null
    ): CryptoResult<String> = withStringPassword(password) { chars ->
        encryptWithPassword(plaintext, chars, algorithm, iterations, aad)
    }

    @JvmStatic
    @JvmOverloads
    fun decryptWithPassword(
        envelope: String,
        password: CharArray,
        aad: ByteArray? = null
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "Password decryption failed") {
            validateAad(aad)
            val parsed = CryptoEnvelope.decode(envelope)
            if (parsed.algorithm.isKeystore) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Keystore envelope requires AndroidKeyStoreHelper")
            }
            if (parsed.kdf != EnvelopeKdf.PBKDF2_HMAC_SHA256) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Envelope is not password-protected")
            }
            val algorithm = parsed.algorithm.symmetric
                ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported symmetric algorithm")
            val passwordBytes = requirePasswordBytes(password)
            try {
                val masterKey = KdfInternals.pbkdf2HmacSha256(
                    password = passwordBytes,
                    salt = parsed.salt,
                    iterations = parsed.iterations,
                    outputLengthBytes = algorithm.keyBytes
                )
                try {
                    decryptMessage(parsed, masterKey, aad)
                } finally {
                    masterKey.fill(0)
                }
            } finally {
                passwordBytes.fill(0)
            }
        }

    @JvmStatic
    @JvmOverloads
    fun decryptWithPassword(
        envelope: String,
        password: String,
        aad: ByteArray? = null
    ): CryptoResult<ByteArray> = withStringPassword(password) { chars ->
        decryptWithPassword(envelope, chars, aad)
    }

    // ==================== 文件：密钥模式 ====================

    @JvmStatic
    @JvmOverloads
    fun encryptFile(
        source: File,
        target: File,
        key: SecretKey,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        aad: ByteArray? = null,
        compress: Boolean = false
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "File encryption failed") {
            withAtomicOutput(source, target) { temp ->
                FileInputStream(source).use { input ->
                    FileOutputStream(temp).use { output ->
                        StreamFileCrypto.encryptWithKey(input, output, key, algorithm, aad, compress)
                    }
                }
            }
        }

    @JvmStatic
    @JvmOverloads
    fun decryptFile(
        source: File,
        target: File,
        key: SecretKey,
        aad: ByteArray? = null
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "File decryption failed") {
            withAtomicOutput(source, target) { temp ->
                FileInputStream(source).use { input ->
                    FileOutputStream(temp).use { output ->
                        StreamFileCrypto.decryptWithKey(input, output, key, aad)
                    }
                }
            }
        }

    // ==================== 文件：口令模式 ====================

    @JvmStatic
    @JvmOverloads
    fun encryptFileWithPassword(
        source: File,
        target: File,
        password: CharArray,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        aad: ByteArray? = null,
        compress: Boolean = false
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "Password file encryption failed") {
            withAtomicOutput(source, target) { temp ->
                FileInputStream(source).use { input ->
                    FileOutputStream(temp).use { output ->
                        StreamFileCrypto.encryptWithPassword(
                            input, output, password, algorithm, iterations, aad, compress
                        )
                    }
                }
            }
        }

    @JvmStatic
    @JvmOverloads
    fun encryptFileWithPassword(
        source: File,
        target: File,
        password: String,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        aad: ByteArray? = null,
        compress: Boolean = false
    ): CryptoResult<Unit> = withStringPassword(password) { chars ->
        encryptFileWithPassword(source, target, chars, algorithm, iterations, aad, compress)
    }

    @JvmStatic
    @JvmOverloads
    fun decryptFileWithPassword(
        source: File,
        target: File,
        password: CharArray,
        aad: ByteArray? = null
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "Password file decryption failed") {
            withAtomicOutput(source, target) { temp ->
                FileInputStream(source).use { input ->
                    FileOutputStream(temp).use { output ->
                        StreamFileCrypto.decryptWithPassword(input, output, password, aad)
                    }
                }
            }
        }

    @JvmStatic
    @JvmOverloads
    fun decryptFileWithPassword(
        source: File,
        target: File,
        password: String,
        aad: ByteArray? = null
    ): CryptoResult<Unit> = withStringPassword(password) { chars ->
        decryptFileWithPassword(source, target, chars, aad)
    }

    // ==================== 流：密钥模式 ====================

    @JvmStatic
    @JvmOverloads
    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        aad: ByteArray? = null,
        compress: Boolean = false
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "Stream encryption failed") {
            StreamFileCrypto.encryptWithKey(input, output, key, algorithm, aad, compress)
        }

    @JvmStatic
    @JvmOverloads
    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
        aad: ByteArray? = null
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "Stream decryption failed") {
            StreamFileCrypto.decryptWithKey(input, output, key, aad)
        }

    // ==================== 流：口令模式 ====================

    @JvmStatic
    @JvmOverloads
    fun encryptStreamWithPassword(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        aad: ByteArray? = null,
        compress: Boolean = false
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "Password stream encryption failed") {
            StreamFileCrypto.encryptWithPassword(
                input, output, password, algorithm, iterations, aad, compress
            )
        }

    @JvmStatic
    @JvmOverloads
    fun encryptStreamWithPassword(
        input: InputStream,
        output: OutputStream,
        password: String,
        algorithm: SymmetricAlgorithm = SymmetricAlgorithm.AES_256_GCM,
        iterations: Int = CryptoConstants.DEFAULT_PBKDF2_ITERATIONS,
        aad: ByteArray? = null,
        compress: Boolean = false
    ): CryptoResult<Unit> = withStringPassword(password) { chars ->
        encryptStreamWithPassword(input, output, chars, algorithm, iterations, aad, compress)
    }

    @JvmStatic
    @JvmOverloads
    fun decryptStreamWithPassword(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        aad: ByteArray? = null
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "Password stream decryption failed") {
            StreamFileCrypto.decryptWithPassword(input, output, password, aad)
        }

    @JvmStatic
    @JvmOverloads
    fun decryptStreamWithPassword(
        input: InputStream,
        output: OutputStream,
        password: String,
        aad: ByteArray? = null
    ): CryptoResult<Unit> = withStringPassword(password) { chars ->
        decryptStreamWithPassword(input, output, chars, aad)
    }

    // ==================== 单条消息内部实现 ====================

    private fun encryptMessage(
        plaintext: ByteArray,
        keyBytes: ByteArray,
        algorithm: SymmetricAlgorithm,
        kdf: EnvelopeKdf,
        salt: ByteArray,
        iterations: Int,
        aad: ByteArray?
    ): String {
        if (plaintext.size > CryptoConstants.MAX_MESSAGE_BYTES) {
            fail(
                CryptoErrorCode.PAYLOAD_TOO_LARGE,
                "Plaintext exceeds ${CryptoConstants.MAX_MESSAGE_BYTES} bytes; use file encryption for large data"
            )
        }
        validateAad(aad)
        if (keyBytes.size != algorithm.keyBytes) {
            fail(CryptoErrorCode.INVALID_KEY, "Key length does not match ${algorithm.name}")
        }
        val envelopeAlgorithm = EnvelopeAlgorithm.fromSymmetric(algorithm)
        val iv = randomBytes(envelopeAlgorithm.ivBytes)
        val header = CryptoEnvelope(envelopeAlgorithm, kdf, iterations, salt, iv, ByteArray(0), ByteArray(0))
        val headerBytes = header.headerBytes()

        return if (algorithm.isAead) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(CryptoConstants.GCM_TAG_BITS, iv)
            )
            cipher.updateAAD(CryptoEnvelope.buildGcmAad(headerBytes, aad))
            val ciphertextWithTag = cipher.doFinal(plaintext)
            val ciphertextLength = ciphertextWithTag.size - CryptoConstants.GCM_TAG_BYTES
            if (ciphertextLength < 0) {
                fail(CryptoErrorCode.ENCRYPTION_FAILED, "Encryption failed")
            }
            val ciphertext = ciphertextWithTag.copyOfRange(0, ciphertextLength)
            val tag = ciphertextWithTag.copyOfRange(ciphertextLength, ciphertextWithTag.size)
            CryptoEnvelope(envelopeAlgorithm, kdf, iterations, salt, iv, ciphertext, tag).toText()
        } else {
            val subkeys = KdfInternals.deriveCbcSubkeys(keyBytes, algorithm.keyBytes)
            val encKey = subkeys.first
            val macKey = subkeys.second
            try {
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(encKey, "AES"),
                    IvParameterSpec(iv)
                )
                val ciphertext = cipher.doFinal(plaintext)
                val tag = KdfInternals.hmacSha256Raw(
                    macKey,
                    CryptoEnvelope.buildCbcMacInput(headerBytes, ciphertext, aad)
                )
                CryptoEnvelope(envelopeAlgorithm, kdf, iterations, salt, iv, ciphertext, tag).toText()
            } finally {
                encKey.fill(0)
                macKey.fill(0)
            }
        }
    }

    private fun decryptMessage(
        envelope: CryptoEnvelope,
        keyBytes: ByteArray,
        aad: ByteArray?
    ): ByteArray {
        val envelopeAlgorithm = envelope.algorithm
        val algorithm = envelopeAlgorithm.symmetric
            ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported symmetric algorithm")
        if (keyBytes.size != algorithm.keyBytes) {
            fail(CryptoErrorCode.INVALID_KEY, "Key length does not match ${algorithm.name}")
        }
        return if (algorithm.isAead) {
            decryptGcm(envelope, keyBytes, aad)
        } else {
            decryptCbc(envelope, keyBytes, aad)
        }
    }

    private fun decryptGcm(
        envelope: CryptoEnvelope,
        keyBytes: ByteArray,
        aad: ByteArray?
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val combined = ByteArray(envelope.ciphertext.size + envelope.tag.size)
        System.arraycopy(envelope.ciphertext, 0, combined, 0, envelope.ciphertext.size)
        System.arraycopy(envelope.tag, 0, combined, envelope.ciphertext.size, envelope.tag.size)
        return try {
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(CryptoConstants.GCM_TAG_BITS, envelope.iv)
            )
            cipher.updateAAD(envelope.gcmAad(aad))
            cipher.doFinal(combined)
        } catch (e: AEADBadTagException) {
            fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
        } catch (e: BadPaddingException) {
            fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
        } catch (e: InvalidKeyException) {
            fail(CryptoErrorCode.INVALID_KEY, "Invalid AES key")
        } catch (e: GeneralSecurityException) {
            fail(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed")
        }
    }

    private fun decryptCbc(
        envelope: CryptoEnvelope,
        keyBytes: ByteArray,
        aad: ByteArray?
    ): ByteArray {
        val algorithm = envelope.algorithm.symmetric
            ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported symmetric algorithm")
        val subkeys = KdfInternals.deriveCbcSubkeys(keyBytes, algorithm.keyBytes)
        val encKey = subkeys.first
        val macKey = subkeys.second
        try {
            val expectedTag = KdfInternals.hmacSha256Raw(macKey, envelope.cbcMacInput(aad))
            if (!MessageDigest.isEqual(expectedTag, envelope.tag)) {
                fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            return try {
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(encKey, "AES"),
                    IvParameterSpec(envelope.iv)
                )
                cipher.doFinal(envelope.ciphertext)
            } catch (e: BadPaddingException) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed")
            } catch (e: IllegalBlockSizeException) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed")
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed")
            }
        } finally {
            encKey.fill(0)
            macKey.fill(0)
        }
    }

    private inline fun <T> withStringPassword(
        password: String,
        block: (CharArray) -> CryptoResult<T>
    ): CryptoResult<T> {
        val chars = password.toCharArray()
        return try {
            block(chars)
        } finally {
            chars.fill('\u0000')
        }
    }
}
