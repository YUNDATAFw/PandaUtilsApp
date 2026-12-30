package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoErrorCode

/**
 * 纯 Kotlin 的 RFC 4648 Base64 / Hex 编解码。
 *
 * 不使用 android.util.Base64 或 java.util.Base64，保证核心加密逻辑可在 JVM 单元测试中运行，
 * 并兼容 minSdk 24（java.util.Base64 需要 API 26）。
 */
internal object Base64Codec {
    private const val STD_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val stdDecode = buildDecodeTable(STD_ALPHABET)
    private val urlDecode = buildDecodeTable(URL_ALPHABET)

    private fun buildDecodeTable(alphabet: String): IntArray {
        val table = IntArray(128) { -1 }
        for (i in alphabet.indices) table[alphabet[i].code] = i
        return table
    }

    fun encode(data: ByteArray, urlSafe: Boolean = false, padding: Boolean = true): String {
        if (data.isEmpty()) return ""
        val alphabet = if (urlSafe) URL_ALPHABET else STD_ALPHABET
        val builder = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        val n = data.size
        while (i + 2 < n) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = data[i + 1].toInt() and 0xFF
            val b2 = data[i + 2].toInt() and 0xFF
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            builder.append(alphabet[triple ushr 18 and 0x3F])
            builder.append(alphabet[triple ushr 12 and 0x3F])
            builder.append(alphabet[triple ushr 6 and 0x3F])
            builder.append(alphabet[triple and 0x3F])
            i += 3
        }
        when (n - i) {
            1 -> {
                val b0 = data[i].toInt() and 0xFF
                builder.append(alphabet[b0 ushr 2])
                builder.append(alphabet[(b0 and 0x03) shl 4])
                if (padding) builder.append("==")
            }
            2 -> {
                val b0 = data[i].toInt() and 0xFF
                val b1 = data[i + 1].toInt() and 0xFF
                builder.append(alphabet[b0 ushr 2])
                builder.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
                builder.append(alphabet[(b1 and 0x0F) shl 2])
                if (padding) builder.append('=')
            }
        }
        return builder.toString()
    }

    fun decode(text: String, urlSafe: Boolean = false, requirePadding: Boolean = true): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        val table = if (urlSafe) urlDecode else stdDecode
        val n = text.length
        val dataLen: Int
        if (requirePadding) {
            if (n % 4 != 0) fail(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64 length")
            var pad = 0
            if (text[n - 1] == '=') {
                pad = 1
                if (n >= 2 && text[n - 2] == '=') pad = 2
            }
            val end = n - pad
            for (i in 0 until end) {
                if (text[i] == '=') fail(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64 padding")
            }
            dataLen = end
        } else {
            for (ch in text) {
                if (ch == '=') fail(CryptoErrorCode.INVALID_ARGUMENT, "Unexpected Base64 padding")
            }
            dataLen = n
        }

        val rem = dataLen % 4
        if (rem == 1) fail(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64 length")
        val outLen = (dataLen / 4) * 3 + when (rem) {
            2 -> 1
            3 -> 2
            else -> 0
        }
        val out = ByteArray(outLen)
        var inPos = 0
        var outPos = 0

        fun valueAt(index: Int): Int {
            val code = text[index].code
            if (code >= 128) fail(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64 character")
            val value = table[code]
            if (value < 0) fail(CryptoErrorCode.INVALID_ARGUMENT, "Invalid Base64 character")
            return value
        }

        while (inPos + 4 <= dataLen) {
            val a = valueAt(inPos)
            val b = valueAt(inPos + 1)
            val c = valueAt(inPos + 2)
            val d = valueAt(inPos + 3)
            val triple = (a shl 18) or (b shl 12) or (c shl 6) or d
            out[outPos++] = (triple ushr 16).toByte()
            out[outPos++] = (triple ushr 8).toByte()
            out[outPos++] = triple.toByte()
            inPos += 4
        }
        when (rem) {
            2 -> {
                val a = valueAt(inPos)
                val b = valueAt(inPos + 1)
                if ((b and 0x0F) != 0) fail(CryptoErrorCode.INVALID_ARGUMENT, "Non-canonical Base64")
                out[outPos] = ((a shl 2) or (b ushr 4)).toByte()
            }
            3 -> {
                val a = valueAt(inPos)
                val b = valueAt(inPos + 1)
                val c = valueAt(inPos + 2)
                if ((c and 0x03) != 0) fail(CryptoErrorCode.INVALID_ARGUMENT, "Non-canonical Base64")
                val triple = (a shl 12) or (b shl 6) or c
                out[outPos++] = (triple ushr 10).toByte()
                out[outPos] = (triple ushr 2).toByte()
            }
        }
        return out
    }
}

internal object HexCodec {
    private const val DIGITS = "0123456789abcdef"

    fun encode(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and 0xFF
            chars[i * 2] = DIGITS[value ushr 4]
            chars[i * 2 + 1] = DIGITS[value and 0x0F]
        }
        return String(chars)
    }

    fun decode(text: String): ByteArray {
        val builder = StringBuilder(text.length)
        for (ch in text) {
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') continue
            builder.append(ch)
        }
        if (builder.length % 2 != 0) {
            fail(CryptoErrorCode.INVALID_ARGUMENT, "Hex string must contain an even number of digits")
        }
        val out = ByteArray(builder.length / 2)
        for (i in out.indices) {
            val high = nibble(builder[i * 2])
            val low = nibble(builder[i * 2 + 1])
            out[i] = ((high shl 4) or low).toByte()
        }
        return out
    }

    private fun nibble(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> fail(CryptoErrorCode.INVALID_ARGUMENT, "Invalid hex character")
    }
}
