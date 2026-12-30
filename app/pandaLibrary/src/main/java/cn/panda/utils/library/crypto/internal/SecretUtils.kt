package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.CryptoEncoding
import cn.panda.utils.library.crypto.SymmetricAlgorithm
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.SecretKey

private val SECURE_RANDOM = SecureRandom()

internal fun randomBytes(size: Int): ByteArray {
    if (size < 0) fail(CryptoErrorCode.INVALID_ARGUMENT, "Random byte count must not be negative")
    val out = ByteArray(size)
    SECURE_RANDOM.nextBytes(out)
    return out
}

/** 将口令 CharArray 转为 UTF-8 字节，不创建不可擦除的 String。调用方负责清零返回的数组。 */
internal fun passwordToUtf8(password: CharArray): ByteArray {
    val encoder = StandardCharsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    val buffer = encoder.encode(CharBuffer.wrap(password))
    val out = ByteArray(buffer.remaining())
    buffer.get(out)
    if (buffer.hasArray()) buffer.array().fill(0)
    return out
}

internal fun requirePasswordBytes(password: CharArray): ByteArray {
    if (password.isEmpty()) fail(CryptoErrorCode.INVALID_ARGUMENT, "Password must not be empty")
    return passwordToUtf8(password)
}

internal fun validateIterations(iterations: Int, code: CryptoErrorCode = CryptoErrorCode.INVALID_ARGUMENT) {
    if (iterations !in CryptoConstants.MIN_PBKDF2_ITERATIONS..CryptoConstants.MAX_PBKDF2_ITERATIONS) {
        fail(
            code,
            "PBKDF2 iterations must be between ${CryptoConstants.MIN_PBKDF2_ITERATIONS} and " +
                "${CryptoConstants.MAX_PBKDF2_ITERATIONS}"
        )
    }
}

internal fun validateAad(aad: ByteArray?) {
    if (aad != null && aad.size > CryptoConstants.MAX_AAD_BYTES) {
        fail(CryptoErrorCode.INVALID_ARGUMENT, "AAD must not exceed ${CryptoConstants.MAX_AAD_BYTES} bytes")
    }
}

internal fun aesKeyBytes(key: SecretKey, algorithm: SymmetricAlgorithm): ByteArray {
    if (key.algorithm != "AES") {
        fail(CryptoErrorCode.INVALID_KEY, "Expected an AES key, got ${key.algorithm}")
    }
    val encoded = key.encoded ?: fail(
        CryptoErrorCode.INVALID_KEY,
        "AES key must be an exportable JCA SecretKey"
    )
    val bytes = encoded.copyOf()
    encoded.fill(0)
    if (bytes.size != algorithm.keyBytes) {
        bytes.fill(0)
        fail(
            CryptoErrorCode.INVALID_KEY,
            "${algorithm.name} requires a ${algorithm.keyBits}-bit AES key"
        )
    }
    return bytes
}

internal fun hmacKeyBytes(key: SecretKey): ByteArray {
    val algorithm = key.algorithm
    if (algorithm != "HmacSHA256" && algorithm != "HMAC") {
        fail(CryptoErrorCode.INVALID_KEY, "Expected an HMAC-SHA256 key, got $algorithm")
    }
    val encoded = key.encoded ?: fail(
        CryptoErrorCode.INVALID_KEY,
        "HMAC key must be an exportable JCA SecretKey"
    )
    val bytes = encoded.copyOf()
    encoded.fill(0)
    if (bytes.size < 16 || bytes.size > 1024) {
        bytes.fill(0)
        fail(CryptoErrorCode.INVALID_KEY, "HMAC key length must be between 128 and 8192 bits")
    }
    return bytes
}

internal fun encodeAad(externalAad: ByteArray?): ByteArray {
    val aad = externalAad ?: ByteArray(0)
    val out = ByteArray(4 + aad.size)
    out[0] = (aad.size ushr 24).toByte()
    out[1] = (aad.size ushr 16).toByte()
    out[2] = (aad.size ushr 8).toByte()
    out[3] = aad.size.toByte()
    System.arraycopy(aad, 0, out, 4, aad.size)
    return out
}

/** 常量时间字符串比较（仅用于非敏感标识或测试辅助，不用于密钥比较）。 */
internal fun secureEqualsString(a: String, b: String): Boolean =
    CryptoEncoding.constantTimeEquals(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
