package cn.panda.utils.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets

class HashUtilsTest {

    @Test
    fun knownVectorsForAbc() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", HashUtils.md5("abc"))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", HashUtils.sha1("abc"))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            HashUtils.sha256("abc")
        )
        assertEquals(
            "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed" +
                "8086072ba1e7cc2358baeca134c825a7",
            HashUtils.sha384("abc")
        )
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
                "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
            HashUtils.sha512("abc")
        )
    }

    @Test
    fun bytesAndDigestMatchHex() {
        val bytes = "hello panda".toByteArray(StandardCharsets.UTF_8)
        val digest = HashUtils.digest(bytes, HashUtils.Algorithm.SHA256)
        assertEquals(32, digest.size)
        val digestHex = digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        assertEquals(HashUtils.hashHex(bytes), digestHex)
        assertEquals(HashUtils.hashHex(bytes), HashUtils.hashHex("hello panda"))
    }

    @Test
    fun fileHashAndVerify() {
        val file = File.createTempFile("hashutils-", ".txt")
        try {
            file.writeText("hello panda", StandardCharsets.UTF_8)
            val expected = HashUtils.sha256("hello panda")
            assertEquals(expected, HashUtils.sha256(file))
            assertEquals(expected, HashUtils.hashHex(file, HashUtils.Algorithm.SHA256))
            assertTrue(HashUtils.verify(file, expected))
            assertTrue(HashUtils.verify(file, expected.uppercase()))
            assertFalse(HashUtils.verify(file, "0".repeat(64)))
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingFileReturnsNull() {
        val missing = File("definitely-not-exists-" + System.nanoTime() + ".txt")
        assertNull(HashUtils.hashHex(missing))
        assertFalse(HashUtils.verify(missing, "anything"))
    }

    @Test
    fun streamHashDoesNotCloseInput() {
        var closed = false
        val stream = object : InputStream() {
            private val delegate = ByteArrayInputStream("abc".toByteArray(StandardCharsets.UTF_8))
            override fun read(): Int = delegate.read()
            override fun close() {
                closed = true
                delegate.close()
            }
        }
        assertEquals(HashUtils.sha256("abc"), HashUtils.hashHex(stream))
        assertFalse(closed)
    }

    @Test
    fun verifyIgnoresCaseAndWhitespace() {
        val expected = HashUtils.sha256("abc")
        assertTrue(HashUtils.verify("abc", "  ${expected.uppercase()}  "))
        assertFalse(HashUtils.verify("abc", expected.dropLast(1) + "0"))
        assertFalse(HashUtils.verify("abc", "short"))
    }

    @Test
    fun charsetsAreRespected() {
        val text = "中文"
        val utf8 = HashUtils.hashHex(text, HashUtils.Algorithm.SHA256, StandardCharsets.UTF_8)
        val gbk = HashUtils.hashHex(text, HashUtils.Algorithm.SHA256, Charsets.ISO_8859_1)
        assertFalse(utf8 == gbk)
    }
}
