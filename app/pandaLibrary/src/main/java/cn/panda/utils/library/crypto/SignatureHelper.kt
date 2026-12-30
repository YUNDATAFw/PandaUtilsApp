package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.CryptoConstants
import cn.panda.utils.library.crypto.internal.cryptoCall
import cn.panda.utils.library.crypto.internal.fail
import cn.panda.utils.library.crypto.internal.requireEcPrivateKey
import cn.panda.utils.library.crypto.internal.requireEcPublicKey
import cn.panda.utils.library.crypto.internal.requireRsaPrivateKey
import cn.panda.utils.library.crypto.internal.requireRsaPublicKey
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.SignatureException
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec

/**
 * RSA / ECDSA 数字签名与验签。
 *
 * ECDSA 签名输出为 JCA 标准 DER 编码；RSA-PSS 固定使用 SHA-256 / MGF1-SHA256 / salt 32 字节。
 */
object SignatureHelper {

    @JvmStatic
    fun sign(
        data: ByteArray,
        privateKey: PrivateKey,
        algorithm: SignatureAlgorithm
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "Signing failed") {
            signInternal(privateKey, algorithm) { signature -> signature.update(data) }
        }

    @JvmStatic
    fun signFile(
        file: File,
        privateKey: PrivateKey,
        algorithm: SignatureAlgorithm
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "File signing failed") {
            FileInputStream(file).use { input ->
                signInternal(privateKey, algorithm) { signature -> updateWithStream(signature, input) }
            }
        }

    /** 不关闭传入的输入流。 */
    @JvmStatic
    fun signStream(
        input: InputStream,
        privateKey: PrivateKey,
        algorithm: SignatureAlgorithm
    ): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "Stream signing failed") {
            signInternal(privateKey, algorithm) { signature -> updateWithStream(signature, input) }
        }

    @JvmStatic
    fun verify(
        data: ByteArray,
        signatureBytes: ByteArray,
        publicKey: PublicKey,
        algorithm: SignatureAlgorithm
    ): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "Signature verification failed") {
            verifyInternal(publicKey, signatureBytes, algorithm) { signature ->
                signature.update(data)
            }
        }

    @JvmStatic
    fun verifyFile(
        file: File,
        signatureBytes: ByteArray,
        publicKey: PublicKey,
        algorithm: SignatureAlgorithm
    ): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "File signature verification failed") {
            FileInputStream(file).use { input ->
                verifyInternal(publicKey, signatureBytes, algorithm) { signature ->
                    updateWithStream(signature, input)
                }
            }
        }

    /** 不关闭传入的输入流。 */
    @JvmStatic
    fun verifyStream(
        input: InputStream,
        signatureBytes: ByteArray,
        publicKey: PublicKey,
        algorithm: SignatureAlgorithm
    ): CryptoResult<Boolean> =
        cryptoCall(CryptoErrorCode.SIGNATURE_FAILED, "Stream signature verification failed") {
            verifyInternal(publicKey, signatureBytes, algorithm) { signature ->
                updateWithStream(signature, input)
            }
        }

    private inline fun signInternal(
        privateKey: PrivateKey,
        algorithm: SignatureAlgorithm,
        update: (Signature) -> Unit
    ): ByteArray {
        validatePrivateKey(privateKey, algorithm)
        val signature = createSignature(algorithm)
        try {
            signature.initSign(privateKey)
        } catch (e: java.security.InvalidKeyException) {
            fail(CryptoErrorCode.INVALID_KEY, "Invalid private key for ${algorithm.name}")
        } catch (e: java.security.InvalidAlgorithmParameterException) {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "${algorithm.name} is not supported by this provider")
        }
        update(signature)
        return signature.sign()
    }

    private inline fun verifyInternal(
        publicKey: PublicKey,
        signatureBytes: ByteArray,
        algorithm: SignatureAlgorithm,
        update: (Signature) -> Unit
    ): Boolean {
        validatePublicKey(publicKey, algorithm)
        val signature = createSignature(algorithm)
        try {
            signature.initVerify(publicKey)
        } catch (e: java.security.InvalidKeyException) {
            fail(CryptoErrorCode.INVALID_KEY, "Invalid public key for ${algorithm.name}")
        } catch (e: java.security.InvalidAlgorithmParameterException) {
            fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "${algorithm.name} is not supported by this provider")
        }
        update(signature)
        return try {
            signature.verify(signatureBytes)
        } catch (e: SignatureException) {
            // 损坏或格式不正确的签名属于“验签不通过”，不是调用异常。
            false
        }
    }

    private fun createSignature(algorithm: SignatureAlgorithm): Signature {
        val signature = if (algorithm == SignatureAlgorithm.RSA_PSS_SHA256) {
            // Android Conscrypt/BC 与桌面 JDK 对 RSA-PSS 的算法名不同，按可用性回退。
            var created: Signature? = null
            for (name in listOf(algorithm.jcaName, "RSASSA-PSS", "SHA256withRSAandMGF1")) {
                try {
                    created = Signature.getInstance(name)
                    break
                } catch (e: java.security.NoSuchAlgorithmException) {
                    // 尝试下一个名称
                }
            }
            created ?: fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "RSA-PSS is not supported by this provider")
        } else {
            try {
                Signature.getInstance(algorithm.jcaName)
            } catch (e: java.security.NoSuchAlgorithmException) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "${algorithm.name} is not supported by this provider")
            }
        }
        if (algorithm == SignatureAlgorithm.RSA_PSS_SHA256) {
            try {
                signature.setParameter(
                    PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1)
                )
            } catch (e: java.security.InvalidAlgorithmParameterException) {
                fail(CryptoErrorCode.UNSUPPORTED_ALGORITHM, "RSA-PSS parameters are not supported")
            }
        }
        return signature
    }

    private fun validatePrivateKey(privateKey: PrivateKey, algorithm: SignatureAlgorithm) {
        if (algorithm.isRsa) {
            requireRsaPrivateKey(privateKey)
        } else {
            val curve = if (algorithm == SignatureAlgorithm.ECDSA_SHA256) EcCurve.P256 else EcCurve.P384
            requireEcPrivateKey(privateKey, curve)
        }
    }

    private fun validatePublicKey(publicKey: PublicKey, algorithm: SignatureAlgorithm) {
        if (algorithm.isRsa) {
            requireRsaPublicKey(publicKey)
        } else {
            val curve = if (algorithm == SignatureAlgorithm.ECDSA_SHA256) EcCurve.P256 else EcCurve.P384
            requireEcPublicKey(publicKey, curve)
        }
    }

    private fun updateWithStream(signature: Signature, input: InputStream) {
        val buffer = ByteArray(CryptoConstants.FILE_CHUNK_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) signature.update(buffer, 0, read)
        }
    }
}
