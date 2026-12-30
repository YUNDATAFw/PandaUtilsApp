package cn.panda.utils.library.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class FileCryptoTest {

    private val key256 = CryptoKeyGenerator.generateAesKey(256).requireValue()
    private val key128 = CryptoKeyGenerator.generateAesKey(128).requireValue()

    private fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("panda-file-crypto").toFile()
        try {
            return block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun payload(size: Int): ByteArray = ByteArray(size) { ((it * 73 + 19) % 251).toByte() }

    @Test
    fun fileEncryptionRoundTripAcrossChunkBoundaries() = withTempDir { dir ->
        val sizes = listOf(0, 1, 65535, 65536, 65537, 131072 + 123)
        for (size in sizes) {
            val source = File(dir, "plain-$size.bin")
            val encrypted = File(dir, "encrypted-$size.bin")
            val decrypted = File(dir, "decrypted-$size.bin")
            val data = payload(size)
            source.writeBytes(data)

            SymmetricCrypto.encryptFile(source, encrypted, key256).requireValue()
            val encryptedBytes = encrypted.readBytes()
            assertTrue(encryptedBytes.size > 4)
            assertEquals("PNDF", String(encryptedBytes, 0, 4, Charsets.US_ASCII))
            assertFalse(encryptedBytes.contentEquals(data))

            SymmetricCrypto.decryptFile(encrypted, decrypted, key256).requireValue()
            assertArrayEquals(data, decrypted.readBytes())
        }

        val aes128Source = File(dir, "plain-aes128.bin")
        val aes128Encrypted = File(dir, "enc-aes128.bin")
        val aes128Decrypted = File(dir, "dec-aes128.bin")
        aes128Source.writeBytes(payload(70_000))
        SymmetricCrypto.encryptFile(
            aes128Source, aes128Encrypted, key128, SymmetricAlgorithm.AES_128_GCM,
            "aad-128".toByteArray()
        ).requireValue()
        SymmetricCrypto.decryptFile(
            aes128Encrypted, aes128Decrypted, key128, "aad-128".toByteArray()
        ).requireValue()
        assertArrayEquals(aes128Source.readBytes(), aes128Decrypted.readBytes())
    }

    @Test
    fun passwordFileEncryptionRoundTripAndFailures() = withTempDir { dir ->
        val source = File(dir, "secret.bin")
        val encrypted = File(dir, "secret.pndf")
        val decrypted = File(dir, "secret.out")
        val data = payload(150_000)
        source.writeBytes(data)
        val aad = "file-aad".toByteArray()

        SymmetricCrypto.encryptFileWithPassword(
            source, encrypted, "panda-password",
            SymmetricAlgorithm.AES_256_GCM, 100_000, aad
        ).requireValue()
        val header = encrypted.readBytes()
        assertEquals(1, header[6].toInt() and 0xFF) // PBKDF2 id
        assertFalse(header.contentEquals(data))

        SymmetricCrypto.decryptFileWithPassword(encrypted, decrypted, "panda-password", aad).requireValue()
        assertArrayEquals(data, decrypted.readBytes())

        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFileWithPassword(encrypted, decrypted, "wrong", aad).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFileWithPassword(encrypted, decrypted, "panda-password").requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            SymmetricCrypto.decryptFile(encrypted, decrypted, key256).requireErrorCode()
        )

        val keyEnvelopeFile = File(dir, "key.pndf")
        SymmetricCrypto.encryptFile(source, keyEnvelopeFile, key256).requireValue()
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            SymmetricCrypto.decryptFileWithPassword(keyEnvelopeFile, decrypted, "panda-password").requireErrorCode()
        )

        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            SymmetricCrypto.encryptFileWithPassword(
                source, File(dir, "bad.pndf"), "pw", SymmetricAlgorithm.AES_256_GCM, 99_999
            ).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            SymmetricCrypto.encryptFileWithPassword(
                source, File(dir, "bad.pndf"), "", SymmetricAlgorithm.AES_256_GCM, 100_000
            ).requireErrorCode()
        )
    }

    @Test
    fun streamEncryptionRoundTripAndFailures() {
        val data = payload(200_000)
        val encrypted = ByteArrayOutputStream()
        SymmetricCrypto.encryptStream(
            ByteArrayInputStream(data), encrypted, key128, SymmetricAlgorithm.AES_128_GCM
        ).requireValue()
        val encryptedBytes = encrypted.toByteArray()
        assertEquals("PNDF", String(encryptedBytes, 0, 4, Charsets.US_ASCII))

        val decrypted = ByteArrayOutputStream()
        SymmetricCrypto.decryptStream(
            ByteArrayInputStream(encryptedBytes), decrypted, key128
        ).requireValue()
        assertArrayEquals(data, decrypted.toByteArray())

        val emptyEncrypted = ByteArrayOutputStream()
        SymmetricCrypto.encryptStream(ByteArrayInputStream(ByteArray(0)), emptyEncrypted, key256).requireValue()
        val emptyDecrypted = ByteArrayOutputStream()
        SymmetricCrypto.decryptStream(ByteArrayInputStream(emptyEncrypted.toByteArray()), emptyDecrypted, key256)
            .requireValue()
        assertEquals(0, emptyDecrypted.size())

        val passwordEncrypted = ByteArrayOutputStream()
        SymmetricCrypto.encryptStreamWithPassword(
            ByteArrayInputStream(payload(1_000)), passwordEncrypted, "pw",
            SymmetricAlgorithm.AES_256_GCM, 100_000
        ).requireValue()
        val passwordDecrypted = ByteArrayOutputStream()
        SymmetricCrypto.decryptStreamWithPassword(
            ByteArrayInputStream(passwordEncrypted.toByteArray()), passwordDecrypted, "pw"
        ).requireValue()
        assertArrayEquals(payload(1_000), passwordDecrypted.toByteArray())

        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptStream(
                ByteArrayInputStream(encryptedBytes), ByteArrayOutputStream(),
                CryptoKeyGenerator.generateAesKey(128).requireValue()
            ).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptStreamWithPassword(
                ByteArrayInputStream(passwordEncrypted.toByteArray()), ByteArrayOutputStream(), "bad"
            ).requireErrorCode()
        )
    }

    @Test
    fun fileTamperingAndTruncationAreDetected() = withTempDir { dir ->
        val source = File(dir, "plain.bin")
        val encrypted = File(dir, "encrypted.pndf")
        val target = File(dir, "target.bin")
        source.writeBytes(payload(100_000))
        SymmetricCrypto.encryptFile(source, encrypted, key256).requireValue()
        val original = encrypted.readBytes()
        val firstRecordStart = 23
        val secondRecordStart = 23 + 1 + 4 + 65_536 + 16

        fun assertDecryptFails(bytes: ByteArray, code: CryptoErrorCode, label: String) {
            val bad = File(dir, "bad-$label.pndf")
            bad.writeBytes(bytes)
            val out = File(dir, "out-$label.bin")
            assertEquals(label, code, SymmetricCrypto.decryptFile(bad, out, key256).requireErrorCode())
            assertFalse("Output should not be created on failure: $label", out.exists())
        }

        assertDecryptFails(original.copyOf().also { it[0] = 'X'.code.toByte() }, CryptoErrorCode.INVALID_ENVELOPE, "magic")
        assertDecryptFails(original.copyOf().also { it[4] = 3 }, CryptoErrorCode.UNSUPPORTED_VERSION, "version")
        assertDecryptFails(original.copyOf().also { it[5] = 99 }, CryptoErrorCode.UNSUPPORTED_ALGORITHM, "alg")
        assertDecryptFails(original.copyOf().also { it[6] = 99 }, CryptoErrorCode.UNSUPPORTED_ALGORITHM, "kdf")
        assertDecryptFails(original.copyOf().also { it[7] = (it[7].toInt() xor 1).toByte() }, CryptoErrorCode.AUTHENTICATION_FAILED, "nonce")
        assertDecryptFails(original.copyOf().also { it[19] = 0; it[20] = 0; it[21] = 0x80.toByte(); it[22] = 0 }, CryptoErrorCode.INVALID_ENVELOPE, "chunk-size")
        assertDecryptFails(original.copyOf().also { it[28] = (it[28].toInt() xor 1).toByte() }, CryptoErrorCode.AUTHENTICATION_FAILED, "ciphertext")
        assertDecryptFails(original.copyOf().also { it[28 + 65_536 + 15] = (it[28 + 65_536 + 15].toInt() xor 1).toByte() }, CryptoErrorCode.AUTHENTICATION_FAILED, "tag")
        assertDecryptFails(original.copyOf().also { it[firstRecordStart] = 1 }, CryptoErrorCode.AUTHENTICATION_FAILED, "early-final")
        assertDecryptFails(original.copyOf().also { it[firstRecordStart] = 2 }, CryptoErrorCode.INVALID_ENVELOPE, "bad-flags")
        assertDecryptFails(original.copyOf().also { it[24] = 0; it[25] = 1; it[26] = 0; it[27] = 1 }, CryptoErrorCode.INVALID_ENVELOPE, "oversize-len")
        assertDecryptFails(original.copyOf().also { it[24] = 0; it[25] = 0; it[26] = 0; it[27] = 10 }, CryptoErrorCode.INVALID_ENVELOPE, "short-nonfinal")
        assertDecryptFails(original.copyOf().also { it[secondRecordStart] = 0 }, CryptoErrorCode.INVALID_ENVELOPE, "missing-final")
        assertDecryptFails(original.copyOf(original.size - 1), CryptoErrorCode.DECRYPTION_FAILED, "truncated")
        assertDecryptFails(original + byteArrayOf(0), CryptoErrorCode.DECRYPTION_FAILED, "trailing")
        assertDecryptFails(original.copyOf(10), CryptoErrorCode.INVALID_ENVELOPE, "short-header")

        val out = File(dir, "wrong-key.bin")
        val anotherKey256 = CryptoKeyGenerator.generateAesKey(256).requireValue()
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFile(encrypted, out, anotherKey256).requireErrorCode()
        )
        assertFalse(out.exists())
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            SymmetricCrypto.decryptFile(encrypted, out, key128).requireErrorCode()
        )
        assertFalse(out.exists())
    }

    @Test
    fun passwordFileHeaderTamperingIsDetected() = withTempDir { dir ->
        val source = File(dir, "plain.bin")
        val encrypted = File(dir, "encrypted.pndf")
        source.writeBytes(payload(1_000))
        SymmetricCrypto.encryptFileWithPassword(
            source, encrypted, "pw", SymmetricAlgorithm.AES_256_GCM, 100_000
        ).requireValue()
        val original = encrypted.readBytes()
        val target = File(dir, "out.bin")

        fun writeAndDecrypt(bytes: ByteArray, name: String): CryptoErrorCode {
            val file = File(dir, name)
            file.writeBytes(bytes)
            return SymmetricCrypto.decryptFileWithPassword(file, target, "pw").requireErrorCode()
        }

        // 迭代次数（offset 7..10）和盐长度（offset 11..12）
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            writeAndDecrypt(original.copyOf().also { it[7] = 0; it[8] = 0; it[9] = 0; it[10] = 1 }, "bad-iters.pndf")
        )
        assertEquals(
            CryptoErrorCode.INVALID_ENVELOPE,
            writeAndDecrypt(original.copyOf().also { it[11] = 0; it[12] = 8 }, "bad-salt-len.pndf")
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            writeAndDecrypt(original.copyOf().also { it[13] = (it[13].toInt() xor 1).toByte() }, "bad-salt.pndf")
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            writeAndDecrypt(original.copyOf().also { it[29] = (it[29].toInt() xor 1).toByte() }, "bad-nonce.pndf")
        )
        assertFalse(target.exists())
    }

    @Test
    fun fileOperationsValidatePathsAndCleanUpAtomically() = withTempDir { dir ->
        val source = File(dir, "source.bin")
        val target = File(dir, "target.bin")
        source.writeBytes(payload(5_000))

        assertEquals(
            CryptoErrorCode.IO_ERROR,
            SymmetricCrypto.encryptFile(File(dir, "missing.bin"), target, key256).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            SymmetricCrypto.encryptFile(source, source, key256).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_ARGUMENT,
            SymmetricCrypto.encryptFile(source, File(dir, "folder").apply { mkdirs() }, key256).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            SymmetricCrypto.encryptFile(
                source, target, key256, SymmetricAlgorithm.AES_256_CBC_HMAC_SHA256
            ).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            SymmetricCrypto.encryptStream(
                ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), key256,
                SymmetricAlgorithm.AES_256_CBC_HMAC_SHA256
            ).requireErrorCode()
        )

        val encrypted = File(dir, "enc.pndf")
        SymmetricCrypto.encryptFile(source, encrypted, key256).requireValue()
        val validBytes = encrypted.readBytes()
        val badSource = File(dir, "bad.pndf")
        badSource.writeBytes(validBytes.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })

        target.writeBytes("existing target".toByteArray())
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFile(badSource, target, key256).requireErrorCode()
        )
        assertArrayEquals("existing target".toByteArray(), target.readBytes())

        // 不能留下临时文件或备份文件
        val remaining = dir.listFiles()!!.map { it.name }.filter { it.endsWith(".tmp") || it.endsWith(".bak") }
        assertTrue("Temporary files leaked: $remaining", remaining.isEmpty())
    }

    @Test
    fun compressedFileEncryptionRoundTripAndSizeReduction() = withTempDir { dir ->
        val repetitive = ByteArray(300_000) { ((it % 31) + 32).toByte() }
        val source = File(dir, "plain.txt").apply { writeBytes(repetitive) }
        val encrypted = File(dir, "enc.pndf")
        val decrypted = File(dir, "dec.txt")
        val aad = "compress-aad".toByteArray()

        SymmetricCrypto.encryptFile(
            source, encrypted, key256, SymmetricAlgorithm.AES_256_GCM, aad, compress = true
        ).requireValue()
        val header = encrypted.readBytes()
        assertEquals(2, header[4].toInt() and 0xFF) // PNDF2（含压缩标记）
        assertEquals(1, header[7].toInt() and 0xFF) // flags bit0 = zlib
        assertTrue(
            "Expected compressed ciphertext to be much smaller: ${encrypted.length()}",
            encrypted.length() < repetitive.size / 4
        )

        SymmetricCrypto.decryptFile(encrypted, decrypted, key256, aad).requireValue()
        assertArrayEquals(repetitive, decrypted.readBytes())

        val wrongAadOut = File(dir, "wrong-aad.out")
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFile(encrypted, wrongAadOut, key256).requireErrorCode()
        )
        assertFalse(wrongAadOut.exists())

        val wrongKeyOut = File(dir, "wrong-key.out")
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFile(
                encrypted, wrongKeyOut, CryptoKeyGenerator.generateAesKey(256).requireValue(), aad
            ).requireErrorCode()
        )
        assertFalse(wrongKeyOut.exists())
    }

    @Test
    fun compressedFileEncryptionHandlesBoundariesAndEmptyInput() = withTempDir { dir ->
        val sizes = listOf(0, 1, 65535, 65536, 65537, 131072 + 123)
        for (size in sizes) {
            val source = File(dir, "plain-$size.bin").apply { writeBytes(payload(size)) }
            val encrypted = File(dir, "encrypted-$size.pndf")
            val decrypted = File(dir, "decrypted-$size.bin")
            SymmetricCrypto.encryptFile(source, encrypted, key256, compress = true).requireValue()
            assertEquals(2, encrypted.readBytes()[4].toInt() and 0xFF)
            SymmetricCrypto.decryptFile(encrypted, decrypted, key256).requireValue()
            assertArrayEquals("Mismatch for size $size", payload(size), decrypted.readBytes())
        }
    }

    @Test
    fun compressedPasswordFileAndStreamRoundTrip() = withTempDir { dir ->
        val data = payload(150_000)
        val source = File(dir, "secret.bin").apply { writeBytes(data) }
        val encrypted = File(dir, "secret.pndf")
        val decrypted = File(dir, "secret.out")
        val aad = "file-aad".toByteArray()

        SymmetricCrypto.encryptFileWithPassword(
            source, encrypted, "panda-password",
            SymmetricAlgorithm.AES_256_GCM, 100_000, aad, compress = true
        ).requireValue()
        val header = encrypted.readBytes()
        assertEquals(2, header[4].toInt() and 0xFF)
        assertEquals(1, header[7].toInt() and 0xFF)
        SymmetricCrypto.decryptFileWithPassword(encrypted, decrypted, "panda-password", aad).requireValue()
        assertArrayEquals(data, decrypted.readBytes())
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFileWithPassword(encrypted, decrypted, "wrong", aad).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.AUTHENTICATION_FAILED,
            SymmetricCrypto.decryptFileWithPassword(encrypted, decrypted, "panda-password").requireErrorCode()
        )

        for (streamData in listOf(ByteArray(0), data)) {
            val compressedOut = ByteArrayOutputStream()
            SymmetricCrypto.encryptStream(
                ByteArrayInputStream(streamData), compressedOut, key128,
                SymmetricAlgorithm.AES_128_GCM, aad, compress = true
            ).requireValue()
            val bytes = compressedOut.toByteArray()
            assertEquals("PNDF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals(2, bytes[4].toInt() and 0xFF)
            assertEquals(1, bytes[7].toInt() and 0xFF)

            val plainOut = ByteArrayOutputStream()
            SymmetricCrypto.decryptStream(
                ByteArrayInputStream(bytes), plainOut, key128, aad
            ).requireValue()
            assertArrayEquals(streamData, plainOut.toByteArray())
        }

        val passwordOut = ByteArrayOutputStream()
        SymmetricCrypto.encryptStreamWithPassword(
            ByteArrayInputStream(data), passwordOut, "pw",
            SymmetricAlgorithm.AES_256_GCM, 100_000, aad, compress = true
        ).requireValue()
        val passwordPlain = ByteArrayOutputStream()
        SymmetricCrypto.decryptStreamWithPassword(
            ByteArrayInputStream(passwordOut.toByteArray()), passwordPlain, "pw", aad
        ).requireValue()
        assertArrayEquals(data, passwordPlain.toByteArray())
    }

    @Test
    fun compressedFileTamperingIsDetected() = withTempDir { dir ->
        val source = File(dir, "plain.bin")
        val encrypted = File(dir, "encrypted.pndf")
        val out = File(dir, "out.bin")
        source.writeBytes(payload(100_000))
        SymmetricCrypto.encryptFile(source, encrypted, key256, compress = true).requireValue()
        val original = encrypted.readBytes()

        fun assertDecryptFails(bytes: ByteArray, code: CryptoErrorCode, label: String) {
            val bad = File(dir, "bad-$label.pndf")
            bad.writeBytes(bytes)
            assertEquals(label, code, SymmetricCrypto.decryptFile(bad, out, key256).requireErrorCode())
            assertFalse("Output should not be created on failure: $label", out.exists())
        }

        assertDecryptFails(
            original.copyOf().also { it[4] = 3 },
            CryptoErrorCode.UNSUPPORTED_VERSION,
            "version"
        )
        assertDecryptFails(
            original.copyOf().also { it[7] = 3 },
            CryptoErrorCode.INVALID_ENVELOPE,
            "header-flags"
        )
        assertDecryptFails(
            original.copyOf().also { it[7] = 0 },
            CryptoErrorCode.AUTHENTICATION_FAILED,
            "compression-flag-tamper"
        )
        assertDecryptFails(
            original.copyOf().also { it[29] = (it[29].toInt() xor 1).toByte() },
            CryptoErrorCode.AUTHENTICATION_FAILED,
            "ciphertext"
        )
        assertDecryptFails(
            original.copyOf(original.size - 1),
            CryptoErrorCode.DECRYPTION_FAILED,
            "truncated"
        )
    }
}
