package cn.panda.utils.library.crypto

/** 对称加密算法。 */
enum class SymmetricAlgorithm(val keyBits: Int, val isAead: Boolean) {
    AES_128_GCM(128, true),
    AES_256_GCM(256, true),
    AES_128_CBC_HMAC_SHA256(128, false),
    AES_256_CBC_HMAC_SHA256(256, false);

    val keyBytes: Int get() = keyBits / 8
    val isFileStreamingSupported: Boolean get() = this == AES_128_GCM || this == AES_256_GCM
}

/** 摘要算法（仅提供安全算法，不包含 MD5 / SHA-1）。 */
enum class DigestAlgorithm(val jcaName: String) {
    SHA_256("SHA-256"),
    SHA_512("SHA-512")
}

/** 数字签名算法。 */
enum class SignatureAlgorithm(val jcaName: String, val isRsa: Boolean) {
    RSA_PSS_SHA256("SHA256withRSA/PSS", true),
    RSA_PKCS1_SHA256("SHA256withRSA", true),
    ECDSA_SHA256("SHA256withECDSA", false),
    ECDSA_SHA384("SHA384withECDSA", false)
}

/** 支持的椭圆曲线。 */
enum class EcCurve(val jcaName: String, val fieldSize: Int) {
    P256("secp256r1", 256),
    P384("secp384r1", 384)
}
