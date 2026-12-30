package cn.panda.utils.library.crypto

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.panda.utils.library.crypto.keystore.AndroidKeyStoreHelper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidKeyStoreHelperTest {

    private val prefix = "panda_test_${System.nanoTime()}"
    private val aliases = mutableListOf<String>()

    private fun alias(name: String): String = "$prefix$name".also { aliases += it }

    @After
    fun cleanup() {
        aliases.forEach { AndroidKeyStoreHelper.deleteKey(it) }
    }

    private fun <T> CryptoResult<T>.value(): T {
        assertTrue("Expected success but was ${errorOrNull()}", isSuccess)
        return getOrNull() as T
    }

    private fun CryptoResult<*>.errorCode(): CryptoErrorCode {
        assertFalse("Expected failure but succeeded", isSuccess)
        return errorOrNull()!!.code
    }

    @Test
    fun keystoreIsAvailableAndValidatesAliases() {
        assertTrue(AndroidKeyStoreHelper.isAvailable().value())

        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, AndroidKeyStoreHelper.containsAlias("").errorCode())
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            AndroidKeyStoreHelper.containsAlias("a".repeat(129)).errorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            AndroidKeyStoreHelper.containsAlias("bad\nalias").errorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            AndroidKeyStoreHelper.generateAesKey(alias("keysize"), 192).errorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_NOT_FOUND,
            AndroidKeyStoreHelper.encrypt(alias("missing"), byteArrayOf(1)).errorCode()
        )
        assertFalse(AndroidKeyStoreHelper.containsAlias(alias("missing")).value())
        assertFalse(AndroidKeyStoreHelper.deleteKey(alias("missing")).value())
    }

    @Test
    fun aesKeyGenerateEncryptDecryptAndDelete() {
        val aesAlias = alias("aes")
        val otherAlias = alias("aes_other")
        AndroidKeyStoreHelper.generateAesKey(aesAlias).value()
        AndroidKeyStoreHelper.generateAesKey(otherAlias, 128).value()
        assertTrue(AndroidKeyStoreHelper.containsAlias(aesAlias).value())
        assertEquals(
            CryptoErrorCode.KEY_ALREADY_EXISTS,
            AndroidKeyStoreHelper.generateAesKey(aesAlias).errorCode()
        )

        val plaintext = "Keystore AES-GCM 测试".toByteArray(Charsets.UTF_8)
        val aad = "keystore-aad".toByteArray()
        val envelope = AndroidKeyStoreHelper.encrypt(aesAlias, plaintext, aad).value()
        assertTrue(envelope.startsWith("PDCR1."))
        assertArrayEquals(
            plaintext,
            AndroidKeyStoreHelper.decrypt(aesAlias, envelope, aad).value()
        )

        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            AndroidKeyStoreHelper.decrypt(aesAlias, envelope).errorCode()
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            AndroidKeyStoreHelper.decrypt(aesAlias, envelope, "other".toByteArray()).errorCode()
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            AndroidKeyStoreHelper.decrypt(otherAlias, envelope, aad).errorCode()
        )

        val binary = CryptoEncoding.fromBase64Url(envelope.removePrefix("PDCR1.")).value()
        binary[binary.size - 1] = (binary[binary.size - 1].toInt() xor 1).toByte()
        val tampered = "PDCR1." + CryptoEncoding.toBase64Url(binary)
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            AndroidKeyStoreHelper.decrypt(aesAlias, tampered, aad).errorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            SymmetricCrypto.decrypt(envelope, CryptoKeyGenerator.generateAesKey(256).value()).errorCode()
        )

        // Keystore 信封不能由普通密钥信封 API 解密
        val regularEnvelope = SymmetricCrypto.encrypt(
            plaintext, CryptoKeyGenerator.generateAesKey(256).value()
        ).value()
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            AndroidKeyStoreHelper.decrypt(aesAlias, regularEnvelope).errorCode()
        )

        assertTrue(AndroidKeyStoreHelper.deleteKey(aesAlias).value())
        assertFalse(AndroidKeyStoreHelper.containsAlias(aesAlias).value())
        assertEquals(
            CryptoErrorCode.KEY_NOT_FOUND,
            AndroidKeyStoreHelper.encrypt(aesAlias, plaintext).errorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_NOT_FOUND,
            AndroidKeyStoreHelper.decrypt(aesAlias, envelope, aad).errorCode()
        )
        assertFalse(AndroidKeyStoreHelper.deleteKey(aesAlias).value())

        // 生成的 128 位 AES 密钥同样可用
        val smallEnvelope = AndroidKeyStoreHelper.encrypt(otherAlias, plaintext).value()
        assertArrayEquals(
            plaintext,
            AndroidKeyStoreHelper.decrypt(otherAlias, smallEnvelope).value()
        )
    }

    @Test
    fun ecSigningKeysSignVerifyAndValidateUsage() {
        val p256Alias = alias("ec256")
        val p384Alias = alias("ec384")
        val aesAlias = alias("aes_for_ec")
        AndroidKeyStoreHelper.generateEcSigningKey(p256Alias, EcCurve.P256).value()
        AndroidKeyStoreHelper.generateEcSigningKey(p384Alias, EcCurve.P384).value()
        AndroidKeyStoreHelper.generateAesKey(aesAlias).value()
        assertEquals(
            CryptoErrorCode.KEY_ALREADY_EXISTS,
            AndroidKeyStoreHelper.generateEcSigningKey(p256Alias, EcCurve.P256).errorCode()
        )

        val data = "Keystore ECDSA 签名".repeat(100).toByteArray(Charsets.UTF_8)
        val p256Signature = AndroidKeyStoreHelper.sign(
            p256Alias, data, SignatureAlgorithm.ECDSA_SHA256
        ).value()
        assertTrue(
            AndroidKeyStoreHelper.verify(
                p256Alias, data, p256Signature, SignatureAlgorithm.ECDSA_SHA256
            ).value()
        )
        assertFalse(
            AndroidKeyStoreHelper.verify(
                p256Alias, data + 1, p256Signature, SignatureAlgorithm.ECDSA_SHA256
            ).value()
        )
        val corrupted = p256Signature.copyOf().also {
            it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte()
        }
        assertFalse(
            AndroidKeyStoreHelper.verify(
                p256Alias, data, corrupted, SignatureAlgorithm.ECDSA_SHA256
            ).value()
        )
        assertFalse(
            AndroidKeyStoreHelper.verify(
                p384Alias, data, p256Signature, SignatureAlgorithm.ECDSA_SHA256
            ).value()
        )

        val p384Signature = AndroidKeyStoreHelper.sign(
            p384Alias, data, SignatureAlgorithm.ECDSA_SHA384
        ).value()
        assertTrue(
            AndroidKeyStoreHelper.verify(
                p384Alias, data, p384Signature, SignatureAlgorithm.ECDSA_SHA384
            ).value()
        )

        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            AndroidKeyStoreHelper.sign(p256Alias, data, SignatureAlgorithm.RSA_PSS_SHA256).errorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            AndroidKeyStoreHelper.verify(
                p256Alias, data, p256Signature, SignatureAlgorithm.RSA_PKCS1_SHA256
            ).errorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            AndroidKeyStoreHelper.sign(aesAlias, data, SignatureAlgorithm.ECDSA_SHA256).errorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            AndroidKeyStoreHelper.encrypt(p256Alias, data).errorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_NOT_FOUND,
            AndroidKeyStoreHelper.sign(alias("missing_sign"), data, SignatureAlgorithm.ECDSA_SHA256).errorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_NOT_FOUND,
            AndroidKeyStoreHelper.verify(
                alias("missing_verify"), data, p256Signature, SignatureAlgorithm.ECDSA_SHA256
            ).errorCode()
        )
    }

    @Test
    fun strongBoxIsOptional() {
        val strongAlias = alias("strongbox")
        val result = AndroidKeyStoreHelper.generateAesKey(strongAlias, requireStrongBox = true)
        if (Build.VERSION.SDK_INT < 28) {
            assertEquals(CryptoErrorCode.STRONGBOX_UNAVAILABLE, result.errorCode())
        } else if (!result.isSuccess) {
            assertEquals(CryptoErrorCode.STRONGBOX_UNAVAILABLE, result.errorCode())
        } else {
            val envelope = AndroidKeyStoreHelper.encrypt(strongAlias, byteArrayOf(1, 2, 3)).value()
            assertArrayEquals(
                byteArrayOf(1, 2, 3),
                AndroidKeyStoreHelper.decrypt(strongAlias, envelope).value()
            )
        }
    }
}
