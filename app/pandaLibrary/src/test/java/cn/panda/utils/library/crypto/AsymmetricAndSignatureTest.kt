package cn.panda.utils.library.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator

class AsymmetricAndSignatureTest {

    private fun rsa(bits: Int = 2048): KeyPair =
        CryptoKeyGenerator.generateRsaKeyPair(bits).requireValue()

    private fun ec(curve: EcCurve): KeyPair =
        CryptoKeyGenerator.generateEcKeyPair(curve).requireValue()

    @Test
    fun rsaOaepRoundTripForBothKeySizes() {
        for (bits in listOf(2048, 3072)) {
            val pair = rsa(bits)
            val maxLength = bits / 8 - 2 * 32 - 2
            for (plaintext in listOf(
                ByteArray(0),
                "short secret".toByteArray(),
                ByteArray(maxLength) { (it % 251).toByte() }
            )) {
                val ciphertext = AsymmetricCrypto.rsaOaepEncrypt(plaintext, pair.public).requireValue()
                assertEquals(bits / 8, ciphertext.size)
                assertArrayEquals(
                    plaintext,
                    AsymmetricCrypto.rsaOaepDecrypt(ciphertext, pair.private).requireValue()
                )
                val again = AsymmetricCrypto.rsaOaepEncrypt(plaintext, pair.public).requireValue()
                assertFalse(ciphertext.contentEquals(again))
            }

            assertEquals(
                CryptoErrorCode.PAYLOAD_TOO_LARGE,
                AsymmetricCrypto.rsaOaepEncrypt(ByteArray(maxLength + 1), pair.public).requireErrorCode()
            )
        }
    }

    @Test
    fun rsaOaepRejectsWrongKeysAndCorruptCiphertext() {
        val first = rsa(2048)
        val second = rsa(2048)
        val plaintext = "hello rsa".toByteArray()
        val ciphertext = AsymmetricCrypto.rsaOaepEncrypt(plaintext, first.public).requireValue()

        assertEquals(
            CryptoErrorCode.DECRYPTION_FAILED,
            AsymmetricCrypto.rsaOaepDecrypt(ciphertext, second.private).requireErrorCode()
        )
        val tampered = ciphertext.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertEquals(
            CryptoErrorCode.DECRYPTION_FAILED,
            AsymmetricCrypto.rsaOaepDecrypt(tampered, first.private).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.DECRYPTION_FAILED,
            AsymmetricCrypto.rsaOaepDecrypt(ByteArray(0), first.private).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.DECRYPTION_FAILED,
            AsymmetricCrypto.rsaOaepDecrypt(ciphertext.copyOf(100), first.private).requireErrorCode()
        )

        val ecPair = ec(EcCurve.P256)
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            AsymmetricCrypto.rsaOaepEncrypt(plaintext, ecPair.public).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            AsymmetricCrypto.rsaOaepDecrypt(ciphertext, ecPair.private).requireErrorCode()
        )
    }

    @Test
    fun rsaOaepRejectsWeakKeySizes() {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(1024)
        val weak = generator.generateKeyPair()
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            AsymmetricCrypto.rsaOaepEncrypt(byteArrayOf(1), weak.public).requireErrorCode()
        )
        val strong = rsa(2048)
        val ciphertext = AsymmetricCrypto.rsaOaepEncrypt(byteArrayOf(1), strong.public).requireValue()
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            AsymmetricCrypto.rsaOaepDecrypt(ciphertext, weak.private).requireErrorCode()
        )
    }

    @Test
    fun rsaSignaturesRoundTripAndRejectTampering() {
        val pair = rsa(2048)
        val other = rsa(2048)
        val data = "signed message 签名".toByteArray(Charsets.UTF_8)
        for (algorithm in listOf(SignatureAlgorithm.RSA_PSS_SHA256, SignatureAlgorithm.RSA_PKCS1_SHA256)) {
            val signature = SignatureHelper.sign(data, pair.private, algorithm).requireValue()
            assertTrue(SignatureHelper.verify(data, signature, pair.public, algorithm).requireValue())
            assertFalse(SignatureHelper.verify("tampered".toByteArray(), signature, pair.public, algorithm).requireValue())
            assertFalse(SignatureHelper.verify(data, signature, other.public, algorithm).requireValue())

            val corrupted = signature.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
            assertFalse(SignatureHelper.verify(data, corrupted, pair.public, algorithm).requireValue())
            assertFalse(SignatureHelper.verify(data, byteArrayOf(1, 2, 3), pair.public, algorithm).requireValue())
        }
    }

    @Test
    fun ecdsaSignaturesRoundTripAndValidateCurve() {
        val p256 = ec(EcCurve.P256)
        val p384 = ec(EcCurve.P384)
        val data = "ecdsa message".repeat(10).toByteArray()

        for (algorithm in listOf(SignatureAlgorithm.ECDSA_SHA256, SignatureAlgorithm.ECDSA_SHA384)) {
            val pair = if (algorithm == SignatureAlgorithm.ECDSA_SHA256) p256 else p384
            val signature = SignatureHelper.sign(data, pair.private, algorithm).requireValue()
            assertTrue(SignatureHelper.verify(data, signature, pair.public, algorithm).requireValue())
            assertFalse(SignatureHelper.verify(data + 1, signature, pair.public, algorithm).requireValue())
            val corrupted = signature.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            assertFalse(SignatureHelper.verify(data, corrupted, pair.public, algorithm).requireValue())
            assertFalse(SignatureHelper.verify(data, byteArrayOf(0x30, 0x00), pair.public, algorithm).requireValue())
        }

        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SignatureHelper.sign(byteArrayOf(1), p384.private, SignatureAlgorithm.ECDSA_SHA256).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SignatureHelper.verify(byteArrayOf(1), byteArrayOf(1), p256.public, SignatureAlgorithm.ECDSA_SHA384)
                .requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SignatureHelper.sign(byteArrayOf(1), p256.private, SignatureAlgorithm.RSA_PSS_SHA256).requireErrorCode()
        )
        val rsaPair = rsa(2048)
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SignatureHelper.sign(byteArrayOf(1), rsaPair.private, SignatureAlgorithm.ECDSA_SHA256).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SignatureHelper.verify(byteArrayOf(1), byteArrayOf(1), p256.public, SignatureAlgorithm.RSA_PKCS1_SHA256)
                .requireErrorCode()
        )
    }

    @Test
    fun fileAndStreamSignaturesMatchByteSignatures() {
        val pair = ec(EcCurve.P256)
        val algorithm = SignatureAlgorithm.ECDSA_SHA256
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val file = File.createTempFile("panda-sign", ".bin")
        try {
            file.writeBytes(data)
            val expected = SignatureHelper.sign(data, pair.private, algorithm).requireValue()
            val fileSignature = SignatureHelper.signFile(file, pair.private, algorithm).requireValue()
            assertTrue(SignatureHelper.verify(data, fileSignature, pair.public, algorithm).requireValue())
            assertTrue(SignatureHelper.verifyFile(file, expected, pair.public, algorithm).requireValue())
            assertFalse(
                SignatureHelper.verifyFile(file, ByteArray(expected.size) { 1 }, pair.public, algorithm).requireValue()
            )

            val streamSignature = SignatureHelper.signStream(
                ByteArrayInputStream(data), pair.private, algorithm
            ).requireValue()
            assertTrue(SignatureHelper.verify(data, streamSignature, pair.public, algorithm).requireValue())
            assertTrue(
                SignatureHelper.verifyStream(
                    ByteArrayInputStream(data), streamSignature, pair.public, algorithm
                ).requireValue()
            )
        } finally {
            file.delete()
        }
        assertEquals(
            CryptoErrorCode.IO_ERROR,
            SignatureHelper.signFile(File("missing-panda-file"), pair.private, algorithm).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.IO_ERROR,
            SignatureHelper.verifyFile(
                File("missing-panda-file"), byteArrayOf(1), pair.public, algorithm
            ).requireErrorCode()
        )
    }
}
