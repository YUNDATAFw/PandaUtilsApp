package cn.panda.utils.library.crypto.keystore

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.CryptoResult
import cn.panda.utils.library.crypto.EcCurve
import cn.panda.utils.library.crypto.SignatureAlgorithm
import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.CryptoEnvelope
import cn.panda.utils.library.crypto.internal.EnvelopeAlgorithm
import cn.panda.utils.library.crypto.internal.EnvelopeKdf
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.validateAad
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.PrivateKey
import java.security.Signature
import java.security.SignatureException
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore 可选子模块：按别名管理 AES-GCM 密钥与 EC 签名密钥。
 *
 * - 密钥只存在于 Android Keystore 中（受应用 UID 隔离），不导出私钥。
 * - 生成别名时若别名已存在返回 KEY_ALREADY_EXISTS，不自动覆盖。
 * - 默认不强制 StrongBox；requireStrongBox=true 且设备不支持时返回 STRONGBOX_UNAVAILABLE。
 */
object AndroidKeyStoreHelper {
    private const val PROVIDER = "AndroidKeyStore"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BYTES = 16
    private const val MAX_ALIAS_LENGTH = 128

    @JvmStatic
    fun isAvailable(): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Android Keystore unavailable") {
            loadKeyStore()
            true
        }

    @JvmStatic
    fun containsAlias(alias: String): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Unable to query Keystore alias") {
            validateAlias(alias)
            loadKeyStore().containsAlias(alias)
        }

    @JvmStatic
    @JvmOverloads
    fun generateAesKey(
        alias: String,
        keySizeBits: Int = CryptoConstants.DEFAULT_AES_BITS,
        requireStrongBox: Boolean = false
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.KEY_GENERATION_FAILED, "AES Keystore key generation failed") {
            validateAlias(alias)
            if (keySizeBits != 128 && keySizeBits != 256) {
                fail(CryptoErrorCode.INVALID_ARGUMENT, "AES key size must be 128 or 256 bits")
            }
            val keyStore = loadKeyStore()
            if (keyStore.containsAlias(alias)) {
                fail(CryptoErrorCode.KEY_ALREADY_EXISTS, "Keystore alias already exists: $alias")
            }
            if (requireStrongBox && Build.VERSION.SDK_INT < 28) {
                fail(CryptoErrorCode.STRONGBOX_UNAVAILABLE, "StrongBox requires Android 9 (API 28) or higher")
            }
            val builder = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(keySizeBits)
            if (requireStrongBox && Build.VERSION.SDK_INT >= 28) {
                builder.setIsStrongBoxBacked(true)
            }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            try {
                generator.init(builder.build())
                generator.generateKey()
            } catch (e: Exception) {
                if (requireStrongBox) {
                    fail(CryptoErrorCode.STRONGBOX_UNAVAILABLE, "StrongBox is unavailable on this device")
                }
                throw e
            }
            Unit
        }

    @JvmStatic
    @JvmOverloads
    fun generateEcSigningKey(
        alias: String,
        curve: EcCurve = EcCurve.P256,
        requireStrongBox: Boolean = false
    ): CryptoResult<Unit> =
        cryptoCall(CryptoErrorCode.KEY_GENERATION_FAILED, "EC Keystore key generation failed") {
            validateAlias(alias)
            val keyStore = loadKeyStore()
            if (keyStore.containsAlias(alias)) {
                fail(CryptoErrorCode.KEY_ALREADY_EXISTS, "Keystore alias already exists: $alias")
            }
            if (requireStrongBox && Build.VERSION.SDK_INT < 28) {
                fail(CryptoErrorCode.STRONGBOX_UNAVAILABLE, "StrongBox requires Android 9 (API 28) or higher")
            }
            val builder = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec(curve.jcaName))
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384)
            if (requireStrongBox && Build.VERSION.SDK_INT >= 28) {
                builder.setIsStrongBoxBacked(true)
            }
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
            try {
                generator.initialize(builder.build())
                generator.generateKeyPair()
            } catch (e: Exception) {
                if (requireStrongBox) {
                    fail(CryptoErrorCode.STRONGBOX_UNAVAILABLE, "StrongBox is unavailable on this device")
                }
                throw e
            }
            Unit
        }

    @JvmStatic
    @JvmOverloads
    fun encrypt(
        alias: String,
        plaintext: ByteArray,
        aad: ByteArray? = null
    ): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.ENCRYPTION_FAILED, "Keystore encryption failed") {
            validateAlias(alias)
            validateAad(aad)
            if (plaintext.size > CryptoConstants.MAX_MESSAGE_BYTES) {
                fail(CryptoErrorCode.PAYLOAD_TOO_LARGE, "Plaintext is too large for a single Keystore message")
            }
            val key = loadAesKey(alias)
            val envelopeAlgorithm = EnvelopeAlgorithm.ANDROID_KEYSTORE_AES_GCM
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv: ByteArray
            val ciphertextWithTag: ByteArray
            try {
                // Android Keystore 默认要求由系统生成加密 IV，因此先 init 再读取 cipher.iv。
                cipher.init(Cipher.ENCRYPT_MODE, key)
                iv = cipher.iv ?: fail(CryptoErrorCode.ENCRYPTION_FAILED, "Keystore did not provide an IV")
                if (iv.size != GCM_IV_BYTES) {
                    fail(CryptoErrorCode.ENCRYPTION_FAILED, "Unexpected Keystore IV length")
                }
                val header = CryptoEnvelope(
                    envelopeAlgorithm, EnvelopeKdf.NONE, 0, ByteArray(0), iv, ByteArray(0), ByteArray(0)
                ).headerBytes()
                cipher.updateAAD(CryptoEnvelope.buildGcmAad(header, aad))
                ciphertextWithTag = cipher.doFinal(plaintext)
            } catch (e: KeyPermanentlyInvalidatedException) {
                fail(CryptoErrorCode.KEY_INVALIDATED, "Keystore key was permanently invalidated")
            } catch (e: UserNotAuthenticatedException) {
                fail(CryptoErrorCode.KEY_USER_NOT_AUTHENTICATED, "Keystore key requires user authentication")
            } catch (e: InvalidKeyException) {
                fail(CryptoErrorCode.INVALID_KEY, "Keystore key cannot be used for AES-GCM")
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.ENCRYPTION_FAILED, "Keystore encryption failed")
            }
            val ciphertextLength = ciphertextWithTag.size - GCM_TAG_BYTES
            if (ciphertextLength < 0) {
                fail(CryptoErrorCode.ENCRYPTION_FAILED, "Keystore encryption failed")
            }
            val ciphertext = ciphertextWithTag.copyOfRange(0, ciphertextLength)
            val tag = ciphertextWithTag.copyOfRange(ciphertextLength, ciphertextWithTag.size)
            CryptoEnvelope(
                envelopeAlgorithm, EnvelopeKdf.NONE, 0, ByteArray(0), iv, ciphertext, tag
            ).toText()
        }

    @JvmStatic
    @JvmOverloads
    fun decrypt(
        alias: String,
        envelope: String,
        aad: ByteArray? = null
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.DECRYPTION_FAILED, "Keystore decryption failed") {
            validateAlias(alias)
            validateAad(aad)
            val parsed = CryptoEnvelope.decode(envelope)
            if (parsed.algorithm != EnvelopeAlgorithm.ANDROID_KEYSTORE_AES_GCM) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Envelope was not encrypted with Android Keystore")
            }
            val key = loadAesKey(alias)
            val combined = ByteArray(parsed.ciphertext.size + parsed.tag.size)
            System.arraycopy(parsed.ciphertext, 0, combined, 0, parsed.ciphertext.size)
            System.arraycopy(parsed.tag, 0, combined, parsed.ciphertext.size, parsed.tag.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            try {
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(GCM_TAG_BITS, parsed.iv)
                )
                cipher.updateAAD(parsed.gcmAad(aad))
                cipher.doFinal(combined)
            } catch (e: KeyPermanentlyInvalidatedException) {
                fail(CryptoErrorCode.KEY_INVALIDATED, "Keystore key was permanently invalidated")
            } catch (e: UserNotAuthenticatedException) {
                fail(CryptoErrorCode.KEY_USER_NOT_AUTHENTICATED, "Keystore key requires user authentication")
            } catch (e: javax.crypto.AEADBadTagException) {
                fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
            } catch (e: javax.crypto.BadPaddingException) {
                fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
            } catch (e: InvalidKeyException) {
                fail(CryptoErrorCode.INVALID_KEY, "Keystore key cannot be used for AES-GCM")
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "Keystore decryption failed")
            }
        }

    @JvmStatic
    @JvmOverloads
    fun sign(
        alias: String,
        data: ByteArray,
        algorithm: SignatureAlgorithm = SignatureAlgorithm.ECDSA_SHA256
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "Keystore signing failed") {
            validateAlias(alias)
            if (algorithm != SignatureAlgorithm.ECDSA_SHA256 && algorithm != SignatureAlgorithm.ECDSA_SHA384) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Keystore signing supports ECDSA only")
            }
            val keyStore = loadKeyStore()
            val key = try {
                keyStore.getKey(alias, null)
            } catch (e: UnrecoverableKeyException) {
                fail(CryptoErrorCode.KEY_INVALIDATED, "Keystore key is unrecoverable")
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Unable to read Keystore key")
            }
            if (key == null) fail(CryptoErrorCode.KEY_NOT_FOUND, "Keystore alias not found: $alias")
            if (key !is PrivateKey) fail(CryptoErrorCode.INVALID_KEY, "Keystore alias is not a signing key")
            val signature = Signature.getInstance(algorithm.jcaName)
            try {
                signature.initSign(key)
                signature.update(data)
                signature.sign()
            } catch (e: KeyPermanentlyInvalidatedException) {
                fail(CryptoErrorCode.KEY_INVALIDATED, "Keystore key was permanently invalidated")
            } catch (e: UserNotAuthenticatedException) {
                fail(CryptoErrorCode.KEY_USER_NOT_AUTHENTICATED, "Keystore key requires user authentication")
            } catch (e: InvalidKeyException) {
                fail(CryptoErrorCode.INVALID_KEY, "Keystore key cannot be used with ${algorithm.name}")
            } catch (e: SignatureException) {
                fail(CryptoErrorCode.SIGNATURE_FAILED, "Keystore signing failed")
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.SIGNATURE_FAILED, "Keystore signing failed")
            }
        }

    @JvmStatic
    @JvmOverloads
    fun verify(
        alias: String,
        data: ByteArray,
        signatureBytes: ByteArray,
        algorithm: SignatureAlgorithm = SignatureAlgorithm.ECDSA_SHA256
    ): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "Keystore signature verification failed") {
            validateAlias(alias)
            if (algorithm != SignatureAlgorithm.ECDSA_SHA256 && algorithm != SignatureAlgorithm.ECDSA_SHA384) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Keystore verification supports ECDSA only")
            }
            val keyStore = loadKeyStore()
            if (!keyStore.containsAlias(alias)) {
                fail(CryptoErrorCode.KEY_NOT_FOUND, "Keystore alias not found: $alias")
            }
            val certificate = try {
                keyStore.getCertificate(alias)
            } catch (e: KeyStoreException) {
                fail(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Unable to read Keystore certificate")
            }
            val publicKey = certificate?.publicKey
                ?: fail(CryptoErrorCode.INVALID_KEY, "Keystore alias has no public key certificate")
            val signature = Signature.getInstance(algorithm.jcaName)
            try {
                signature.initVerify(publicKey)
            } catch (e: InvalidKeyException) {
                fail(CryptoErrorCode.INVALID_KEY, "Keystore public key cannot be used with ${algorithm.name}")
            } catch (e: GeneralSecurityException) {
                fail(CryptoErrorCode.SIGNATURE_FAILED, "Keystore signature verification failed")
            }
            signature.update(data)
            try {
                signature.verify(signatureBytes)
            } catch (e: SignatureException) {
                false
            }
        }

    @JvmStatic
    fun deleteKey(alias: String): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Unable to delete Keystore key") {
            validateAlias(alias)
            val keyStore = loadKeyStore()
            if (!keyStore.containsAlias(alias)) {
                return@cryptoCall false
            }
            keyStore.deleteEntry(alias)
            true
        }

    private fun validateAlias(alias: String) {
        if (alias.isBlank() || alias.length > MAX_ALIAS_LENGTH || alias.any { it.code < 0x20 }) {
            fail(
                CryptoErrorCode.INVALID_ARGUMENT,
                "Keystore alias must be 1..$MAX_ALIAS_LENGTH printable characters"
            )
        }
    }

    private fun loadKeyStore(): KeyStore {
        return try {
            KeyStore.getInstance(PROVIDER).apply { load(null) }
        } catch (e: Exception) {
            fail(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Android Keystore is not available on this device")
        }
    }

    private fun loadAesKey(alias: String): SecretKey {
        val keyStore = loadKeyStore()
        val key = try {
            keyStore.getKey(alias, null)
        } catch (e: UnrecoverableKeyException) {
            fail(CryptoErrorCode.KEY_INVALIDATED, "Keystore key is unrecoverable")
        } catch (e: GeneralSecurityException) {
            fail(CryptoErrorCode.KEYSTORE_UNAVAILABLE, "Unable to read Keystore key")
        }
        if (key == null) fail(CryptoErrorCode.KEY_NOT_FOUND, "Keystore alias not found: $alias")
        if (key !is SecretKey || key.algorithm != KeyProperties.KEY_ALGORITHM_AES) {
            fail(CryptoErrorCode.INVALID_KEY, "Keystore alias is not an AES key")
        }
        return key
    }
}
