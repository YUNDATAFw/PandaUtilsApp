package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;
import cn.panda.utils.library.Registry.exceptions.MagicMismatchException;
import cn.panda.utils.library.Registry.exceptions.NothingToUndoException;
import cn.panda.utils.library.Registry.exceptions.VersionMismatchException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class WALBackend {

    public static final byte[] WAL_MAGIC = {'R', 'G', 'W', 0x00};
    public static final int WAL_VERSION = 1;
    public static final int WAL_HEADER_SIZE = 16;
    public static final int OP_SET = 0x01;
    public static final int OP_DELETE = 0x02;
    public static final int OP_ADD = 0x03;
    public static final int OP_LINK = 0x04;
    public static final int OP_ASSOCIATE = 0x05;
    public static final int OP_DISSOCIATE = 0x06;

    public static class WALEntry {

        private final long timestamp;
        private final int txId;
        private final int opType;
        private final long targetId;
        private final String oldName;
        private final int oldType;
        private final byte[] oldValue;

        public WALEntry(long timestamp, int txId, int opType, long targetId,
                        String oldName, int oldType, byte[] oldValue) {
            this.timestamp = timestamp;
            this.txId = txId;
            this.opType = opType;
            this.targetId = targetId;
            this.oldName = oldName != null ? oldName : "";
            this.oldType = oldType;
            this.oldValue = oldValue != null ? oldValue : new byte[0];
        }

        public long getTimestamp() {
            return timestamp;
        }

        public int getTxId() {
            return txId;
        }

        public int getOpType() {
            return opType;
        }

        public long getTargetId() {
            return targetId;
        }

        public String getOldName() {
            return oldName;
        }

        public int getOldType() {
            return oldType;
        }

        public byte[] getOldValue() {
            return oldValue;
        }

        public byte[] serialize() {
            byte[] nameBytes = oldName.getBytes(StandardCharsets.UTF_8);
            ByteBuffer buf = ByteBuffer.allocate(8 + 4 + 4 + 8 + 2 + nameBytes.length + 4 + 4 + oldValue.length);
            buf.putLong(timestamp);
            buf.putInt(txId);
            buf.putInt(opType);
            buf.putLong(targetId);
            buf.putShort((short) nameBytes.length);
            buf.put(nameBytes);
            buf.putInt(oldType);
            buf.putInt(oldValue.length);
            buf.put(oldValue);
            return buf.array();
        }

        public static WALEntry deserialize(byte[] data, int offset) {
            int remaining = data.length - offset;
            // 固定字段：timestamp(8) + txId(4) + opType(4) + targetId(8) + nameLen(2)
            if (offset < 0 || remaining < 26) {
                throw new FileCorruptedException(
                    "WAL entry truncated at offset " + offset + " (remaining " + remaining + " bytes)");
            }
            ByteBuffer buf = ByteBuffer.wrap(data, offset, remaining);
            long ts = buf.getLong();
            int tx = buf.getInt();
            int op = buf.getInt();
            long tid = buf.getLong();
            int nameLen = buf.getShort() & 0xFFFF;
            // 名称之后还要放 oldType(4) + valueLen(4)
            if (nameLen > buf.remaining() - 8) {
                throw new FileCorruptedException(
                    "WAL entry name too long at offset " + offset + ": " + nameLen
                        + " (remaining " + buf.remaining() + ")");
            }
            byte[] nameBytes = new byte[nameLen];
            buf.get(nameBytes);
            String name = new String(nameBytes, StandardCharsets.UTF_8);
            int type = buf.getInt();
            int valLen = buf.getInt();
            if (valLen < 0 || valLen > buf.remaining()) {
                throw new FileCorruptedException(
                    "WAL entry value length invalid at offset " + offset + ": " + valLen
                        + " (remaining " + buf.remaining() + ")");
            }
            byte[] val = new byte[valLen];
            buf.get(val);
            return new WALEntry(ts, tx, op, tid, name, type, val);
        }
    }

    private final String walPath;
    private final FileAccess fileAccess;
    private int maxEntries;
    private final List<WALEntry> entries;
    private int nextTxId;

    public WALBackend(String walPath, FileAccess fileAccess, int maxEntries) {
        this.walPath = walPath;
        this.fileAccess = fileAccess;
        this.maxEntries = maxEntries;
        this.entries = new ArrayList<>();
        this.nextTxId = 1;
    }

    static WALBackend open(String regbinPath, FileAccess fileAccess, int maxEntries) {
        String walPath = regbinPath + ".wal";
        WALBackend backend = new WALBackend(walPath, fileAccess, maxEntries);
        if (fileAccess.exists(walPath)) {
            try {
                backend.load();
            } catch (IOException | RuntimeException e) {
                // P1-7: WAL 只是 undo 历史，损坏时隔离并降级为空 WAL，
                // 绝不能因为 WAL 坏了导致整个 Registry 打不开（主数据仍在 .regbin）。
                backend.entries.clear();
                backend.nextTxId = 1;
                try {
                    String corruptName = walPath + ".corrupt";
                    if (fileAccess.exists(corruptName)) {
                        fileAccess.delete(corruptName);
                    }
                    FileBackend.renameWithFallback(fileAccess, walPath, corruptName);
                } catch (Exception ignored) {
                }
            }
        }
        return backend;
    }

    public int newTxId() {
        return nextTxId++;
    }

    /**
     * 追加一条 undo 记录。
     * <p>P2-6: 超过 {@code maxEntries} 时自动丢弃最旧记录（轮转）。
     * <p>header 里的条目数是 short，硬上限 65535；超过时同样按轮转处理，绝不静默截断。
     */
    public void append(WALEntry entry) {
        int limit = effectiveLimit();
        while (entries.size() >= limit) {
            entries.remove(0);
        }
        entries.add(entry);
    }

    private int effectiveLimit() {
        int limit = maxEntries > 0 ? maxEntries : 0xFFFF;
        return Math.min(limit, 0xFFFF);
    }

    /** P2-6: 轮转到较小体积（保留最近一半），由 Registry 在达到阈值时调用。 */
    public void compact() {
        int limit = effectiveLimit();
        int target = Math.max(1, limit / 2);
        dropOldest(entries.size() - target);
    }

    /** 丢弃最旧记录（undo 深度/条目上限轮转用）。 */
    public void dropOldest(int count) {
        for (int i = 0; i < count && !entries.isEmpty(); i++) {
            entries.remove(0);
        }
    }

    /** 事务回滚时把 undo 记录数恢复到快照点。 */
    public void truncateTo(int size) {
        while (entries.size() > size) {
            entries.remove(entries.size() - 1);
        }
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public WALEntry popLast() throws NothingToUndoException {
        if (entries.isEmpty()) {
            throw new NothingToUndoException(
                "Nothing to undo (" + walPath + ": 0 undo entries)",
                "undo",
                java.util.Map.of("undoCount", 0, "walPath", walPath));
        }
        return entries.remove(entries.size() - 1);
    }

    public List<WALEntry> popLastN(int n) {
        int count = Math.min(n, entries.size());
        List<WALEntry> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(entries.remove(entries.size() - 1));
        }
        return result;
    }

    public void pushRedo(WALEntry entry) {
        entries.add(entry);
    }

    public void clear() {
        entries.clear();
    }

    public void load() throws IOException {
        byte[] raw;
        try (InputStream is = fileAccess.openRead(walPath)) {
            raw = readAllBytes(is);
        }

        if (raw.length < WAL_HEADER_SIZE) {
            throw new FileCorruptedException(
                "WAL file too short for header in " + walPath + ": got " + raw.length + " bytes, minimum " + WAL_HEADER_SIZE + " required",
                walPath, String.valueOf(WAL_HEADER_SIZE), String.valueOf(raw.length), "load");
        }

        ByteBuffer hdr = ByteBuffer.wrap(raw, 0, WAL_HEADER_SIZE);

        byte[] magic = new byte[4];
        hdr.get(magic);
        if (magic[0] != WAL_MAGIC[0] || magic[1] != WAL_MAGIC[1]
                || magic[2] != WAL_MAGIC[2] || magic[3] != WAL_MAGIC[3]) {
            String expectedHex = bytesToHex(WAL_MAGIC);
            String actualHex = bytesToHex(magic);
            throw new MagicMismatchException(
                "Invalid WAL magic bytes in " + walPath + ": expected [" + expectedHex + "], got [" + actualHex + "]",
                walPath, expectedHex, actualHex, "load");
        }

        short version = hdr.getShort();
        if (version != WAL_VERSION) {
            throw new VersionMismatchException(
                "Unsupported WAL version " + version + " in " + walPath + " (expected " + WAL_VERSION + ")",
                walPath, String.valueOf(WAL_VERSION), String.valueOf(version), "load");
        }

        int count = hdr.getShort() & 0xFFFF;
        hdr.getInt();

        entries.clear();
        int offset = WAL_HEADER_SIZE;
        for (int i = 0; i < count; i++) {
            if (offset >= raw.length) {
                throw new FileCorruptedException(
                    "WAL truncated in " + walPath + ": expected " + count + " entries but got " + i,
                    walPath, String.valueOf(count), String.valueOf(i), "load");
            }
            WALEntry entry = WALEntry.deserialize(raw, offset);
            entries.add(entry);
            byte[] entryBytes = entry.serialize();
            offset += entryBytes.length;
        }

        if (!entries.isEmpty()) {
            nextTxId = entries.get(entries.size() - 1).getTxId() + 1;
        } else {
            nextTxId = 1;
        }
    }

    public void save() throws IOException {
        byte[] countBuf = new byte[2];
        ByteBuffer.wrap(countBuf).putShort((short) entries.size());

        ByteBuffer header = ByteBuffer.allocate(WAL_HEADER_SIZE);
        header.put(WAL_MAGIC);
        header.putShort((short) WAL_VERSION);
        header.put(countBuf);
        header.putInt(0);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (WALEntry entry : entries) {
            body.write(entry.serialize());
        }

        byte[] full = new byte[WAL_HEADER_SIZE + body.size()];
        System.arraycopy(header.array(), 0, full, 0, WAL_HEADER_SIZE);
        System.arraycopy(body.toByteArray(), 0, full, WAL_HEADER_SIZE, body.size());

        String tmpName = walPath + ".tmp";
        try (OutputStream os = fileAccess.openWrite(tmpName)) {
            os.write(full);
            os.flush();
            // 掉电保护：先 fsync 数据再 rename，避免产出撕裂的 WAL（与 FileBackend.save 同理）
            fileAccess.sync(os);
        }
        // Windows 下 rename 到已存在目标会失败；WAL 只是 undo 历史，直接丢弃旧文件即可
        if (fileAccess.exists(walPath)) {
            fileAccess.delete(walPath);
        }
        FileBackend.renameWithFallback(fileAccess, tmpName, walPath);
    }

    public boolean shouldCompact() {
        return entries.size() >= maxEntries;
    }

    public int getEntryCount() {
        return entries.size();
    }

    public List<WALEntry> getEntries() {
        return Collections.unmodifiableList(entries);
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            if (sb.length() > 0) sb.append(" ");
            sb.append(String.format("%02X", b & 0xFF));
        }
        return sb.toString();
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        int n;
        while ((n = is.read(tmp)) != -1) {
            buf.write(tmp, 0, n);
        }
        return buf.toByteArray();
    }
}
