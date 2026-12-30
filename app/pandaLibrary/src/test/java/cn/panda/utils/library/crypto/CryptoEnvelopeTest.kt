package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.Base64Codec
import cn.panda.utils.library.crypto.internal.CryptoEnvelope
import cn.panda.utils.library.crypto.internal.CryptoFailureException
import cn.panda.utils.library.crypto.internal.EnvelopeAlgorithm
import cn.panda.utils.library.crypto.internal.EnvelopeKdf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoEnvelopeTest {

    private fun sampleEnvelope(
        algorithm: EnvelopeAlgorithm = EnvelopeAlgorithm.AES_256_GCM,
        kdf: EnvelopeKdf = EnvelopeKdf.NONE,
        iterations: Int = 0,
        salt: ByteArray = ByteArray(0)
    ) = CryptoEnvelope(
        algorithm = algorithm,
        kdf = kdf,
        iterations = iterations,
        salt = salt,
        iv = ByteArray(if (algorithm.ivBytes == 12) 12 else 16) { (it + 1).toByte() },
        ciphertext = if (algorithm.isCbc) ByteArray(16) { (it + 1).toByte() } else byteArrayOf(1, 2, 3, 4, 5),
        tag = ByteArray(algorithm.tagBytes) { (it + 7).toByte() }
    )

    @Test
    fun envelopeTextRoundTrip() {
        val envelope = sampleEnvelope()
        val text = envelope.toText()
        assertTrue(text.startsWith("PDCR1."))
        val decoded = CryptoEnvelope.decode("  $text \n")
        assertEquals(EnvelopeAlgorithm.AES_256_GCM, decoded.algorithm)
        assertEquals(EnvelopeKdf.NONE, decoded.kdf)
        assertEquals(0, decoded.iterations)
        assertArrayEquals(ByteArray(0), decoded.salt)
        assertArrayEquals(envelope.iv, decoded.iv)
        assertArrayEquals(envelope.ciphertext, decoded.ciphertext)
        assertArrayEquals(envelope.tag, decoded.tag)
    }

    @Test
    fun passwordEnvelopeRoundTrip() {
        val envelope = sampleEnvelope(
            algorithm = EnvelopeAlgorithm.AES_256_CBC_HMAC_SHA256,
            kdf = EnvelopeKdf.PBKDF2_HMAC_SHA256,
            iterations = 100_000,
            salt = ByteArray(16) { (it + 3).toByte() }
        )
        val decoded = CryptoEnvelope.decode(envelope.toText())
        assertEquals(EnvelopeAlgorithm.AES_256_CBC_HMAC_SHA256, decoded.algorithm)
        assertEquals(EnvelopeKdf.PBKDF2_HMAC_SHA256, decoded.kdf)
        assertEquals(100_000, decoded.iterations)
        assertArrayEquals(envelope.salt, decoded.salt)
    }

    @Test
    fun envelopeDecodeRejectsBadText() {
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode("") }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode("PDCR1.") }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode("PDCR2.AAAA") }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode("PDCR1.!!!!") }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode("PDCR1.AA==") }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode("PDCR1.A") }
        // 超过单条消息上限的编码长度应在解码前被拒绝
        assertError(CryptoErrorCode.INVALID_ENVELOPE) {
            CryptoEnvelope.decode("PDCR1." + "A".repeat(100 * 1024 * 1024))
        }
    }

    @Test
    fun envelopeDecodeRejectsMalformedBinary() {
        val valid = sampleEnvelope().encodeBinary()
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.fromBinary(ByteArray(0)) }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.fromBinary(valid.copyOf(3)) }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.fromBinary(valid.copyOf(valid.size - 1)) }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.fromBinary(valid + byteArrayOf(0)) }

        val badMagic = valid.copyOf().also { it[0] = 'X'.code.toByte() }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.fromBinary(badMagic) }

        val badVersion = valid.copyOf().also { it[4] = 2 }
        assertError(CryptoErrorCode.UNSUPPORTED_VERSION) { CryptoEnvelope.fromBinary(badVersion) }

        val badAlg = valid.copyOf().also { it[5] = 99 }
        assertError(CryptoErrorCode.UNSUPPORTED_ALGORITHM) { CryptoEnvelope.fromBinary(badAlg) }

        val badKdf = valid.copyOf().also { it[6] = 99 }
        assertError(CryptoErrorCode.UNSUPPORTED_ALGORITHM) { CryptoEnvelope.fromBinary(badKdf) }

        // ivLen 字段位于 alg/kdf/version/magic 之后（offset 7..8）
        val badIvLen = valid.copyOf().also { it[7] = 0; it[8] = 0 }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.fromBinary(badIvLen) }
    }

    @Test
    fun envelopeRejectsInvalidSemanticCombinations() {
        val keystoreWithKdf = sampleEnvelope(
            algorithm = EnvelopeAlgorithm.ANDROID_KEYSTORE_AES_GCM,
            kdf = EnvelopeKdf.PBKDF2_HMAC_SHA256,
            iterations = 100_000,
            salt = ByteArray(16)
        )
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode(keystoreWithKdf.toText()) }

        val badIterations = sampleEnvelope(
            algorithm = EnvelopeAlgorithm.AES_256_GCM,
            kdf = EnvelopeKdf.PBKDF2_HMAC_SHA256,
            iterations = 1,
            salt = ByteArray(16)
        )
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode(badIterations.toText()) }

        val unknownIterations = badIterations.copyEncodedBinary { bytes ->
            // iterations 在 magic(4)+version(1)+alg(1)+kdf(1) 之后，即 offset 7..10
            bytes[7] = 0x7F
            bytes[8] = 0
            bytes[9] = 0
            bytes[10] = 0
        }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode(unknownIterations) }

        val badSaltLength = badIterations.copyEncodedBinary { bytes ->
            // saltLen 在 offset 11..12
            bytes[11] = 0
            bytes[12] = 8
        }
        assertError(CryptoErrorCode.INVALID_ENVELOPE) { CryptoEnvelope.decode(badSaltLength) }
    }

    private fun CryptoEnvelope.copyEncodedBinary(mutator: (ByteArray) -> Unit): String {
        val bytes = encodeBinary().copyOf()
        mutator(bytes)
        return "PDCR1." + Base64Codec.encode(bytes, urlSafe = true, padding = false)
    }

    private fun assertError(code: CryptoErrorCode, block: () -> Unit) {
        try {
            block()
        } catch (e: CryptoFailureException) {
            assertEquals(code, e.error.code)
            return
        }
        throw AssertionError("Expected CryptoFailureException with $code")
    }
}
