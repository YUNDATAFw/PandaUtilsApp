package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.EcCurve
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey

internal fun requireRsaPublicKey(
    key: PublicKey,
    code: CryptoErrorCode = CryptoErrorCode.INVALID_KEY
): RSAPublicKey {
    val rsa = key as? RSAPublicKey
        ?: fail(code, "Expected an RSA public key")
    val bits = rsa.modulus.bitLength()
    if (bits !in CryptoConstants.MIN_RSA_BITS..CryptoConstants.MAX_RSA_BITS) {
        fail(
            code,
            "RSA key size must be between ${CryptoConstants.MIN_RSA_BITS} and ${CryptoConstants.MAX_RSA_BITS} bits"
        )
    }
    return rsa
}

internal fun requireRsaPrivateKey(
    key: PrivateKey,
    code: CryptoErrorCode = CryptoErrorCode.INVALID_KEY
): RSAPrivateKey {
    val rsa = key as? RSAPrivateKey
        ?: fail(code, "Expected an RSA private key")
    val bits = rsa.modulus.bitLength()
    if (bits !in CryptoConstants.MIN_RSA_BITS..CryptoConstants.MAX_RSA_BITS) {
        fail(
            code,
            "RSA key size must be between ${CryptoConstants.MIN_RSA_BITS} and ${CryptoConstants.MAX_RSA_BITS} bits"
        )
    }
    return rsa
}

internal fun requireEcPublicKey(
    key: PublicKey,
    expectedCurve: EcCurve? = null,
    code: CryptoErrorCode = CryptoErrorCode.INVALID_KEY
): ECPublicKey {
    val ec = key as? ECPublicKey
        ?: fail(code, "Expected an EC public key")
    validateEcFieldSize(ec.params.curve.field.fieldSize, expectedCurve, code)
    return ec
}

internal fun requireEcPrivateKey(
    key: PrivateKey,
    expectedCurve: EcCurve? = null,
    code: CryptoErrorCode = CryptoErrorCode.INVALID_KEY
): ECPrivateKey {
    val ec = key as? ECPrivateKey
        ?: fail(code, "Expected an EC private key")
    validateEcFieldSize(ec.params.curve.field.fieldSize, expectedCurve, code)
    return ec
}

private fun validateEcFieldSize(fieldSize: Int, expectedCurve: EcCurve?, code: CryptoErrorCode) {
    if (expectedCurve != null) {
        if (fieldSize != expectedCurve.fieldSize) {
            fail(code, "Expected an EC key on curve ${expectedCurve.jcaName}")
        }
        return
    }
    if (fieldSize != EcCurve.P256.fieldSize && fieldSize != EcCurve.P384.fieldSize) {
        fail(code, "Only P-256 and P-384 EC keys are supported")
    }
}
