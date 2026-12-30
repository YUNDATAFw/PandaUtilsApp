package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.CryptoEnvelope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class SymmetricCryptoTest {

    private fun aesKey(bits: Int): SecretKey = CryptoKeyGenerator.generateAesKey(bits).requireValue()

    @Test
    fun allAlgorithmsRoundTripWithAndWithoutAad() {
        val plaintext = "PandaUtils 加密测试 — payload 0123456789".repeat(20).toByteArray(Charsets.UTF_8)
        val aad = "header-v1".toByteArray(Charsets.UTF_8)
        for (algorithm in SymmetricAlgorithm.entries) {
            val key = aesKey(algorithm.keyBits)
            val encrypted = SymmetricCrypto.encrypt(plaintext, key, algorithm).requireValue()
            assertTrue(encrypted.startsWith("PDCR1."))
            assertArrayEquals(plaintext, SymmetricCrypto.decrypt(encrypted, key).requireValue())
            val encryptedWithAad = SymmetricCrypto.encrypt(plaintext, key, algorithm, aad).requireValue()
            assertArrayEquals(plaintext, SymmetricCrypto.decrypt(encryptedWithAad, key, aad).requireValue())
            assertNotEquals(encrypted, encryptedWithAad)

            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(encryptedWithAad, key).requireErrorCode()
            )
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(encryptedWithAad, key, "other".toByteArray()).requireErrorCode()
            )
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(encrypted, key, aad).requireErrorCode()
            )
        }
    }

    @Test
    fun emptyAndBlockBoundaryPlaintextsRoundTrip() {
        val sizes = listOf(0, 1, 15, 16, 17, 31, 32, 33, 4096)
        for (algorithm in SymmetricAlgorithm.entries) {
            val key = aesKey(algorithm.keyBits)
            for (size in sizes) {
                val plaintext = ByteArray(size) { (it * 31 + 7).toByte() }
                val encrypted = SymmetricCrypto.encrypt(plaintext, key, algorithm).requireValue()
                assertArrayEquals(
                    plaintext,
                    SymmetricCrypto.decrypt(encrypted, key).requireValue()
                )
            }
        }
    }

    @Test
    fun encryptionIsRandomized() {
        val plaintext = "same message".toByteArray()
        for (algorithm in SymmetricAlgorithm.entries) {
            val key = aesKey(algorithm.keyBits)
            val first = SymmetricCrypto.encrypt(plaintext, key, algorithm).requireValue()
            val second = SymmetricCrypto.encrypt(plaintext, key, algorithm).requireValue()
            assertNotEquals(first, second)
        }
    }

    @Test
    fun wrongKeyFailsAuthentication() {
        val plaintext = "secret data".toByteArray()
        for (algorithm in SymmetricAlgorithm.entries) {
            val key = aesKey(algorithm.keyBits)
            val otherKey = aesKey(algorithm.keyBits)
            val encrypted = SymmetricCrypto.encrypt(plaintext, key, algorithm).requireValue()
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(encrypted, otherKey).requireErrorCode()
            )
        }
    }

    @Test
    fun tamperingEnvelopeFailsAuthentication() {
        val plaintext = "tamper me please".toByteArray()
        for (algorithm in SymmetricAlgorithm.entries) {
            val key = aesKey(algorithm.keyBits)
            val encrypted = SymmetricCrypto.encrypt(plaintext, key, algorithm).requireValue()
            val envelope = CryptoEnvelope.decode(encrypted)

            val flippedCiphertext = envelope.ciphertext.copyOf().also {
                it[0] = (it[0].toInt() xor 1).toByte()
            }
            val tamperedCiphertext = CryptoEnvelope(
                envelope.algorithm, envelope.kdf, envelope.iterations, envelope.salt,
                envelope.iv, flippedCiphertext, envelope.tag
            ).toText()
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(tamperedCiphertext, key).requireErrorCode()
            )

            val flippedTag = envelope.tag.copyOf().also {
                it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte()
            }
            val tamperedTag = CryptoEnvelope(
                envelope.algorithm, envelope.kdf, envelope.iterations, envelope.salt,
                envelope.iv, envelope.ciphertext, flippedTag
            ).toText()
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(tamperedTag, key).requireErrorCode()
            )

            val flippedIv = envelope.iv.copyOf().also {
                it[0] = (it[0].toInt() xor 1).toByte()
            }
            val tamperedIv = CryptoEnvelope(
                envelope.algorithm, envelope.kdf, envelope.iterations, envelope.salt,
                flippedIv, envelope.ciphertext, envelope.tag
            ).toText()
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decrypt(tamperedIv, key).requireErrorCode()
            )
        }
    }

    @Test
    fun invalidKeysAreRejectedBeforeCrypto() {
        val plaintext = "abc".toByteArray()
        val key128 = aesKey(128)
        val key256 = aesKey(256)

        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.encrypt(plaintext, key128, SymmetricAlgorithm.AES_256_GCM).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.encrypt(plaintext, key256, SymmetricAlgorithm.AES_128_GCM).requireErrorCode()
        )
        val nonAes = SecretKeySpec(ByteArray(16), "HmacSHA256")
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.encrypt(plaintext, nonAes, SymmetricAlgorithm.AES_128_GCM).requireErrorCode()
        )

        val encrypted = SymmetricCrypto.encrypt(plaintext, key128, SymmetricAlgorithm.AES_128_GCM).requireValue()
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.decrypt(encrypted, key256).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.decrypt(encrypted, nonAes).requireErrorCode()
        )
    }

    @Test
    fun nonExportableKeyReturnsInvalidKey() {
        val hidden = object : SecretKey {
            override fun getAlgorithm(): String = "AES"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.encrypt(byteArrayOf(1), hidden).requireErrorCode()
        )
    }

    @Test
    fun passwordEncryptionRoundTripAndFailures() {
        val plaintext = "口令加密测试 with UTF-8".toByteArray(Charsets.UTF_8)
        val aad = "ctx".toByteArray()
        for (algorithm in SymmetricAlgorithm.entries) {
            val encrypted = SymmetricCrypto.encryptWithPassword(
                plaintext = plaintext,
                password = "correct horse battery staple",
                algorithm = algorithm,
                iterations = 100_000,
                aad = aad
            ).requireValue()
            assertTrue(encrypted.startsWith("PDCR1."))
            val envelope = CryptoEnvelope.decode(encrypted)
            assertEquals(100_000, envelope.iterations)
            assertEquals(16, envelope.salt.size)

            assertArrayEquals(
                plaintext,
                SymmetricCrypto.decryptWithPassword(encrypted, "correct horse battery staple", aad)
                    .requireValue()
            )
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decryptWithPassword(encrypted, "wrong password", aad).requireErrorCode()
            )
            assertEquals(
                CryptoErrorCode.AUTHENTICATION_FAILED,
                SymmetricCrypto.decryptWithPassword(encrypted, "correct horse battery staple").requireErrorCode()
            )

            val chars = "correct horse battery staple".toCharArray()
            assertArrayEquals(
                plaintext,
                SymmetricCrypto.decryptWithPassword(encrypted, chars, aad).requireValue()
            )
            assertEquals(
                CryptoErrorCode.INVALID_ARGUMENT,
                SymmetricCrypto.encryptWithPassword(
                    plaintext, "", algorithm, 100_000
                ).requireErrorCode()
            )
            assertEquals(
                CryptoErrorCode.INVALID_ARGUMENT,
                SymmetricCrypto.encryptWithPassword(
                    plaintext, "pw", algorithm, 99_999
                ).requireErrorCode()
            )
        }
    }

    @Test
    fun passwordAndKeyEnvelopesAreNotInterchangeable() {
        val plaintext = "mode separation".toByteArray()
        val key = aesKey(256)
        val keyEnvelope = SymmetricCrypto.encrypt(plaintext, key, SymmetricAlgorithm.AES_256_GCM).requireValue()
        val passwordEnvelope = SymmetricCrypto.encryptWithPassword(
            plaintext, "pw", SymmetricAlgorithm.AES_256_GCM, 100_000
        ).requireValue()

        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            SymmetricCrypto.decrypt(passwordEnvelope, key).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            SymmetricCrypto.decryptWithPassword(keyEnvelope, "pw").requireErrorCode()
        )
    }

    @Test
    fun tamperedPasswordEnvelopeFails() {
        val plaintext = "password envelope".toByteArray()
        val encrypted = SymmetricCrypto.encryptWithPassword(
            plaintext, "pw", SymmetricAlgorithm.AES_128_CBC_HMAC_SHA256, 100_000
        ).requireValue()
        val envelope = CryptoEnvelope.decode(encrypted)

        val wrongSalt = envelope.salt.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val tamperedSalt = CryptoEnvelope(
            envelope.algorithm, envelope.kdf, envelope.iterations, wrongSalt,
            envelope.iv, envelope.ciphertext, envelope.tag
        ).toText()
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptWithPassword(tamperedSalt, "pw").requireErrorCode()
        )

        val tamperedTag = CryptoEnvelope(
            envelope.algorithm, envelope.kdf, envelope.iterations, envelope.salt,
            envelope.iv, envelope.ciphertext, envelope.tag.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        ).toText()
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptWithPassword(tamperedTag, "pw").requireErrorCode()
        )
    }

    @Test
    fun invalidEnvelopeAndSizeLimitsReturnErrors() {
        val key = aesKey(256)
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            SymmetricCrypto.decrypt("not-an-envelope", key).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            SymmetricCrypto.decrypt("PDCR1.!!!!", key).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            SymmetricCrypto.encrypt(
                byteArrayOf(1), key, SymmetricAlgorithm.AES_256_GCM,
                ByteArray(CryptoConstants.MAX_AAD_BYTES + 1)
            ).requireErrorCode()
        )
        val tooLarge = ByteArray(CryptoConstants.MAX_MESSAGE_BYTES + 1)
        assertFalse(
            SymmetricCrypto.encrypt(tooLarge, key, SymmetricAlgorithm.AES_256_GCM).isSuccess
        )
        assertEquals(
            CryptoErrorCode.PAYLOAD_TOO_LARGE,
            SymmetricCrypto.encrypt(tooLarge, key, SymmetricAlgorithm.AES_256_GCM).requireErrorCode()
        )
    }
}
