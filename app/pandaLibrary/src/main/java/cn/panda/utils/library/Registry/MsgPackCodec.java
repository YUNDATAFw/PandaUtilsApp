package cn.panda.utils.library.Registry;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MsgPackCodec {

    public static byte[] pack(Object value) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        DataOutputStream out = new DataOutputStream(baos);
        writeValue(out, value);
        out.flush();
        return baos.toByteArray();
    }

    public static Object unpack(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        Object result = readValue(in);
        return result;
    }

    private static void writeValue(DataOutputStream out, Object value) throws IOException {
        if (value == null) {
            out.writeByte(0xC0);
        } else if (value instanceof Boolean) {
            out.writeByte((Boolean) value ? 0xC3 : 0xC2);
        } else if (value instanceof Integer) {
            writeInt(out, (int) value);
        } else if (value instanceof Short) {
            writeInt(out, ((Short) value).intValue());
        } else if (value instanceof Byte) {
            writeInt(out, ((Byte) value).intValue());
        } else if (value instanceof Long) {
            writeLong(out, (long) value);
        } else if (value instanceof Float) {
            out.writeByte(0xCA);
            out.writeFloat((Float) value);
        } else if (value instanceof Double) {
            out.writeByte(0xCB);
            out.writeDouble((Double) value);
        } else if (value instanceof String) {
            writeString(out, (String) value);
        } else if (value instanceof byte[]) {
            writeBinary(out, (byte[]) value);
        } else if (value instanceof Set) {
            writeArray(out, new ArrayList<>((Set<?>) value));
        } else if (value instanceof List) {
            writeArray(out, (List<?>) value);
        } else if (value instanceof Map) {
            writeMap(out, (Map<?, ?>) value);
        } else if (value.getClass().isArray()) {
            // P3-1: 支持 TUPLE 原始值（Object[] / 各基本类型数组）；byte[] 已在上方按 BYTES 处理
            writeArray(out, toList(value));
        } else {
            throw new IOException("Unsupported type: " + value.getClass().getName());
        }
    }

    private static List<Object> toList(Object array) {
        int length = Array.getLength(array);
        List<Object> list = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            list.add(Array.get(array, i));
        }
        return list;
    }

    private static void writeInt(DataOutputStream out, int v) throws IOException {
        if (v >= 0 && v <= 0x7F) {
            out.writeByte(v);
        } else if (v >= -0x80 && v <= 0x7F) {
            out.writeByte(0xD0);
            out.writeByte(v);
        } else if (v >= -0x8000 && v <= 0x7FFF) {
            out.writeByte(0xD1);
            out.writeShort(v);
        } else if (v >= -0x80000000L && v <= 0x7FFFFFFFL) {
            out.writeByte(0xD2);
            out.writeInt(v);
        } else {
            writeLong(out, v);
        }
    }

    private static void writeLong(DataOutputStream out, long v) throws IOException {
        if (v >= 0 && v <= 0x7F) {
            out.writeByte((int) v);
        } else if (v >= -0x80 && v <= 0x7F) {
            out.writeByte(0xD0);
            out.writeByte((int) v);
        } else if (v >= -0x8000 && v <= 0x7FFF) {
            out.writeByte(0xD1);
            out.writeShort((int) v);
        } else if (v >= -0x80000000L && v <= 0x7FFFFFFFL) {
            out.writeByte(0xD2);
            out.writeInt((int) v);
        } else {
            // int64 (0xD3) covers the full remaining range of signed 64-bit
            out.writeByte(0xD3);
            out.writeLong(v);
        }
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes("UTF-8");
        int len = bytes.length;
        if (len <= 0x1F) {
            out.writeByte(0xA0 | len);
        } else if (len <= 0xFF) {
            out.writeByte(0xD9);
            out.writeByte(len);
        } else if (len <= 0xFFFF) {
            out.writeByte(0xDA);
            out.writeShort(len);
        } else {
            out.writeByte(0xDB);
            out.writeInt(len);
        }
        out.write(bytes);
    }

    private static void writeBinary(DataOutputStream out, byte[] bytes) throws IOException {
        int len = bytes.length;
        if (len <= 0xFF) {
            out.writeByte(0xC4);
            out.writeByte(len);
        } else if (len <= 0xFFFF) {
            out.writeByte(0xC5);
            out.writeShort(len);
        } else {
            out.writeByte(0xC6);
            out.writeInt(len);
        }
        out.write(bytes);
    }

    private static void writeArray(DataOutputStream out, List<?> list) throws IOException {
        int size = list.size();
        if (size <= 0x0F) {
            out.writeByte(0x90 | size);
        } else if (size <= 0xFFFF) {
            out.writeByte(0xDC);
            out.writeShort(size);
        } else {
            out.writeByte(0xDD);
            out.writeInt(size);
        }
        for (Object item : list) {
            writeValue(out, item);
        }
    }

    private static void writeMap(DataOutputStream out, Map<?, ?> map) throws IOException {
        int size = map.size();
        if (size <= 0x0F) {
            out.writeByte(0x80 | size);
        } else if (size <= 0xFFFF) {
            out.writeByte(0xDE);
            out.writeShort(size);
        } else {
            out.writeByte(0xDF);
            out.writeInt(size);
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            writeValue(out, entry.getKey());
            writeValue(out, entry.getValue());
        }
    }

    private static Object readValue(DataInputStream in) throws IOException {
        int marker = in.readUnsignedByte();
        return readValueByMarker(in, marker);
    }

    private static Object readValueByMarker(DataInputStream in, int marker) throws IOException {
        // nil
        if (marker == 0xC0) return null;
        // bool
        if (marker == 0xC2) return false;
        if (marker == 0xC3) return true;

        // positive fixint
        if ((marker & 0x80) == 0x00) return marker;
        // negative fixint
        if ((marker & 0xE0) == 0xE0) return (int) (byte) marker;

        // uint8
        if (marker == 0xCC) return in.readUnsignedByte();
        // uint16
        if (marker == 0xCD) return in.readUnsignedShort();
        // uint32
        if (marker == 0xCE) return in.readInt() & 0xFFFFFFFFL;
        // uint64
        if (marker == 0xCF) return in.readLong();

        // int8
        if (marker == 0xD0) return (int) in.readByte();
        // int16
        if (marker == 0xD1) return (int) in.readShort();
        // int32
        if (marker == 0xD2) return in.readInt();
        // int64
        if (marker == 0xD3) return in.readLong();

        // float32
        if (marker == 0xCA) return in.readFloat();
        // float64
        if (marker == 0xCB) return in.readDouble();

        // fixstr
        if ((marker & 0xE0) == 0xA0) {
            int len = marker & 0x1F;
            return readStringBytes(in, len);
        }
        // str8
        if (marker == 0xD9) return readStringBytes(in, in.readUnsignedByte());
        // str16
        if (marker == 0xDA) return readStringBytes(in, in.readUnsignedShort());
        // str32
        if (marker == 0xDB) return readStringBytes(in, in.readInt());

        // bin8
        if (marker == 0xC4) return readBinary(in, in.readUnsignedByte());
        // bin16
        if (marker == 0xC5) return readBinary(in, in.readUnsignedShort());
        // bin32
        if (marker == 0xC6) return readBinary(in, in.readInt());

        // fixarray
        if ((marker & 0xF0) == 0x90) {
            int len = marker & 0x0F;
            return readArray(in, len);
        }
        // array16
        if (marker == 0xDC) return readArray(in, in.readUnsignedShort());
        // array32
        if (marker == 0xDD) return readArray(in, in.readInt());

        // fixmap
        if ((marker & 0xF0) == 0x80) {
            int len = marker & 0x0F;
            return readMap(in, len);
        }
        // map16
        if (marker == 0xDE) return readMap(in, in.readUnsignedShort());
        // map32
        if (marker == 0xDF) return readMap(in, in.readInt());

        throw new IOException("Unknown msgpack marker: 0x" + Integer.toHexString(marker));
    }

    private static String readStringBytes(DataInputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, "UTF-8");
    }

    private static byte[] readBinary(DataInputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        in.readFully(buf);
        return buf;
    }

    private static List<Object> readArray(DataInputStream in, int len) throws IOException {
        List<Object> list = new ArrayList<>(len);
        for (int i = 0; i < len; i++) {
            list.add(readValue(in));
        }
        return list;
    }

    private static Map<Object, Object> readMap(DataInputStream in, int len) throws IOException {
        LinkedHashMap<Object, Object> map = new LinkedHashMap<>(len);
        for (int i = 0; i < len; i++) {
            Object key = readValue(in);
            Object val = readValue(in);
            map.put(key, val);
        }
        return map;
    }
}
