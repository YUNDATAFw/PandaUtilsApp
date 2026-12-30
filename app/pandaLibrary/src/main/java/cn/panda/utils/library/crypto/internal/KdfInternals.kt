package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** PBKDF2-HMAC-SHA256 与 HKDF-SHA256 的内部实现。 */
internal object KdfInternals {
    private const val HASH_LEN = 32

    /**
     * RFC 8018 PBKDF2-HMAC-SHA256。
     *
     * 不使用 SecretKeyFactory("PBKDF2withHmacSHA256")，因为 Android API 24/25 没有该算法实现。
     */
    fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        outputLengthBytes: Int
    ): ByteArray {
        if (iterations <= 0) fail(CryptoErrorCode.INVALID_ARGUMENT, "Iterations must be positive")
        if (salt.isEmpty()) fail(CryptoErrorCode.INVALID_ARGUMENT, "Salt must not be empty")
        if (outputLengthBytes <= 0 || outputLengthBytes > 1024) {
            fail(CryptoErrorCode.INVALID_ARGUMENT, "Derived key length is out of range")
        }

        val blocks = (outputLengthBytes + HASH_LEN - 1) / HASH_LEN
        val full = ByteArray(blocks * HASH_LEN)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val intBlock = ByteArray(4)
        val u = ByteArray(HASH_LEN)
        val t = ByteArray(HASH_LEN)
        try {
            var offset = 0
            for (blockIndex in 1..blocks) {
                intBlock[0] = (blockIndex ushr 24).toByte()
                intBlock[1] = (blockIndex ushr 16).toByte()
                intBlock[2] = (blockIndex ushr 8).toByte()
                intBlock[3] = blockIndex.toByte()

                mac.update(salt)
                mac.update(intBlock)
                mac.doFinal(u, 0)
                System.arraycopy(u, 0, t, 0, HASH_LEN)

                for (round in 2..iterations) {
                    mac.update(u)
                    mac.doFinal(u, 0)
                    for (i in 0 until HASH_LEN) {
                        t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                    }
                }
                System.arraycopy(t, 0, full, offset, HASH_LEN)
                offset += HASH_LEN
            }
            return full.copyOf(outputLengthBytes)
        } finally {
            u.fill(0)
            t.fill(0)
            full.fill(0)
        }
    }

    /** RFC 5869 HKDF-SHA256。 */
    fun hkdfSha256(
        ikm: ByteArray,
        info: ByteArray,
        length: Int,
        salt: ByteArray = ByteArray(HASH_LEN)
    ): ByteArray {
        if (ikm.isEmpty()) fail(CryptoErrorCode.INVALID_KEY, "HKDF input key material is empty")
        if (length <= 0 || length > 255 * HASH_LEN) {
            fail(CryptoErrorCode.INVALID_ARGUMENT, "HKDF output length is out of range")
        }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(HASH_LEN) else salt
        val prk = hmacSha256Raw(effectiveSalt, ikm)
        val okm = ByteArray(length)
        var previous = ByteArray(0)
        var generated = 0
        var counter = 1
        try {
            while (generated < length) {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(prk, "HmacSHA256"))
                if (previous.isNotEmpty()) mac.update(previous)
                mac.update(info)
                mac.update(counter.toByte())
                val block = mac.doFinal()
                previous.fill(0)
                previous = block
                val take = minOf(block.size, length - generated)
                System.arraycopy(block, 0, okm, generated, take)
                generated += take
                counter++
            }
            return okm
        } finally {
            prk.fill(0)
            previous.fill(0)
            if (effectiveSalt !== salt) effectiveSalt.fill(0)
        }
    }

    /** AES-CBC-HMAC 子密钥分离：主密钥 -> AES 加密密钥 + HMAC-SHA256 密钥。 */
    fun deriveCbcSubkeys(masterKey: ByteArray, aesKeyBytes: Int): Pair<ByteArray, ByteArray> {
        val enc = hkdfSha256(
            ikm = masterKey,
            info = "PandaUtils/AES-CBC-HMAC/v1/enc".toByteArray(Charsets.UTF_8),
            length = aesKeyBytes
        )
        val mac = hkdfSha256(
            ikm = masterKey,
            info = "PandaUtils/AES-CBC-HMAC/v1/mac".toByteArray(Charsets.UTF_8),
            length = 32
        )
        return enc to mac
    }

    fun hmacSha256Raw(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
