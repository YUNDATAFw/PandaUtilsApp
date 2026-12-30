package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.Base64Codec
import cn.panda.utils.library.crypto.internal.CryptoFailureException
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.requireEcPrivateKey
import cn.panda.utils.library.crypto.internal.requireEcPublicKey
import cn.panda.utils.library.crypto.internal.requireRsaPrivateKey
import cn.panda.utils.library.crypto.internal.requireRsaPublicKey
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * 密钥导入导出。
 *
 * - AES / HMAC 对称密钥：`AES-128:<Base64>`、`AES-256:<Base64>`、`HMAC-SHA256:<Base64>`
 * - RSA / EC 公钥：X.509 SubjectPublicKeyInfo，PEM `PUBLIC KEY` 或单行 Base64 DER
 * - RSA / EC 私钥：PKCS#8 PrivateKeyInfo，PEM `PRIVATE KEY` 或单行 Base64 DER
 * - 不支持加密私钥 PEM（`ENCRYPTED PRIVATE KEY`）与 PKCS#1 PEM
 */
object CryptoKeyCodec {

    private const val AES_128_PREFIX = "AES-128"
    private const val AES_256_PREFIX = "AES-256"
    private const val HMAC_PREFIX = "HMAC-SHA256"
    private const val PEM_PUBLIC = "PUBLIC KEY"
    private const val PEM_PRIVATE = "PRIVATE KEY"

    @JvmStatic
    fun exportSecretKey(key: SecretKey): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Secret key export failed") {
            val algorithm = key.algorithm
            val source = key.encoded ?: fail(
                CryptoErrorCode.INVALID_KEY,
                "Secret key must be an exportable JCA key"
            )
            val encoded = source.copyOf()
            source.fill(0)
            try {
                when (algorithm) {
                    "AES" -> when (encoded.size) {
                        16 -> "$AES_128_PREFIX:${Base64Codec.encode(encoded, urlSafe = false, padding = true)}"
                        32 -> "$AES_256_PREFIX:${Base64Codec.encode(encoded, urlSafe = false, padding = true)}"
                        else -> fail(CryptoErrorCode.INVALID_KEY, "Only AES-128 and AES-256 keys are supported")
                    }
                    "HmacSHA256", "HMAC" -> {
                        if (encoded.size !in 16..1024) {
                            fail(CryptoErrorCode.INVALID_KEY, "HMAC key length must be between 128 and 8192 bits")
                        }
                        "$HMAC_PREFIX:${Base64Codec.encode(encoded, urlSafe = false, padding = true)}"
                    }
                    else -> fail(
                        CryptoErrorCode.UNSUPPORTED_ALGORITHM,
                        "Unsupported secret key algorithm: $algorithm"
                    )
                }
            } finally {
                encoded.fill(0)
            }
        }

    @JvmStatic
    fun importSecretKey(encoded: String): CryptoResult<SecretKey> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Secret key import failed") {
            val text = encoded.trim()
            val separator = text.indexOf(':')
            if (separator <= 0 || separator == text.length - 1) {
                fail(
                    CryptoErrorCode.KEY_ENCODING_ERROR,
                    "Secret key must use format ALGORITHM:Base64"
                )
            }
            val prefix = text.substring(0, separator)
            val payload = text.substring(separator + 1)
            val bytes = decodeKeyBase64(payload)
            try {
                when (prefix) {
                    AES_128_PREFIX -> {
                        if (bytes.size != 16) {
                            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "AES-128 key must be 16 bytes")
                        }
                        SecretKeySpec(bytes, "AES")
                    }
                    AES_256_PREFIX -> {
                        if (bytes.size != 32) {
                            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "AES-256 key must be 32 bytes")
                        }
                        SecretKeySpec(bytes, "AES")
                    }
                    HMAC_PREFIX -> {
                        if (bytes.size !in 16..1024) {
                            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "HMAC key must be 16..1024 bytes")
                        }
                        SecretKeySpec(bytes, "HmacSHA256")
                    }
                    else -> fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Unsupported secret key prefix: $prefix")
                }
            } finally {
                bytes.fill(0)
            }
        }

    @JvmStatic
    fun exportPublicKeyPem(key: PublicKey): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Public key export failed") {
            val der = publicKeyDer(key)
            try {
                toPem(PEM_PUBLIC, der)
            } finally {
                der.fill(0)
            }
        }

    @JvmStatic
    fun exportPublicKeyBase64(key: PublicKey): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Public key export failed") {
            val der = publicKeyDer(key)
            try {
                Base64Codec.encode(der, urlSafe = false, padding = true)
            } finally {
                der.fill(0)
            }
        }

    @JvmStatic
    fun exportPrivateKeyPem(key: PrivateKey): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Private key export failed") {
            val der = privateKeyDer(key)
            try {
                toPem(PEM_PRIVATE, der)
            } finally {
                der.fill(0)
            }
        }

    @JvmStatic
    fun exportPrivateKeyBase64(key: PrivateKey): CryptoResult<String> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Private key export failed") {
            val der = privateKeyDer(key)
            try {
                Base64Codec.encode(der, urlSafe = false, padding = true)
            } finally {
                der.fill(0)
            }
        }

    @JvmStatic
    fun importPublicKey(pemOrBase64: String): CryptoResult<PublicKey> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Public key import failed") {
            val der = parsePemOrBase64(pemOrBase64, PEM_PUBLIC)
            try {
                decodePublicKey(der)
            } finally {
                der.fill(0)
            }
        }

    @JvmStatic
    fun importPublicKey(der: ByteArray): CryptoResult<PublicKey> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Public key import failed") {
            decodePublicKey(der)
        }

    @JvmStatic
    fun importPrivateKey(pemOrBase64: String): CryptoResult<PrivateKey> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Private key import failed") {
            val der = parsePemOrBase64(pemOrBase64, PEM_PRIVATE)
            try {
                decodePrivateKey(der)
            } finally {
                der.fill(0)
            }
        }

    @JvmStatic
    fun importPrivateKey(der: ByteArray): CryptoResult<PrivateKey> =
        cryptoCall(CryptoErrorCode.KEY_ENCODING_ERROR, "Private key import failed") {
            decodePrivateKey(der)
        }

    private fun publicKeyDer(key: PublicKey): ByteArray {
        if (key.algorithm != "RSA" && key.algorithm != "EC") {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Only RSA and EC public keys are supported")
        }
        val source = key.encoded ?: fail(CryptoErrorCode.INVALID_KEY, "Public key has no encoded form")
        val der = source.copyOf()
        source.fill(0)
        return der
    }

    private fun privateKeyDer(key: PrivateKey): ByteArray {
        if (key.algorithm != "RSA" && key.algorithm != "EC") {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "Only RSA and EC private keys are supported")
        }
        val source = key.encoded ?: fail(CryptoErrorCode.INVALID_KEY, "Private key has no encoded form")
        val der = source.copyOf()
        source.fill(0)
        return der
    }

    private fun decodePublicKey(der: ByteArray): PublicKey {
        if (der.isEmpty()) fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Public key data is empty")
        var lastError: Exception? = null
        for (algorithm in listOf("RSA", "EC")) {
            try {
                val key = KeyFactory.getInstance(algorithm).generatePublic(X509EncodedKeySpec(der))
                validateImportedPublicKey(key)
                return key
            } catch (e: GeneralSecurityException) {
                lastError = e
            } catch (e: CryptoFailureException) {
                throw e
            }
        }
        fail(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            "Invalid or unsupported public key${lastError?.message?.let { ": $it" } ?: ""}"
        )
    }

    private fun decodePrivateKey(der: ByteArray): PrivateKey {
        if (der.isEmpty()) fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Private key data is empty")
        var lastError: Exception? = null
        for (algorithm in listOf("RSA", "EC")) {
            try {
                val key = KeyFactory.getInstance(algorithm).generatePrivate(PKCS8EncodedKeySpec(der))
                validateImportedPrivateKey(key)
                return key
            } catch (e: GeneralSecurityException) {
                lastError = e
            } catch (e: CryptoFailureException) {
                throw e
            }
        }
        fail(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            "Invalid or unsupported private key${lastError?.message?.let { ": $it" } ?: ""}"
        )
    }

    private fun validateImportedPublicKey(key: PublicKey) {
        when (key.algorithm) {
            "RSA" -> requireRsaPublicKey(key, CryptoErrorCode.KEY_ENCODING_ERROR)
            "EC" -> requireEcPublicKey(key, code = CryptoErrorCode.KEY_ENCODING_ERROR)
            else -> fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Unsupported public key algorithm: ${key.algorithm}")
        }
    }

    private fun validateImportedPrivateKey(key: PrivateKey) {
        when (key.algorithm) {
            "RSA" -> requireRsaPrivateKey(key, CryptoErrorCode.KEY_ENCODING_ERROR)
            "EC" -> requireEcPrivateKey(key, code = CryptoErrorCode.KEY_ENCODING_ERROR)
            else -> fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Unsupported private key algorithm: ${key.algorithm}")
        }
    }

    private fun decodeKeyBase64(text: String): ByteArray {
        return try {
            Base64Codec.decode(text.trim(), urlSafe = false, requirePadding = true)
        } catch (e: CryptoFailureException) {
            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Invalid Base64 key data")
        }
    }

    private fun parsePemOrBase64(text: String, expectedType: String): ByteArray {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Key data is empty")
        if (!normalized.contains("-----BEGIN")) {
            if (normalized.contains("-----END")) {
                fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Invalid PEM data")
            }
            val compact = CryptoEncoding.stripWhitespace(normalized)
            if (compact.isEmpty()) fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Key data is empty")
            return decodeKeyBase64(compact)
        }
        val lines = normalized.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 3) fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Invalid PEM block")
        val beginPrefix = "-----BEGIN "
        val beginSuffix = "-----"
        val first = lines.first()
        if (!first.startsWith(beginPrefix) || !first.endsWith(beginSuffix)) {
            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Invalid PEM header")
        }
        val type = first.substring(beginPrefix.length, first.length - beginSuffix.length)
        if (type == "ENCRYPTED PRIVATE KEY") {
            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Encrypted private key PEM is not supported")
        }
        if (type != expectedType) {
            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Expected PEM type $expectedType, got $type")
        }
        if (lines.last() != "-----END $expectedType-----") {
            fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Invalid or mismatched PEM footer")
        }
        for (i in 1 until lines.size - 1) {
            if (lines[i].startsWith("-----")) {
                fail(CryptoErrorCode.KEY_ENCODING_ERROR, "Multiple PEM blocks are not supported")
            }
        }
        val compact = lines.subList(1, lines.size - 1).joinToString("")
        return decodeKeyBase64(compact)
    }

    private fun toPem(type: String, der: ByteArray): String {
        val base64 = Base64Codec.encode(der, urlSafe = false, padding = true)
        val builder = StringBuilder(base64.length + base64.length / 64 + 64)
        builder.append("-----BEGIN ").append(type).append("-----\n")
        var index = 0
        while (index < base64.length) {
            val end = minOf(index + 64, base64.length)
            builder.append(base64, index, end).append('\n')
            index = end
        }
        builder.append("-----END ").append(type).append("-----")
        return builder.toString()
    }
}
