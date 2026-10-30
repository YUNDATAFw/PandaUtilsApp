package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.ImportFormatException;

/**
 * P3-5: 最小 Base64 实现（RFC 4648 标准字母表 + padding）。
 *
 * <p>没有使用 {@code android.util.Base64}：它在纯 JVM 单元测试里是 stub；
 * 也没有使用 {@code java.util.Base64}：Android 上要求 API 26，而本模块 minSdk = 24。
 */
final class RegistryBase64 {

    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] DECODE = new int[128];

    static {
        for (int i = 0; i < DECODE.length; i++) {
            DECODE[i] = -1;
        }
        for (int i = 0; i < ALPHABET.length; i++) {
            DECODE[ALPHABET[i]] = i;
        }
    }

    private RegistryBase64() {
    }

    static String encode(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder out = new StringBuilder((data.length + 2) / 3 * 4);
        int i = 0;
        while (i + 2 < data.length) {
            int triple = ((data[i] & 0xFF) << 16)
                    | ((data[i + 1] & 0xFF) << 8)
                    | (data[i + 2] & 0xFF);
            out.append(ALPHABET[(triple >>> 18) & 0x3F]);
            out.append(ALPHABET[(triple >>> 12) & 0x3F]);
            out.append(ALPHABET[(triple >>> 6) & 0x3F]);
            out.append(ALPHABET[triple & 0x3F]);
            i += 3;
        }
        int remaining = data.length - i;
        if (remaining == 1) {
            int triple = (data[i] & 0xFF) << 16;
            out.append(ALPHABET[(triple >>> 18) & 0x3F]);
            out.append(ALPHABET[(triple >>> 12) & 0x3F]);
            out.append("==");
        } else if (remaining == 2) {
            int triple = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8);
            out.append(ALPHABET[(triple >>> 18) & 0x3F]);
            out.append(ALPHABET[(triple >>> 12) & 0x3F]);
            out.append(ALPHABET[(triple >>> 6) & 0x3F]);
            out.append('=');
        }
        return out.toString();
    }

    /**
     * 严格解码：只接受标准字母表、长度必须是 4 的倍数、padding 只能出现在末尾。
     *
     * @throws ImportFormatException 内容非法
     */
    static byte[] decode(String text) {
        if (text == null || text.isEmpty()) {
            return new byte[0];
        }
        if (text.length() % 4 != 0) {
            throw new ImportFormatException(
                    "Invalid base64 payload: length " + text.length() + " is not a multiple of 4");
        }
        int padding = 0;
        if (text.charAt(text.length() - 1) == '=') {
            padding++;
            if (text.charAt(text.length() - 2) == '=') {
                padding++;
            }
        }
        byte[] out = new byte[text.length() / 4 * 3 - padding];
        int outPos = 0;
        for (int i = 0; i < text.length(); i += 4) {
            int b0 = decodeChar(text.charAt(i), i, text.length() - padding);
            int b1 = decodeChar(text.charAt(i + 1), i + 1, text.length() - padding);
            int b2 = decodeChar(text.charAt(i + 2), i + 2, text.length() - padding);
            int b3 = decodeChar(text.charAt(i + 3), i + 3, text.length() - padding);
            int triple = (b0 << 18) | (b1 << 12) | (b2 << 6) | b3;
            if (outPos < out.length) {
                out[outPos++] = (byte) ((triple >>> 16) & 0xFF);
            }
            if (outPos < out.length) {
                out[outPos++] = (byte) ((triple >>> 8) & 0xFF);
            }
            if (outPos < out.length) {
                out[outPos++] = (byte) (triple & 0xFF);
            }
        }
        return out;
    }

    private static int decodeChar(char c, int index, int unpaddedLength) {
        if (c == '=') {
            if (index < unpaddedLength) {
                throw new ImportFormatException(
                        "Invalid base64 payload: padding at position " + index);
            }
            return 0;
        }
        if (c >= DECODE.length || DECODE[c] < 0) {
            throw new ImportFormatException(
                    "Invalid base64 payload: unexpected character '" + c + "' at position " + index);
        }
        return DECODE[c];
    }
}
