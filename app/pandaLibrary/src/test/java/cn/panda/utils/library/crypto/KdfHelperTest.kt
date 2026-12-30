package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.KdfInternals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KdfHelperTest {

    @Test
    fun pbkdf2HmacSha256MatchesKnownVectors() {
        val password = "password".toByteArray(Charsets.UTF_8)
        val salt = "salt".toByteArray(Charsets.UTF_8)
        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            KdfInternals.pbkdf2HmacSha256(password, salt, 1, 32).toHex()
        )
        assertEquals(
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
            KdfInternals.pbkdf2HmacSha256(password, salt, 2, 32).toHex()
        )
        assertEquals(
            "c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a",
            KdfInternals.pbkdf2HmacSha256(password, salt, 4096, 32).toHex()
        )
    }

    @Test
    fun hkdfSha256MatchesRfc5869CaseOne() {
        val ikm = hexToBytes("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b")
        val salt = hexToBytes("000102030405060708090a0b0c")
        val info = hexToBytes("f0f1f2f3f4f5f6f7f8f9")
        val expected = "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"
        assertEquals(expected, KdfInternals.hkdfSha256(ikm, info, 42, salt).toHex())
    }

    @Test
    fun publicKdfGeneratesKeyAndSalt() {
        val salt = KdfHelper.generateSalt().requireValue()
        assertEquals(16, salt.size)
        assertEquals(64, KdfHelper.generateSalt(64).requireValue().size)
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.generateSalt(8).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.generateSalt(65).requireErrorCode())
        assertNotEquals(salt.toHex(), KdfHelper.generateSalt().requireValue().toHex())

        val derived = KdfHelper.deriveKeyBytes("password", salt, 100_000, 256).requireValue()
        assertEquals(32, derived.size)
        val again = KdfHelper.deriveKeyBytes("password".toCharArray(), salt, 100_000, 256).requireValue()
        assertArrayEquals(derived, again)
        val other = KdfHelper.deriveKeyBytes("password", salt, 100_000, 256).requireValue()
        assertArrayEquals(derived, other)

        val aesKey = KdfHelper.deriveAesKey("password", salt, 100_000, 256).requireValue()
        assertEquals("AES", aesKey.algorithm)
        assertEquals(32, aesKey.encoded!!.size)
        val aes128 = KdfHelper.deriveAesKey("password".toCharArray(), salt, 100_000, 128).requireValue()
        assertEquals(16, aes128.encoded!!.size)
    }

    @Test
    fun publicKdfValidatesArguments() {
        val salt = ByteArray(16) { 1 }
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveKeyBytes("", salt, 100_000).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveKeyBytes("pw", salt, 99_999).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveKeyBytes("pw", salt, 2_000_001).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveKeyBytes("pw", ByteArray(15), 100_000).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveKeyBytes("pw", salt, 100_000, 127).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveKeyBytes("pw", salt, 100_000, 520).requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, KdfHelper.deriveAesKey("pw", salt, 100_000, 192).requireErrorCode())
        assertTrue(KdfHelper.deriveKeyBytes("pw", salt, 100_000, 512).isSuccess)
    }
}
