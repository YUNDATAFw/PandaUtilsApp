package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.Base64Codec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoEncodingAndResultTest {

    @Test
    fun base64StandardAndUrlRoundTrip() {
        val data = byteArrayOf(0x00, 0x01, 0x7F, 0x80.toByte(), 0xFB.toByte(), 0xFF.toByte())
        val standard = CryptoEncoding.toBase64(data)
        assertEquals("AAF/gPv/", standard)
        assertArrayEquals(data, CryptoEncoding.fromBase64(standard).requireValue())
        assertArrayEquals(data, CryptoEncoding.fromBase64(" AAF/\ngPv/ ").requireValue())

        val url = CryptoEncoding.toBase64Url(data)
        assertEquals("AAF_gPv_", url)
        assertArrayEquals(data, CryptoEncoding.fromBase64Url(url).requireValue())
    }

    @Test
    fun base64RejectsInvalidInput() {
        assertArrayEquals("hello".toByteArray(), Base64Codec.decode("aGVsbG8=").let { it })
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64("aGVsbG8").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64("aGVsbG8==").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64("a===").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64("AB==").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64("!!!!").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64Url("AA==").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromBase64Url("A").requireErrorCode())
        assertArrayEquals(ByteArray(0), CryptoEncoding.fromBase64("").requireValue())
    }

    @Test
    fun hexAndConstantTimeCompare() {
        val data = byteArrayOf(0x00, 0x0F, 0x7F, 0x80.toByte(), 0xAB.toByte(), 0xFF.toByte())
        assertEquals("000f7f80abff", CryptoEncoding.toHex(data))
        assertArrayEquals(data, CryptoEncoding.fromHex("00 0F\n7f 80 AB ff").requireValue())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromHex("0").requireErrorCode())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, CryptoEncoding.fromHex("zz").requireErrorCode())
        assertTrue(CryptoEncoding.constantTimeEquals(data, data.copyOf()))
        val different = data.copyOf().also { it[0] = 1 }
        assertFalse(CryptoEncoding.constantTimeEquals(data, different))
        assertFalse(CryptoEncoding.constantTimeEquals(data, data.copyOf(3)))
    }

    @Test
    fun resultModelIsJavaFriendly() {
        val success = CryptoResult.success("ok")
        assertTrue(success.isSuccess)
        assertEquals("ok", success.getOrNull())
        assertEquals(null, success.errorOrNull())

        val failure = CryptoResult.failure(CryptoErrorCode.INVALID_ARGUMENT, "bad input")
        assertFalse(failure.isSuccess)
        assertEquals(null, failure.getOrNull())
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, failure.errorOrNull()?.code)
        assertEquals(CryptoErrorCode.INVALID_ARGUMENT, (failure as CryptoResult.Failure).code)
        assertEquals("bad input", failure.error.message)
    }
}
