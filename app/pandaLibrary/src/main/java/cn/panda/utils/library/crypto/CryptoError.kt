package cn.panda.utils.library.crypto

/** 加密工具统一错误码。 */
enum class CryptoErrorCode {
    INVALID_ARGUMENT,
    INVALID_ENVELOPE,
    UNSUPPORTED_VERSION,
    UNSUPPORTED_ALGORITHM,
    INVALID_KEY,
    KEY_GENERATION_FAILED,
    KEY_ENCODING_ERROR,
    ENCRYPTION_FAILED,
    DECRYPTION_FAILED,
    AUTHENTICATION_FAILED,
    DIGEST_FAILED,
    MAC_FAILED,
    SIGNATURE_FAILED,
    PAYLOAD_TOO_LARGE,
    IO_ERROR,
    KEYSTORE_UNAVAILABLE,
    KEY_NOT_FOUND,
    KEY_ALREADY_EXISTS,
    STRONGBOX_UNAVAILABLE,
    KEY_INVALIDATED,
    KEY_USER_NOT_AUTHENTICATED,
    UNSUPPORTED_OPERATION
}

/**
 * 结构化错误信息。
 *
 * 库不会在错误信息中放入明文、密钥、口令或密文内容。
 */
data class CryptoError(
    val code: CryptoErrorCode,
    val message: String
)
