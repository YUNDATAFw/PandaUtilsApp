package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.SymmetricAlgorithm
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 分块流式文件加密格式：
 *
 * PNDF1（未压缩）：
 * 文件头：magic "PNDF" | version(1) | algId(1) | kdfId(1)
 *        [iterations(4) | saltLen(2) | salt]  // 仅口令模式
 *        nonce(12) | chunkSize(4)
 * PNDF2（zlib 压缩）在 kdfId 后增加 flags(1)，bit0=1 表示明文先经 zlib 压缩再加密。
 *
 * 每条记录：flags(1，bit0=是否最后一块) | plaintextLength(4) | ciphertext | tag(16)
 *
 * 每个分块使用 nonce = baseNonce XOR 末 4 字节(块序号)，AAD 绑定完整文件头、块序号、
 * 是否为最后一块、明文长度与外部 AAD。解密时先完成分块 GCM 认证，再进行 zlib 解压。
 */
internal object StreamFileCrypto {
    private const val FILE_ALG_AES_128_GCM = 1
    private const val FILE_ALG_AES_256_GCM = 2
    private const val HEADER_FLAG_ZLIB = 1
    private const val FLAG_FINAL = 1
    private const val GCM_TAG_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val MAX_COUNTER = 0xFFFFFFFFL

    private class FileHeader(
        val algorithm: SymmetricAlgorithm,
        val kdf: EnvelopeKdf,
        val iterations: Int,
        val salt: ByteArray,
        val nonce: ByteArray,
        val compressed: Boolean,
        val headerBytes: ByteArray
    )

    fun encryptWithKey(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
        algorithm: SymmetricAlgorithm,
        aad: ByteArray?,
        compress: Boolean
    ) {
        validateAad(aad)
        if (!algorithm.isFileStreamingSupported) {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "File encryption supports AES-GCM only")
        }
        val keyBytes = aesKeyBytes(key, algorithm)
        try {
            encryptInternal(
                input = input,
                output = output,
                keyBytes = keyBytes,
                algorithm = algorithm,
                kdf = EnvelopeKdf.NONE,
                iterations = 0,
                salt = ByteArray(0),
                aad = aad,
                compress = compress
            )
        } finally {
            keyBytes.fill(0)
        }
    }

    fun encryptWithPassword(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        algorithm: SymmetricAlgorithm,
        iterations: Int,
        aad: ByteArray?,
        compress: Boolean
    ) {
        validateAad(aad)
        validateIterations(iterations)
        if (!algorithm.isFileStreamingSupported) {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "File encryption supports AES-GCM only")
        }
        val passwordBytes = requirePasswordBytes(password)
        val salt = randomBytes(CryptoConstants.SALT_BYTES)
        try {
            val keyBytes = KdfInternals.pbkdf2HmacSha256(
                password = passwordBytes,
                salt = salt,
                iterations = iterations,
                outputLengthBytes = algorithm.keyBytes
            )
            try {
                encryptInternal(
                    input = input,
                    output = output,
                    keyBytes = keyBytes,
                    algorithm = algorithm,
                    kdf = EnvelopeKdf.PBKDF2_HMAC_SHA256,
                    iterations = iterations,
                    salt = salt,
                    aad = aad,
                    compress = compress
                )
            } finally {
                keyBytes.fill(0)
            }
        } finally {
            passwordBytes.fill(0)
        }
    }

    fun decryptWithKey(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
        aad: ByteArray?
    ) {
        validateAad(aad)
        val header = readHeader(input)
        if (header.kdf != EnvelopeKdf.NONE) {
            fail(CryptoErrorCode.INVALID_ENVELOPE, "Encrypted file is password-protected; use a password")
        }
        val keyBytes = aesKeyBytes(key, header.algorithm)
        try {
            decryptInternal(input, output, keyBytes, header, aad)
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decryptWithPassword(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        aad: ByteArray?
    ) {
        validateAad(aad)
        val header = readHeader(input)
        if (header.kdf != EnvelopeKdf.PBKDF2_HMAC_SHA256) {
            fail(CryptoErrorCode.INVALID_ENVELOPE, "Encrypted file is not password-protected")
        }
        val passwordBytes = requirePasswordBytes(password)
        try {
            val keyBytes = KdfInternals.pbkdf2HmacSha256(
                password = passwordBytes,
                salt = header.salt,
                iterations = header.iterations,
                outputLengthBytes = header.algorithm.keyBytes
            )
            try {
                decryptInternal(input, output, keyBytes, header, aad)
            } finally {
                keyBytes.fill(0)
            }
        } finally {
            passwordBytes.fill(0)
        }
    }

    private fun encryptInternal(
        input: InputStream,
        output: OutputStream,
        keyBytes: ByteArray,
        algorithm: SymmetricAlgorithm,
        kdf: EnvelopeKdf,
        iterations: Int,
        salt: ByteArray,
        aad: ByteArray?,
        compress: Boolean
    ) {
        if (!algorithm.isFileStreamingSupported) {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "File encryption supports AES-GCM only")
        }
        if (keyBytes.size != algorithm.keyBytes) {
            fail(CryptoErrorCode.INVALID_KEY, "Key length does not match ${algorithm.name}")
        }
        val nonce = randomBytes(NONCE_BYTES)
        val headerBytes = buildHeader(algorithm, kdf, iterations, salt, nonce, compress)
        output.write(headerBytes)

        val chunkSize = CryptoConstants.FILE_CHUNK_SIZE
        val keySpec = SecretKeySpec(keyBytes, "AES")
        if (compress) {
            encryptCompressed(input, output, keySpec, nonce, headerBytes, aad, chunkSize)
            output.flush()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        var current = ByteArray(chunkSize)
        var next = ByteArray(chunkSize)
        var index = 0L

        var currentLength = readChunk(input, current, chunkSize)
        if (currentLength == 0) {
            encryptAndWriteChunk(
                cipher, keySpec, nonce, headerBytes, index, isFinal = true,
                plaintext = current, plaintextLength = 0, externalAad = aad, output = output
            )
            output.flush()
            return
        }
        while (true) {
            val nextLength = readChunk(input, next, chunkSize)
            val isFinal = nextLength == 0
            encryptAndWriteChunk(
                cipher, keySpec, nonce, headerBytes, index, isFinal,
                current, currentLength, aad, output
            )
            if (isFinal) break
            val swap = current
            current = next
            next = swap
            currentLength = nextLength
            index++
            if (index > MAX_COUNTER) {
                fail(CryptoErrorCode.PAYLOAD_TOO_LARGE, "File is too large for the streaming format")
            }
        }
        output.flush()
    }

    private fun encryptCompressed(
        input: InputStream,
        output: OutputStream,
        keySpec: SecretKeySpec,
        baseNonce: ByteArray,
        headerBytes: ByteArray,
        aad: ByteArray?,
        chunkSize: Int
    ) {
        val sink = ChunkEncryptOutputStream(output, keySpec, baseNonce, headerBytes, aad, chunkSize)
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        try {
            val deflaterOut = DeflaterOutputStream(sink, deflater, chunkSize)
            val buffer = ByteArray(chunkSize)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) deflaterOut.write(buffer, 0, read)
            }
            deflaterOut.finish()
            sink.finish()
        } finally {
            deflater.end()
        }
    }

    private class ChunkEncryptOutputStream(
        private val output: OutputStream,
        private val keySpec: SecretKeySpec,
        private val baseNonce: ByteArray,
        private val headerBytes: ByteArray,
        private val externalAad: ByteArray?,
        private val chunkSize: Int
    ) : OutputStream() {
        private val buffer = ByteArray(chunkSize)
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private var bufferLength = 0
        private var index = 0L
        private var finalized = false

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (finalized) throw IOException("Stream already finalized")
            if (off < 0 || len < 0 || off + len > b.size) throw IndexOutOfBoundsException()
            var offset = off
            var remaining = len
            while (remaining > 0) {
                val copy = minOf(remaining, chunkSize - bufferLength)
                System.arraycopy(b, offset, buffer, bufferLength, copy)
                bufferLength += copy
                offset += copy
                remaining -= copy
                if (bufferLength == chunkSize) {
                    writeBuffered(final = false)
                    bufferLength = 0
                    index++
                    if (index > MAX_COUNTER) {
                        fail(CryptoErrorCode.PAYLOAD_TOO_LARGE, "File is too large for the streaming format")
                    }
                }
            }
        }

        fun finish() {
            if (finalized) return
            finalized = true
            writeBuffered(final = true)
            output.flush()
        }

        override fun close() {
            finish()
        }

        private fun writeBuffered(final: Boolean) {
            if (index > MAX_COUNTER) {
                fail(CryptoErrorCode.PAYLOAD_TOO_LARGE, "File is too large for the streaming format")
            }
            encryptAndWriteChunk(
                cipher = cipher,
                keySpec = keySpec,
                baseNonce = baseNonce,
                headerBytes = headerBytes,
                index = index,
                isFinal = final,
                plaintext = buffer,
                plaintextLength = bufferLength,
                externalAad = externalAad,
                output = output
            )
        }
    }

    private fun encryptAndWriteChunk(
        cipher: Cipher,
        keySpec: SecretKeySpec,
        baseNonce: ByteArray,
        headerBytes: ByteArray,
        index: Long,
        isFinal: Boolean,
        plaintext: ByteArray,
        plaintextLength: Int,
        externalAad: ByteArray?,
        output: OutputStream
    ) {
        val nonce = deriveNonce(baseNonce, index)
        val chunkAad = buildChunkAad(headerBytes, index, isFinal, plaintextLength, externalAad)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
        cipher.updateAAD(chunkAad)
        val ciphertextWithTag = cipher.doFinal(plaintext, 0, plaintextLength)
        val ciphertextLength = ciphertextWithTag.size - GCM_TAG_BYTES
        if (ciphertextLength != plaintextLength) {
            fail(CryptoErrorCode.ENCRYPTION_FAILED, "Unexpected GCM output length")
        }
        output.write(if (isFinal) FLAG_FINAL else 0)
        writeInt(output, plaintextLength)
        if (ciphertextLength > 0) output.write(ciphertextWithTag, 0, ciphertextLength)
        output.write(ciphertextWithTag, ciphertextLength, GCM_TAG_BYTES)
    }

    private fun decryptInternal(
        input: InputStream,
        output: OutputStream,
        keyBytes: ByteArray,
        header: FileHeader,
        aad: ByteArray?
    ) {
        if (!header.algorithm.isFileStreamingSupported) {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "File decryption supports AES-GCM only")
        }
        if (keyBytes.size != header.algorithm.keyBytes) {
            fail(CryptoErrorCode.INVALID_KEY, "Key length does not match ${header.algorithm.name}")
        }
        val chunkSize = CryptoConstants.FILE_CHUNK_SIZE
        val keySpec = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val inflater = if (header.compressed) Inflater() else null
        val inflatedOutput = inflater?.let { InflaterOutputStream(output, it, chunkSize) }
        var index = 0L
        var sawRecord = false

        try {
            while (true) {
                val flags = input.read()
                if (flags < 0) {
                    if (!sawRecord) {
                        fail(CryptoErrorCode.INVALID_ENVELOPE, "Encrypted file contains no data records")
                    }
                    fail(CryptoErrorCode.DECRYPTION_FAILED, "Encrypted file is truncated")
                }
                if ((flags and 0xFE) != 0) {
                    fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid encrypted file record flags")
                }
                val isFinal = (flags and FLAG_FINAL) != 0
                val length = readIntOrTruncated(input)
                if (length < 0 || length > chunkSize) {
                    fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid encrypted file chunk length")
                }
                if (!isFinal && length != chunkSize) {
                    fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid non-final encrypted chunk length")
                }
                if (index > MAX_COUNTER) {
                    fail(CryptoErrorCode.PAYLOAD_TOO_LARGE, "Encrypted file is too large")
                }

                val ciphertext = ByteArray(length)
                readExactOrTruncated(input, ciphertext)
                val tag = ByteArray(GCM_TAG_BYTES)
                readExactOrTruncated(input, tag)

                val nonce = deriveNonce(header.nonce, index)
                val chunkAad = buildChunkAad(header.headerBytes, index, isFinal, length, aad)
                val combined = ByteArray(length + GCM_TAG_BYTES)
                System.arraycopy(ciphertext, 0, combined, 0, length)
                System.arraycopy(tag, 0, combined, length, GCM_TAG_BYTES)

                val plaintext = try {
                    cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
                    cipher.updateAAD(chunkAad)
                    cipher.doFinal(combined)
                } catch (e: AEADBadTagException) {
                    fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
                } catch (e: BadPaddingException) {
                    fail(CryptoErrorCode.AUTHENTICATION_FAILED, "Authentication failed")
                } catch (e: GeneralSecurityException) {
                    fail(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed")
                }
                if (plaintext.size != length) {
                    fail(CryptoErrorCode.DECRYPTION_FAILED, "Decryption failed")
                }
                if (plaintext.isNotEmpty()) {
                    if (inflatedOutput != null) {
                        try {
                            inflatedOutput.write(plaintext)
                        } catch (e: IOException) {
                            fail(CryptoErrorCode.DECRYPTION_FAILED, "Decompression failed")
                        }
                    } else {
                        output.write(plaintext)
                    }
                }
                sawRecord = true

                if (isFinal) {
                    if (input.read() != -1) {
                        fail(CryptoErrorCode.DECRYPTION_FAILED, "Trailing data after final encrypted chunk")
                    }
                    break
                }
                index++
            }
            if (inflatedOutput != null) {
                try {
                    inflatedOutput.finish()
                } catch (e: IOException) {
                    fail(CryptoErrorCode.DECRYPTION_FAILED, "Decompression failed")
                }
                if (!inflater.finished()) {
                    fail(CryptoErrorCode.DECRYPTION_FAILED, "Compressed data is truncated")
                }
            }
            output.flush()
        } finally {
            inflater?.end()
        }
    }

    private fun buildHeader(
        algorithm: SymmetricAlgorithm,
        kdf: EnvelopeKdf,
        iterations: Int,
        salt: ByteArray,
        nonce: ByteArray,
        compress: Boolean
    ): ByteArray {
        val out = ByteArrayOutputStream(64)
        out.write(CryptoConstants.FILE_MAGIC, 0, CryptoConstants.FILE_MAGIC.size)
        out.write(
            if (compress) CryptoConstants.FILE_VERSION_COMPRESSED else CryptoConstants.FILE_VERSION
        )
        out.write(
            when (algorithm) {
                SymmetricAlgorithm.AES_128_GCM -> FILE_ALG_AES_128_GCM
                SymmetricAlgorithm.AES_256_GCM -> FILE_ALG_AES_256_GCM
                else -> fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "File encryption supports AES-GCM only")
            }
        )
        out.write(kdf.id)
        if (compress) out.write(HEADER_FLAG_ZLIB)
        if (kdf == EnvelopeKdf.PBKDF2_HMAC_SHA256) {
            writeInt(out, iterations)
            writeU16(out, salt.size)
            out.write(salt, 0, salt.size)
        }
        out.write(nonce, 0, nonce.size)
        writeInt(out, CryptoConstants.FILE_CHUNK_SIZE)
        return out.toByteArray()
    }

    private fun readHeader(input: InputStream): FileHeader {
        val headerOut = ByteArrayOutputStream(64)

        fun readBytes(count: Int, errorCode: CryptoErrorCode, message: String): ByteArray {
            val buffer = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(buffer, offset, count - offset)
                if (read < 0) fail(errorCode, message)
                if (read == 0) continue
                offset += read
            }
            headerOut.write(buffer, 0, buffer.size)
            return buffer
        }

        fun readByte(): Int = readBytes(1, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header")[0].toInt() and 0xFF

        val magic = readBytes(4, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header")
        if (!magic.contentEquals(CryptoConstants.FILE_MAGIC)) {
            fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid encrypted file magic")
        }
        val version = readByte()
        when (version) {
            CryptoConstants.FILE_VERSION,
            CryptoConstants.FILE_VERSION_COMPRESSED -> Unit
            else -> fail(CryptoErrorCode.UNSUPPORTED_VERSION, "Unsupported encrypted file version: $version")
        }
        val algorithm = when (val algId = readByte()) {
            FILE_ALG_AES_128_GCM -> SymmetricAlgorithm.AES_128_GCM
            FILE_ALG_AES_256_GCM -> SymmetricAlgorithm.AES_256_GCM
            else -> fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported encrypted file algorithm id: $algId")
        }
        val kdf = when (val kdfId = readByte()) {
            0 -> EnvelopeKdf.NONE
            1 -> EnvelopeKdf.PBKDF2_HMAC_SHA256
            else -> fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported encrypted file KDF id: $kdfId")
        }
        var compressed = false
        if (version == CryptoConstants.FILE_VERSION_COMPRESSED) {
            val headerFlags = readByte()
            if ((headerFlags and 0xFE) != 0) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Unsupported encrypted file header flags")
            }
            compressed = (headerFlags and HEADER_FLAG_ZLIB) != 0
        }
        var iterations = 0
        var salt = ByteArray(0)
        if (kdf == EnvelopeKdf.PBKDF2_HMAC_SHA256) {
            iterations = bytesToInt(readBytes(4, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header"))
            if (iterations !in CryptoConstants.MIN_PBKDF2_ITERATIONS..CryptoConstants.MAX_PBKDF2_ITERATIONS) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "PBKDF2 iteration count is out of range")
            }
            val saltLength = bytesToU16(readBytes(2, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header"))
            if (saltLength != CryptoConstants.SALT_BYTES) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid PBKDF2 salt length")
            }
            salt = readBytes(saltLength, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header")
        }
        val nonce = readBytes(NONCE_BYTES, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header")
        val chunkSize = bytesToInt(readBytes(4, CryptoErrorCode.INVALID_ENVELOPE, "Truncated encrypted file header"))
        if (chunkSize != CryptoConstants.FILE_CHUNK_SIZE) {
            fail(CryptoErrorCode.INVALID_ENVELOPE, "Unsupported encrypted file chunk size")
        }
        return FileHeader(algorithm, kdf, iterations, salt, nonce, compressed, headerOut.toByteArray())
    }

    private fun deriveNonce(baseNonce: ByteArray, index: Long): ByteArray {
        if (baseNonce.size != NONCE_BYTES) fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid file nonce")
        val nonce = baseNonce.copyOf()
        val counter = (index and 0xFFFFFFFFL).toInt()
        nonce[8] = (nonce[8].toInt() xor (counter ushr 24 and 0xFF)).toByte()
        nonce[9] = (nonce[9].toInt() xor (counter ushr 16 and 0xFF)).toByte()
        nonce[10] = (nonce[10].toInt() xor (counter ushr 8 and 0xFF)).toByte()
        nonce[11] = (nonce[11].toInt() xor (counter and 0xFF)).toByte()
        return nonce
    }

    private fun buildChunkAad(
        headerBytes: ByteArray,
        index: Long,
        isFinal: Boolean,
        plaintextLength: Int,
        externalAad: ByteArray?
    ): ByteArray {
        val encodedAad = encodeAad(externalAad)
        val out = ByteArray(headerBytes.size + 4 + 1 + 4 + encodedAad.size)
        var offset = 0
        System.arraycopy(headerBytes, 0, out, offset, headerBytes.size)
        offset += headerBytes.size
        val counter = (index and 0xFFFFFFFFL).toInt()
        out[offset++] = (counter ushr 24 and 0xFF).toByte()
        out[offset++] = (counter ushr 16 and 0xFF).toByte()
        out[offset++] = (counter ushr 8 and 0xFF).toByte()
        out[offset++] = (counter and 0xFF).toByte()
        out[offset++] = if (isFinal) FLAG_FINAL.toByte() else 0
        out[offset++] = (plaintextLength ushr 24 and 0xFF).toByte()
        out[offset++] = (plaintextLength ushr 16 and 0xFF).toByte()
        out[offset++] = (plaintextLength ushr 8 and 0xFF).toByte()
        out[offset++] = (plaintextLength and 0xFF).toByte()
        System.arraycopy(encodedAad, 0, out, offset, encodedAad.size)
        return out
    }

    private fun readChunk(input: InputStream, buffer: ByteArray, size: Int): Int {
        var total = 0
        while (total < size) {
            val read = input.read(buffer, total, size - total)
            if (read < 0) break
            if (read == 0) {
                val single = input.read()
                if (single < 0) break
                buffer[total++] = single.toByte()
            } else {
                total += read
            }
        }
        return total
    }

    private fun readExactOrTruncated(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) {
                fail(CryptoErrorCode.DECRYPTION_FAILED, "Encrypted file is truncated")
            }
            if (read == 0) continue
            offset += read
        }
    }

    private fun readIntOrTruncated(input: InputStream): Int {
        val bytes = ByteArray(4)
        readExactOrTruncated(input, bytes)
        return bytesToInt(bytes)
    }

    private fun bytesToInt(bytes: ByteArray): Int =
        ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)

    private fun bytesToU16(bytes: ByteArray): Int =
        ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)

    private fun writeInt(output: OutputStream, value: Int) {
        output.write(value ushr 24 and 0xFF)
        output.write(value ushr 16 and 0xFF)
        output.write(value ushr 8 and 0xFF)
        output.write(value and 0xFF)
    }

    private fun writeInt(out: ByteArrayOutputStream, value: Int) {
        out.write(value ushr 24 and 0xFF)
        out.write(value ushr 16 and 0xFF)
        out.write(value ushr 8 and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write(value ushr 8 and 0xFF)
        out.write(value and 0xFF)
    }
}
