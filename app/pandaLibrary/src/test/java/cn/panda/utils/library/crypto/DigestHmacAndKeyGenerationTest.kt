package cn.panda.utils.library.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class DigestHmacAndKeyGenerationTest {

    @Test
    fun sha256AndSha512MatchKnownVectors() {
        val data = "abc".toByteArray(Charsets.UTF_8)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DigestHelper.digest(DigestAlgorithm.SHA_256, data).requireValue().toHex()
        )
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
                "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
            DigestHelper.digest(DigestAlgorithm.SHA_512, data).requireValue().toHex()
        )
        assertArrayEquals(
            DigestHelper.digest(DigestAlgorithm.SHA_256, data).requireValue(),
            DigestHelper.digestStream(DigestAlgorithm.SHA_256, ByteArrayInputStream(data)).requireValue()
        )
    }

    @Test
    fun digestFileMatchesBytesAndMissingFileReturnsIoError() {
        val file = File.createTempFile("panda-digest", ".bin")
        try {
            val data = ByteArray(200_000) { (it % 251).toByte() }
            file.writeBytes(data)
            val expected = DigestHelper.digest(DigestAlgorithm.SHA_512, data).requireValue()
            assertArrayEquals(expected, DigestHelper.digestFile(DigestAlgorithm.SHA_512, file).requireValue())
        } finally {
            file.delete()
        }
        assertEquals(
            CryptoErrorCode.IO_ERROR,
            DigestHelper.digestFile(DigestAlgorithm.SHA_256, File("definitely-missing-panda-file")).requireErrorCode()
        )
        val stream = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        val digest = DigestHelper.digestStream(DigestAlgorithm.SHA_256, stream).requireValue()
        assertEquals(32, digest.size)
    }

    @Test
    fun digestVerificationSupportsSha256AndSha512ForBytesFileAndStream() {
        val data = "abc".toByteArray(Charsets.UTF_8)
        val sha256 = DigestHelper.digest(DigestAlgorithm.SHA_256, data).requireValue()
        val sha512 = DigestHelper.digest(DigestAlgorithm.SHA_512, data).requireValue()

        assertTrue(DigestHelper.verify(DigestAlgorithm.SHA_256, data, sha256).requireValue())
        assertTrue(DigestHelper.verify(DigestAlgorithm.SHA_512, data, sha512).requireValue())
        assertFalse(DigestHelper.verify(DigestAlgorithm.SHA_512, data, sha256).requireValue())
        assertFalse(DigestHelper.verify(DigestAlgorithm.SHA_512, "abcd".toByteArray(), sha512).requireValue())
        assertFalse(
            DigestHelper.verify(
                DigestAlgorithm.SHA_256,
                data,
                sha256.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
            ).requireValue()
        )

        assertTrue(
            DigestHelper.verifyStream(
                DigestAlgorithm.SHA_512, ByteArrayInputStream(data), sha512
            ).requireValue()
        )
        val file = File.createTempFile("panda-digest-verify", ".bin")
        try {
            file.writeBytes(data)
            assertTrue(DigestHelper.verifyFile(DigestAlgorithm.SHA_256, file, sha256).requireValue())
            assertTrue(DigestHelper.verifyFile(DigestAlgorithm.SHA_512, file, sha512).requireValue())
            assertFalse(DigestHelper.verifyFile(DigestAlgorithm.SHA_512, file, ByteArray(64)).requireValue())
        } finally {
            file.delete()
        }
        assertEquals(
            CryptoErrorCode.IO_ERROR,
            DigestHelper.verifyFile(
                DigestAlgorithm.SHA_512, File("missing-digest-verify-file"), sha512
            ).requireErrorCode()
        )
    }

    @Test
    fun hmacSha256MatchesRfc4231AndVerifies() {
        val key = SecretKeySpec(ByteArray(20) { 0x0b }, "HmacSHA256")
        val data = "Hi There".toByteArray(Charsets.UTF_8)
        val mac = HmacHelper.hmacSha256(key, data).requireValue()
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", mac.toHex())
        assertTrue(HmacHelper.verifySha256(key, data, mac).requireValue())
        assertFalse(HmacHelper.verifySha256(key, data, mac.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }).requireValue())
        assertFalse(HmacHelper.verifySha256(key, data, ByteArray(32)).requireValue())
        assertFalse(HmacHelper.verifySha256(key, "Hi There!".toByteArray(), mac).requireValue())

        val key3 = SecretKeySpec(ByteArray(20) { 0xaa.toByte() }, "HmacSHA256")
        val data3 = ByteArray(50) { 0xdd.toByte() }
        assertEquals(
            "773ea91e36800e46854db8ebd09181a72959098b3ef8c122d9635514ced565fe",
            HmacHelper.hmacSha256(key3, data3).requireValue().toHex()
        )

        assertArrayEquals(
            mac,
            HmacHelper.hmacSha256Stream(key, ByteArrayInputStream(data)).requireValue()
        )
        assertTrue(HmacHelper.verifySha256Stream(key, ByteArrayInputStream(data), mac).requireValue())
        val file = File.createTempFile("panda-hmac", ".bin")
        try {
            file.writeBytes(data)
            assertArrayEquals(mac, HmacHelper.hmacSha256File(key, file).requireValue())
            assertTrue(HmacHelper.verifySha256File(key, file, mac).requireValue())
            assertFalse(HmacHelper.verifySha256File(key, file, ByteArray(32)).requireValue())
        } finally {
            file.delete()
        }
    }

    @Test
    fun hmacRejectsInvalidKeys() {
        val data = byteArrayOf(1, 2, 3)
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            HmacHelper.hmacSha256(SecretKeySpec(ByteArray(16), "AES"), data).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            HmacHelper.hmacSha256(SecretKeySpec(ByteArray(15), "HmacSHA256"), data).requireErrorCode()
        )
    }

    @Test
    fun keyGenerationProducesValidKeysAndValidatesSizes() {
        val aes256 = CryptoKeyGenerator.generateAesKey().requireValue()
        assertEquals("AES", aes256.algorithm)
        assertEquals(32, aes256.encoded!!.size)
        assertEquals(16, CryptoKeyGenerator.generateAesKey(128).requireValue().encoded!!.size)
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoKeyGenerator.generateAesKey(192).requireErrorCode())
        assertNotEquals(
            CryptoKeyGenerator.generateAesKey().requireValue().encoded!!.toHex(),
            CryptoKeyGenerator.generateAesKey().requireValue().encoded!!.toHex()
        )

        val hmac = CryptoKeyGenerator.generateHmacKey().requireValue()
        assertEquals("HmacSHA256", hmac.algorithm)
        assertEquals(32, hmac.encoded!!.size)
        assertEquals(64, CryptoKeyGenerator.generateHmacKey(512).requireValue().encoded!!.size)
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoKeyGenerator.generateHmacKey(120).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoKeyGenerator.generateHmacKey(520).requireErrorCode())

        val rsa = CryptoKeyGenerator.generateRsaKeyPair(2048).requireValue()
        assertEquals("RSA", rsa.public.algorithm)
        assertEquals("RSA", rsa.private.algorithm)
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoKeyGenerator.generateRsaKeyPair(1024).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoKeyGenerator.generateRsaKeyPair(2049).requireErrorCode())

        val ec = CryptoKeyGenerator.generateEcKeyPair().requireValue()
        assertEquals("EC", ec.public.algorithm)
        assertEquals("EC", ec.private.algorithm)
        val p384 = CryptoKeyGenerator.generateEcKeyPair(EcCurve.P384).requireValue()
        assertEquals(384, (p384.public as java.security.interfaces.ECPublicKey).params.curve.field.fieldSize)
    }
}
