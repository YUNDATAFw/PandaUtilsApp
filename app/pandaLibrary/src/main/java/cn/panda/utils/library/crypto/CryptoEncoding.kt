package cn.panda.utils.library.crypto

import cn.panda.utils.library.crypto.internal.Base64Codec
import cn.panda.utils.library.crypto.internal.HexCodec
import cn.panda.utils.library.crypto.internal.cryptoCall
import java.security.MessageDigest

/** 与加密模块配套的十六进制 / Base64 编解码工具，不依赖 Android API。 */
object CryptoEncoding {

    @JvmStatic
    fun toHex(bytes: ByteArray): String = HexCodec.encode(bytes)

    @JvmStatic
    fun fromHex(hex: String): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.INVALID_ARGUMENT, "Invalid hex string") {
            HexCodec.decode(hex)
        }

    @JvmStatic
    fun toBase64(bytes: ByteArray): String =
        Base64Codec.encode(bytes, urlSafe = false, padding = true)

    @JvmStatic
    fun fromBase64(text: String): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64 string") {
            Base64Codec.decode(stripWhitespace(text), urlSafe = false, requirePadding = true)
        }

    @JvmStatic
    fun toBase64Url(bytes: ByteArray): String =
        Base64Codec.encode(bytes, urlSafe = true, padding = false)

    @JvmStatic
    fun fromBase64Url(text: String): CryptoResult<ByteArray> =
        cryptoCall(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64URL string") {
            Base64Codec.decode(stripWhitespace(text), urlSafe = true, requirePadding = false)
        }

    /** 常量时间比较，避免通过比较耗时推测校验结果。 */
    @JvmStatic
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        MessageDigest.isEqual(a, b)

    internal fun stripWhitespace(text: String): String {
        if (text.none { it.isWhitespace() }) return text
        val builder = StringBuilder(text.length)
        for (ch in text) {
            if (!ch.isWhitespace()) builder.append(ch)
        }
        return builder.toString()
    }
}
