package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

public class Compressor {

    public static final int COMPRESS_THRESHOLD = 64;
    /** 解压后长度上限：防撕裂/损坏头把 originalLength 写成负数或垃圾巨大值触发 OOM/负数组分配 */
    public static final int MAX_DECOMPRESSED_SIZE = 256 * 1024 * 1024;

    public static byte[] compress(byte[] data) {
        return compress(data, COMPRESS_THRESHOLD);
    }

    /**
     * P2-7: 按配置的阈值决定是否值得压缩。
     *
     * @param threshold 小于该长度直接返回原数组；&lt;=0 表示不压缩
     */
    public static byte[] compress(byte[] data, int threshold) {
        if (data == null || threshold <= 0 || data.length < threshold) {
            return data;
        }

        Deflater deflater = new Deflater(6);
        deflater.setInput(data);
        deflater.finish();

        ByteArrayOutputStream baos = new ByteArrayOutputStream(data.length);
        byte[] buffer = new byte[1024];

        while (!deflater.finished()) {
            int count = deflater.deflate(buffer);
            baos.write(buffer, 0, count);
        }
        deflater.end();

        byte[] compressed = baos.toByteArray();

        if (compressed.length >= data.length) {
            return data;
        }

        ByteBuffer result = ByteBuffer.allocate(4 + compressed.length);
        result.order(ByteOrder.BIG_ENDIAN);
        result.putInt(data.length);
        result.put(compressed);
        return result.array();
    }

    public static byte[] decompress(byte[] data, boolean isCompressed) {
        if (!isCompressed || data == null || data.length < 4) {
            return data;
        }

        ByteBuffer buf = ByteBuffer.wrap(data);
        buf.order(ByteOrder.BIG_ENDIAN);
        int originalLength = buf.getInt();
        if (originalLength < 0 || originalLength > MAX_DECOMPRESSED_SIZE) {
            throw new FileCorruptedException(
                "Invalid decompressed size in header: " + originalLength
                + " (allowed [0, " + MAX_DECOMPRESSED_SIZE + "])");
        }

        byte[] compressed = new byte[data.length - 4];
        buf.get(compressed);

        Inflater inflater = new Inflater();
        inflater.setInput(compressed);

        byte[] output = new byte[originalLength];
        try {
            int count = inflater.inflate(output);
            if (count != originalLength) {
                throw new RuntimeException(
                    "Decompressed size mismatch: expected " + originalLength + " but got " + count
                );
            }
        } catch (java.util.zip.DataFormatException e) {
            throw new RuntimeException("Decompression failed: " + e.getMessage(), e);
        } finally {
            inflater.end();
        }

        return output;
    }

    public static boolean shouldCompress(byte[] data) {
        return shouldCompress(data, COMPRESS_THRESHOLD);
    }

    /**
     * P2-7: 按配置的阈值判断是否需要压缩（与 {@link #compress(byte[], int)} 保持一致）。
     */
    public static boolean shouldCompress(byte[] data, int threshold) {
        return data != null && threshold > 0 && data.length >= threshold;
    }
}
