package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.SymmetricAlgorithm
import java.io.ByteArrayOutputStream

internal enum class EnvelopeKdf(val id: Int) {
    NONE(0),
    PBKDF2_HMAC_SHA256(1);

    companion object {
        fun fromId(id: Int): EnvelopeKdf? = entries.firstOrNull { it.id == id }
    }
}

internal enum class EnvelopeAlgorithm(val id: Int, val symmetric: SymmetricAlgorithm?) {
    AES_128_GCM(1, SymmetricAlgorithm.AES_128_GCM),
    AES_256_GCM(2, SymmetricAlgorithm.AES_256_GCM),
    AES_128_CBC_HMAC_SHA256(3, SymmetricAlgorithm.AES_128_CBC_HMAC_SHA256),
    AES_256_CBC_HMAC_SHA256(4, SymmetricAlgorithm.AES_256_CBC_HMAC_SHA256),
    ANDROID_KEYSTORE_AES_GCM(5, null);

    val isKeystore: Boolean get() = this == ANDROID_KEYSTORE_AES_GCM

    val ivBytes: Int
        get() = when (this) {
            AES_128_GCM, AES_256_GCM, ANDROID_KEYSTORE_AES_GCM -> CryptoConstants.GCM_IV_BYTES
            AES_128_CBC_HMAC_SHA256, AES_256_CBC_HMAC_SHA256 -> CryptoConstants.CBC_IV_BYTES
        }

    val tagBytes: Int
        get() = when (this) {
            AES_128_GCM, AES_256_GCM, ANDROID_KEYSTORE_AES_GCM -> CryptoConstants.GCM_TAG_BYTES
            AES_128_CBC_HMAC_SHA256, AES_256_CBC_HMAC_SHA256 -> CryptoConstants.CBC_HMAC_BYTES
        }

    val isCbc: Boolean
        get() = this == AES_128_CBC_HMAC_SHA256 || this == AES_256_CBC_HMAC_SHA256

    companion object {
        fun fromSymmetric(algorithm: SymmetricAlgorithm): EnvelopeAlgorithm = when (algorithm) {
            SymmetricAlgorithm.AES_128_GCM -> AES_128_GCM
            SymmetricAlgorithm.AES_256_GCM -> AES_256_GCM
            SymmetricAlgorithm.AES_128_CBC_HMAC_SHA256 -> AES_128_CBC_HMAC_SHA256
            SymmetricAlgorithm.AES_256_CBC_HMAC_SHA256 -> AES_256_CBC_HMAC_SHA256
        }

        fun fromId(id: Int): EnvelopeAlgorithm? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 单条消息的自描述信封（版本 1）。
 *
 * 二进制布局：
 * magic "PDCR" | version(1) | algId(1) | kdfId(1)
 * [iterations(4) | saltLen(2) | salt]  // 仅 PBKDF2
 * ivLen(2) | iv | ciphertextLen(4) | ciphertext | tagLen(2) | tag
 *
 * 文本形式："PDCR1." + Base64URL(无填充, 二进制信封)。
 */
internal class CryptoEnvelope(
    val algorithm: EnvelopeAlgorithm,
    val kdf: EnvelopeKdf,
    val iterations: Int,
    val salt: ByteArray,
    val iv: ByteArray,
    val ciphertext: ByteArray,
    val tag: ByteArray
) {
    fun headerBytes(): ByteArray = buildHeader(algorithm, kdf, iterations, salt, iv)

    fun toText(): String {
        val binary = encodeBinary()
        return CryptoConstants.ENVELOPE_PREFIX +
            Base64Codec.encode(binary, urlSafe = true, padding = false)
    }

    fun gcmAad(externalAad: ByteArray?): ByteArray = buildGcmAad(headerBytes(), externalAad)

    fun cbcMacInput(externalAad: ByteArray?): ByteArray =
        buildCbcMacInput(headerBytes(), ciphertext, externalAad)

    fun encodeBinary(): ByteArray {
        val out = ByteArrayOutputStream(128 + ciphertext.size)
        out.write(CryptoConstants.ENVELOPE_MAGIC)
        out.write(CryptoConstants.ENVELOPE_VERSION)
        out.write(algorithm.id)
        out.write(kdf.id)
        if (kdf == EnvelopeKdf.PBKDF2_HMAC_SHA256) {
            writeInt(out, iterations)
            writeU16(out, salt.size)
            out.write(salt)
        }
        writeU16(out, iv.size)
        out.write(iv)
        writeInt(out, ciphertext.size)
        out.write(ciphertext)
        writeU16(out, tag.size)
        out.write(tag)
        return out.toByteArray()
    }

    companion object {
        private const val MAX_ENVELOPE_OVERHEAD = 4096

        fun decode(text: String): CryptoEnvelope {
            val trimmed = text.trim()
            if (!trimmed.startsWith(CryptoConstants.ENVELOPE_PREFIX)) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Envelope must start with ${CryptoConstants.ENVELOPE_PREFIX}")
            }
            val encoded = trimmed.substring(CryptoConstants.ENVELOPE_PREFIX.length)
            if (encoded.isEmpty()) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Envelope payload is empty")
            }
            val maxEncodedLength =
                ((CryptoConstants.MAX_MESSAGE_BYTES + MAX_ENVELOPE_OVERHEAD).toLong() * 4L + 2L) / 3L
            if (encoded.length.toLong() > maxEncodedLength) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Envelope is too large")
            }
            val binary = try {
                Base64Codec.decode(encoded, urlSafe = true, requirePadding = false)
            } catch (e: CryptoFailureException) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid envelope encoding")
            }
            return fromBinary(binary)
        }

        fun fromBinary(bytes: ByteArray): CryptoEnvelope {
            val cursor = Cursor(bytes)
            val magic = cursor.readBytes(4)
            if (!magic.contentEquals(CryptoConstants.ENVELOPE_MAGIC)) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid envelope magic")
            }
            val version = cursor.readByte()
            if (version != CryptoConstants.ENVELOPE_VERSION) {
                fail(CryptoErrorCode.UNSUPPORTED_VERSION, "Unsupported envelope version: $version")
            }
            val algorithmId = cursor.readByte()
            val algorithm = EnvelopeAlgorithm.fromId(algorithmId)
                ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported envelope algorithm id: $algorithmId")
            val kdfId = cursor.readByte()
            val kdf = EnvelopeKdf.fromId(kdfId)
                ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Unsupported envelope KDF id: $kdfId")

            var iterations = 0
            var salt = ByteArray(0)
            if (kdf == EnvelopeKdf.PBKDF2_HMAC_SHA256) {
                iterations = cursor.readInt()
                val saltLength = cursor.readU16()
                if (saltLength != CryptoConstants.SALT_BYTES) {
                    fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid PBKDF2 salt length")
                }
                salt = cursor.readBytes(saltLength)
                if (iterations !in CryptoConstants.MIN_PBKDF2_ITERATIONS..CryptoConstants.MAX_PBKDF2_ITERATIONS) {
                    fail(CryptoErrorCode.INVALID_ENVELOPE, "PBKDF2 iteration count is out of range")
                }
            }
            if (algorithm.isKeystore && kdf != EnvelopeKdf.NONE) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Keystore envelope cannot use a KDF")
            }

            val ivLength = cursor.readU16()
            if (ivLength != algorithm.ivBytes) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid IV length for ${algorithm.name}")
            }
            val iv = cursor.readBytes(ivLength)

            val ciphertextLength = cursor.readInt()
            if (ciphertextLength < 0 || ciphertextLength > CryptoConstants.MAX_MESSAGE_BYTES) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid ciphertext length")
            }
            if (algorithm.isCbc && (ciphertextLength == 0 || ciphertextLength % 16 != 0)) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid CBC ciphertext length")
            }
            val ciphertext = cursor.readBytes(ciphertextLength)

            val tagLength = cursor.readU16()
            if (tagLength != algorithm.tagBytes) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Invalid authentication tag length for ${algorithm.name}")
            }
            val tag = cursor.readBytes(tagLength)
            if (cursor.remaining() != 0) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Trailing data in envelope")
            }
            return CryptoEnvelope(
                algorithm = algorithm,
                kdf = kdf,
                iterations = iterations,
                salt = salt,
                iv = iv,
                ciphertext = ciphertext,
                tag = tag
            )
        }

        fun buildGcmAad(header: ByteArray, externalAad: ByteArray?): ByteArray {
            val encodedAad = encodeAad(externalAad)
            val out = ByteArray(header.size + encodedAad.size)
            System.arraycopy(header, 0, out, 0, header.size)
            System.arraycopy(encodedAad, 0, out, header.size, encodedAad.size)
            return out
        }

        fun buildCbcMacInput(header: ByteArray, ciphertext: ByteArray, externalAad: ByteArray?): ByteArray {
            val encodedAad = encodeAad(externalAad)
            val out = ByteArray(header.size + 4 + ciphertext.size + encodedAad.size)
            var offset = 0
            System.arraycopy(header, 0, out, offset, header.size)
            offset += header.size
            out[offset++] = (ciphertext.size ushr 24).toByte()
            out[offset++] = (ciphertext.size ushr 16).toByte()
            out[offset++] = (ciphertext.size ushr 8).toByte()
            out[offset++] = ciphertext.size.toByte()
            System.arraycopy(ciphertext, 0, out, offset, ciphertext.size)
            offset += ciphertext.size
            System.arraycopy(encodedAad, 0, out, offset, encodedAad.size)
            return out
        }

        private fun buildHeader(
            algorithm: EnvelopeAlgorithm,
            kdf: EnvelopeKdf,
            iterations: Int,
            salt: ByteArray,
            iv: ByteArray
        ): ByteArray {
            val out = ByteArrayOutputStream(64)
            out.write(CryptoConstants.ENVELOPE_MAGIC)
            out.write(CryptoConstants.ENVELOPE_VERSION)
            out.write(algorithm.id)
            out.write(kdf.id)
            if (kdf == EnvelopeKdf.PBKDF2_HMAC_SHA256) {
                writeInt(out, iterations)
                writeU16(out, salt.size)
                out.write(salt)
            }
            writeU16(out, iv.size)
            out.write(iv)
            return out.toByteArray()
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

    private class Cursor(private val bytes: ByteArray) {
        private var position = 0

        fun remaining(): Int = bytes.size - position

        private fun require(count: Int) {
            if (count < 0 || count > remaining()) {
                fail(CryptoErrorCode.INVALID_ENVELOPE, "Truncated envelope")
            }
        }

        fun readByte(): Int {
            require(1)
            return bytes[position++].toInt() and 0xFF
        }

        fun readU16(): Int {
            require(2)
            val value = ((bytes[position].toInt() and 0xFF) shl 8) or
                (bytes[position + 1].toInt() and 0xFF)
            position += 2
            return value
        }

        fun readInt(): Int {
            require(4)
            val value = ((bytes[position].toInt() and 0xFF) shl 24) or
                ((bytes[position + 1].toInt() and 0xFF) shl 16) or
                ((bytes[position + 2].toInt() and 0xFF) shl 8) or
                (bytes[position + 3].toInt() and 0xFF)
            position += 4
            return value
        }

        fun readBytes(count: Int): ByteArray {
            require(count)
            val out = bytes.copyOfRange(position, position + count)
            position += count
            return out
        }
    }
}
