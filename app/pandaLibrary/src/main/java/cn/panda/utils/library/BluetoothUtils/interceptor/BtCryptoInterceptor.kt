package cn.panda.utils.library.BluetoothUtils.interceptor

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-GCM 消息载荷加密拦截器（P3 PIN/PSK 会话密钥）。
 *
 * 输出格式 `[iv:12][ciphertext+tag]`，flags 置位 [BtFrame.Flags.ENCRYPTED]。
 * 认证握手控制帧携带 `x-bt-auth` 头，本拦截器跳过加解密，避免握手循环。
 * 密钥由 [deriveSessionKey] 从共享秘密与双方 HELLO 随机数确定性派生，不传输密钥本身。
 */
class BtCryptoInterceptor internal constructor(
    private val sessionKey: ByteArray,
    private val random: SecureRandom = SecureRandom()
) : BtInterceptor {

    init {
        require(sessionKey.size == 32) { "AES-256 session key must be 32 bytes" }
    }

    override fun onSend(context: BtInterceptor.Context): ByteArray {
        if (isAuthControl(context.headers)) return context.payload
        return try {
            val iv = ByteArray(IV_LENGTH).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec(), GCMParameterSpec(TAG_BITS, iv))
            val encrypted = cipher.doFinal(context.payload)
            val out = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(encrypted, 0, out, iv.size, encrypted.size)
            context.flags = context.flags or ENCRYPTED_FLAG
            out
        } catch (t: Throwable) {
            throw BtError.AuthFailed("AES-GCM encrypt failed: ${t.message}", cause = t)
        }
    }

    override fun onReceive(context: BtInterceptor.Context): ByteArray {
        if (isAuthControl(context.headers) || (context.flags and ENCRYPTED_FLAG) == 0) {
            return context.payload
        }
        val data = context.payload
        if (data.size <= IV_LENGTH + TAG_BYTES) {
            throw BtError.Protocol(BtStage.RECEIVE, "Encrypted payload too short: ${data.size}B")
        }
        return try {
            val iv = data.copyOfRange(0, IV_LENGTH)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(data, IV_LENGTH, data.size - IV_LENGTH)
        } catch (t: Throwable) {
            throw BtError.AuthFailed("AES-GCM decrypt failed: ${t.message}", cause = t)
        }
    }

    /** 认证握手挑战响应：HMAC-SHA256(sessionKey, tag || challenge)。 */
    fun proof(tag: String, challenge: ByteArray): ByteArray = try {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(keySpec())
        mac.doFinal(tag.toByteArray(Charsets.UTF_8) + challenge)
    } catch (t: Throwable) {
        throw BtError.AuthFailed("HMAC failed: ${t.message}", cause = t)
    }

    private fun keySpec(): SecretKeySpec = SecretKeySpec(sessionKey, "AES")

    companion object {
        const val AUTH_HEADER = "x-bt-auth"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        private const val ENCRYPTED_FLAG = 1 shl 3

        fun isAuthControl(headers: Map<String, List<String>>): Boolean =
            headers[AUTH_HEADER]?.firstOrNull() == "1"

        /** 由共享秘密、握手随机数及双方 deviceId 派生 32B 会话密钥。 */
        fun deriveSessionKey(
            secret: String,
            nonce: ByteArray,
            deviceIdA: String,
            deviceIdB: String
        ): ByteArray {
            val (first, second) = if (deviceIdA.compareTo(deviceIdB) <= 0) {
                deviceIdA to deviceIdB
            } else {
                deviceIdB to deviceIdA
            }
            val input = "panda-bt-v1|".toByteArray(Charsets.UTF_8) +
                secret.toByteArray(Charsets.UTF_8) + "|".toByteArray(Charsets.UTF_8) +
                nonce + "|".toByteArray(Charsets.UTF_8) +
                first.toByteArray(Charsets.UTF_8) + "|".toByteArray(Charsets.UTF_8) +
                second.toByteArray(Charsets.UTF_8)
            return MessageDigest.getInstance("SHA-256").digest(input)
        }
    }
}
