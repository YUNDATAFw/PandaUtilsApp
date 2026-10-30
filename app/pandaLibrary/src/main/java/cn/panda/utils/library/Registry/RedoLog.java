package cn.panda.utils.library.Registry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * P2-1: 独立 redo log。
 * <p>每次写入在修改内存状态前先追加到 redo 文件并 fsync；主文件保存成功后由
 * {@link FileBackend} 回调 {@link #clearUpTo(long)} 清理已包含在快照里的记录。
 * 进程崩溃后重新打开 Registry 时按顺序回放剩余记录，把「已确认写入但还没落主文件」的数据补回来。
 *
 * <h3>文件格式</h3>
 * <pre>
 * header: magic(4) version(2) headerSize(2) reserved(8) = 16
 * record: seq(8) type(1) payloadLen(4) payload(payloadLen) crc(4)
 * </pre>
 * CRC32 覆盖 seq + type + payloadLen + payload。尾部记录不完整（掉电）时只丢弃该条，
 * 之前的记录仍然有效。
 *
 * <p>类型：
 * <ul>
 *   <li>{@link #REC_UPSERT}：set/add/retype 后的完整值</li>
 *   <li>{@link #REC_DELETE}：删除</li>
 *   <li>{@link #REC_RELATIONS}：完整关系段快照</li>
 *   <li>{@link #REC_TX}：事务批（payload 内是多个 UPSERT/DELETE/RELATIONS，整批原子）</li>
 * </ul>
 */
public class RedoLog {

    public static final byte[] MAGIC = {'R', 'G', 'D', 0x00};
    public static final int VERSION = 1;
    public static final int HEADER_SIZE = 16;

    public static final int REC_UPSERT = 1;
    public static final int REC_DELETE = 2;
    public static final int REC_RELATIONS = 3;
    private static final int REC_TX = 4;
    /** P3-4: 完整 TTL 元数据快照（与关系段一样按「最新快照覆盖」回放）。 */
    public static final int REC_TTL_METADATA = 5;

    /** 单条记录 payload 的上限，防止损坏文件导致超大分配。 */
    private static final int MAX_PAYLOAD = 64 * 1024 * 1024;
    private static final int MIN_RECORD_HEADER = 8 + 1 + 4 + 4;

    /** 回放目标；由 Registry 实现，避免 RedoLog 依赖 Registry 内部结构。 */
    public interface Applier {
        void upsert(String key, int typeId, byte[] data);

        void delete(String key);

        void relations(byte[] encoded);

        /** P3-4: 完整 TTL 元数据快照；默认忽略，旧调用方无需改动。 */
        default void ttlMetadata(byte[] encoded) {
        }
    }

    /** 一条逻辑变更。 */
    public static final class Record {
        private final int type;
        private final String key;
        private final int typeId;
        private final byte[] data;
        private final byte[] relations;
        private final List<Record> batch;

        private Record(int type, String key, int typeId, byte[] data, byte[] relations, List<Record> batch) {
            this.type = type;
            this.key = key;
            this.typeId = typeId;
            this.data = data;
            this.relations = relations;
            this.batch = batch;
        }

        public static Record upsert(String key, int typeId, byte[] data) {
            return new Record(REC_UPSERT, key, typeId,
                    data != null ? data.clone() : new byte[0], null, null);
        }

        public static Record delete(String key) {
            return new Record(REC_DELETE, key, 0, null, null, null);
        }

        public static Record relations(byte[] encoded) {
            return new Record(REC_RELATIONS, null, 0, null,
                    encoded != null ? encoded.clone() : new byte[0], null);
        }

        /** P3-4: TTL 元数据整段快照。 */
        public static Record ttlMetadata(byte[] encoded) {
            return new Record(REC_TTL_METADATA, null, 0, null,
                    encoded != null ? encoded.clone() : new byte[0], null);
        }

        public String getKey() {
            return key;
        }

        public int getType() {
            return type;
        }
    }

    private static final class Entry {
        final long seq;
        final Record record;

        Entry(long seq, Record record) {
            this.seq = seq;
            this.record = record;
        }
    }

    private final String path;
    private final FileAccess fileAccess;
    private final List<Entry> entries = new ArrayList<>();

    private long lastSeq;
    private long appliedSeq;
    private boolean headerPresent;

    private RedoLog(String path, FileAccess fileAccess) {
        this.path = path;
        this.fileAccess = fileAccess;
    }

    /**
     * 打开（或创建）redo log。文件损坏时隔离为 {@code *.corrupt} 并按空日志处理：
     * 主文件里的数据仍然可读，损坏的 redo 已经无法恢复。
     */
    static RedoLog open(String regbinPath, FileAccess fileAccess) {
        RedoLog log = new RedoLog(regbinPath + ".redo", fileAccess);
        if (fileAccess.exists(log.path)) {
            try {
                log.load();
            } catch (IOException | RuntimeException e) {
                log.entries.clear();
                log.lastSeq = 0;
                log.headerPresent = false;
                try {
                    String corruptName = log.path + ".corrupt";
                    if (fileAccess.exists(corruptName)) {
                        fileAccess.delete(corruptName);
                    }
                    FileBackend.renameWithFallback(fileAccess, log.path, corruptName);
                } catch (Exception ignored) {
                }
            }
        }
        return log;
    }

    public synchronized void appendUpsert(String key, int typeId, byte[] data) throws IOException {
        appendRecord(Record.upsert(key, typeId, data));
    }

    public synchronized void appendDelete(String key) throws IOException {
        appendRecord(Record.delete(key));
    }

    public synchronized void appendRelations(byte[] encoded) throws IOException {
        appendRecord(Record.relations(encoded));
    }

    /** P3-4: 追加完整 TTL 元数据快照。 */
    public synchronized void appendTtlMetadata(byte[] encoded) throws IOException {
        appendRecord(Record.ttlMetadata(encoded));
    }

    /**
     * 原子追加一批记录（事务提交）。整批写在一条 TX 记录里，CRC 覆盖整批：
     * 掉电只会留下「完整的一批」或「完全没有」，不会出现半提交。
     */
    public synchronized void appendBatch(List<Record> records) throws IOException {
        if (records == null || records.isEmpty()) {
            return;
        }
        appendRecord(new Record(REC_TX, null, 0, null, null,
                Collections.unmodifiableList(new ArrayList<>(records))));
    }

    private void appendRecord(Record record) throws IOException {
        long seq = ++lastSeq;
        byte[] bytes = encodeRecord(seq, record);
        try (OutputStream os = fileAccess.openAppend(path)) {
            if (!headerPresent) {
                os.write(encodeHeader());
                headerPresent = true;
            }
            os.write(bytes);
            os.flush();
            fileAccess.sync(os);
        }
        entries.add(new Entry(seq, record));
    }

    /** 最近一次追加的序号（0 表示空日志）。 */
    public synchronized long getLastSeq() {
        return lastSeq;
    }

    /** 最近一次被主文件快照 checkpoint 的序号。 */
    public synchronized long getAppliedSeq() {
        return appliedSeq;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * 主文件快照已包含 {@code seq} 及之前的全部变更，可以删除对应 redo 记录。
     * <p>先重写临时文件再原子替换，避免清理过程中掉电把尚未 checkpoint 的记录一起丢掉。
     */
    public synchronized void clearUpTo(long seq) throws IOException {
        if (seq < 0) {
            return;
        }
        appliedSeq = Math.max(appliedSeq, seq);
        List<Entry> keep = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.seq > seq) {
                keep.add(entry);
            }
        }
        if (keep.size() == entries.size()) {
            return;
        }
        rewrite(keep);
    }

    /**
     * 去重压缩：每个 key 只保留最后一条 UPSERT/DELETE，关系段只保留最后一条快照。
     * <p>只保留「最新值」不影响回放结果，但可以显著缩小长时间未 checkpoint 的日志。
     */
    public synchronized void compact() throws IOException {
        // 事务批先摊平成单条记录：回放是幂等的，摊平后仍保持原有顺序，
        // 但这样每个 key 都可以只保留最后一次写入。
        List<Entry> flat = new ArrayList<>(entries.size());
        boolean hadTx = false;
        for (Entry entry : entries) {
            if (entry.record.type == REC_TX) {
                hadTx = true;
                for (Record inner : entry.record.batch) {
                    flat.add(new Entry(entry.seq, inner));
                }
            } else {
                flat.add(entry);
            }
        }

        Set<String> seenKeys = new HashSet<>();
        boolean seenRelations = false;
        boolean seenTtlMetadata = false;
        List<Entry> reversed = new ArrayList<>();
        for (int i = flat.size() - 1; i >= 0; i--) {
            Entry entry = flat.get(i);
            if (entry.record.type == REC_RELATIONS) {
                if (seenRelations) {
                    continue;
                }
                seenRelations = true;
                reversed.add(entry);
            } else if (entry.record.type == REC_TTL_METADATA) {
                if (seenTtlMetadata) {
                    continue;
                }
                seenTtlMetadata = true;
                reversed.add(entry);
            } else if (entry.record.key != null) {
                if (!seenKeys.add(entry.record.key)) {
                    continue;
                }
                reversed.add(entry);
            }
        }
        if (!hadTx && reversed.size() == entries.size()) {
            return;
        }
        Collections.reverse(reversed);
        rewrite(reversed);
    }

    /** 记录数超过阈值时执行一次去重压缩。 */
    public synchronized void compactIfNeeded(int threshold) throws IOException {
        if (threshold > 0 && entries.size() > threshold) {
            compact();
        }
    }

    /** 按顺序回放全部完整记录。 */
    public synchronized void apply(Applier applier) {
        for (Entry entry : entries) {
            applyRecord(entry.record, applier);
        }
    }

    public synchronized List<Record> getRecords() {
        List<Record> copy = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            copy.add(entry.record);
        }
        return Collections.unmodifiableList(copy);
    }

    private static void applyRecord(Record record, Applier applier) {
        if (record.type == REC_TX) {
            for (Record inner : record.batch) {
                applyRecord(inner, applier);
            }
            return;
        }
        switch (record.type) {
            case REC_UPSERT:
                applier.upsert(record.key, record.typeId, record.data);
                break;
            case REC_DELETE:
                applier.delete(record.key);
                break;
            case REC_RELATIONS:
                applier.relations(record.relations);
                break;
            case REC_TTL_METADATA:
                applier.ttlMetadata(record.relations);
                break;
            default:
                break;
        }
    }

    // ---------------------------------------------------------------- encoding

    private static byte[] encodeHeader() {
        ByteBuffer buf = ByteBuffer.allocate(HEADER_SIZE);
        buf.put(MAGIC);
        buf.putShort((short) VERSION);
        buf.putShort((short) HEADER_SIZE);
        buf.putLong(0L);
        return buf.array();
    }

    private static byte[] encodeRecord(long seq, Record record) {
        byte[] payload = encodePayload(record);
        ByteBuffer buf = ByteBuffer.allocate(8 + 1 + 4 + payload.length + 4);
        buf.putLong(seq);
        buf.put((byte) record.type);
        buf.putInt(payload.length);
        buf.put(payload);

        CRC32 crc = new CRC32();
        crc.update(buf.array(), 0, buf.position());
        buf.putInt((int) crc.getValue());
        return buf.array();
    }

    private static byte[] encodePayload(Record record) {
        switch (record.type) {
            case REC_UPSERT: {
                byte[] key = record.key.getBytes(StandardCharsets.UTF_8);
                ByteBuffer buf = ByteBuffer.allocate(1 + 2 + key.length + 4 + record.data.length);
                buf.put((byte) record.typeId);
                buf.putShort((short) key.length);
                buf.put(key);
                buf.putInt(record.data.length);
                buf.put(record.data);
                return buf.array();
            }
            case REC_DELETE: {
                byte[] key = record.key.getBytes(StandardCharsets.UTF_8);
                ByteBuffer buf = ByteBuffer.allocate(2 + key.length);
                buf.putShort((short) key.length);
                buf.put(key);
                return buf.array();
            }
            case REC_RELATIONS: {
                ByteBuffer buf = ByteBuffer.allocate(4 + record.relations.length);
                buf.putInt(record.relations.length);
                buf.put(record.relations);
                return buf.array();
            }
            case REC_TTL_METADATA: {
                ByteBuffer buf = ByteBuffer.allocate(4 + record.relations.length);
                buf.putInt(record.relations.length);
                buf.put(record.relations);
                return buf.array();
            }
            case REC_TX: {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ByteBuffer count = ByteBuffer.allocate(4);
                count.putInt(record.batch.size());
                out.write(count.array(), 0, 4);
                for (Record inner : record.batch) {
                    byte[] innerPayload = encodePayload(inner);
                    out.write(inner.type);
                    byte[] len = ByteBuffer.allocate(4).putInt(innerPayload.length).array();
                    out.write(len, 0, 4);
                    out.write(innerPayload, 0, innerPayload.length);
                }
                return out.toByteArray();
            }
            default:
                throw new IllegalArgumentException("Unknown redo record type: " + record.type);
        }
    }

    private void load() throws IOException {
        byte[] raw;
        try (InputStream is = fileAccess.openRead(path)) {
            raw = readAllBytes(is);
        }
        if (raw.length == 0) {
            return;
        }
        if (raw.length < HEADER_SIZE) {
            throw new IOException("Redo log header truncated: " + raw.length + " bytes");
        }
        ByteBuffer header = ByteBuffer.wrap(raw, 0, HEADER_SIZE);
        byte[] magic = new byte[4];
        header.get(magic);
        for (int i = 0; i < MAGIC.length; i++) {
            if (magic[i] != MAGIC[i]) {
                throw new IOException("Redo log magic mismatch");
            }
        }
        short version = header.getShort();
        if (version != VERSION) {
            throw new IOException("Unsupported redo log version: " + version);
        }
        short headerSize = header.getShort();
        if (headerSize != HEADER_SIZE) {
            throw new IOException("Unsupported redo log header size: " + headerSize);
        }
        header.getLong();
        headerPresent = true;

        entries.clear();
        lastSeq = 0;
        int offset = HEADER_SIZE;
        while (offset < raw.length) {
            if (raw.length - offset < MIN_RECORD_HEADER) {
                break; // 尾部记录未写完
            }
            ByteBuffer buf = ByteBuffer.wrap(raw, offset, raw.length - offset);
            long seq = buf.getLong();
            int type = buf.get() & 0xFF;
            int payloadLen = buf.getInt();
            if (payloadLen < 0 || payloadLen > MAX_PAYLOAD
                    || payloadLen > buf.remaining() - 4) {
                break;
            }
            byte[] payload = new byte[payloadLen];
            buf.get(payload);
            int storedCrc = buf.getInt();

            CRC32 crc = new CRC32();
            crc.update(raw, offset, 8 + 1 + 4 + payloadLen);
            if (storedCrc != (int) crc.getValue()) {
                break;
            }

            Record record;
            try {
                record = decodePayload(type, payload);
            } catch (RuntimeException e) {
                break;
            }
            entries.add(new Entry(seq, record));
            lastSeq = Math.max(lastSeq, seq);
            offset += 8 + 1 + 4 + payloadLen + 4;
        }

        if (offset < raw.length) {
            // 只丢弃尾部未完成/损坏的记录，之前的记录继续生效
            rewrite(entries);
        }
    }

    private static Record decodePayload(int type, byte[] payload) {
        ByteBuffer buf = ByteBuffer.wrap(payload);
        switch (type) {
            case REC_UPSERT: {
                int typeId = buf.get() & 0xFF;
                String key = readString(buf);
                int len = buf.getInt();
                if (len < 0 || len > buf.remaining()) {
                    throw new IllegalArgumentException("Bad redo upsert length");
                }
                byte[] data = new byte[len];
                buf.get(data);
                return Record.upsert(key, typeId, data);
            }
            case REC_DELETE:
                return Record.delete(readString(buf));
            case REC_RELATIONS: {
                int len = buf.getInt();
                if (len < 0 || len > buf.remaining()) {
                    throw new IllegalArgumentException("Bad redo relations length");
                }
                byte[] data = new byte[len];
                buf.get(data);
                return Record.relations(data);
            }
            case REC_TTL_METADATA: {
                int len = buf.getInt();
                if (len < 0 || len > buf.remaining()) {
                    throw new IllegalArgumentException("Bad redo ttl metadata length");
                }
                byte[] data = new byte[len];
                buf.get(data);
                return Record.ttlMetadata(data);
            }
            case REC_TX: {
                int count = buf.getInt();
                if (count < 0 || count > 1_000_000) {
                    throw new IllegalArgumentException("Bad redo tx count");
                }
                List<Record> batch = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int innerType = buf.get() & 0xFF;
                    int len = buf.getInt();
                    if (len < 0 || len > buf.remaining()) {
                        throw new IllegalArgumentException("Bad redo tx payload length");
                    }
                    byte[] inner = new byte[len];
                    buf.get(inner);
                    batch.add(decodePayload(innerType, inner));
                }
                return new Record(REC_TX, null, 0, null, null, Collections.unmodifiableList(batch));
            }
            default:
                throw new IllegalArgumentException("Unknown redo record type: " + type);
        }
    }

    private static String readString(ByteBuffer buf) {
        int len = buf.getShort() & 0xFFFF;
        if (len < 0 || len > buf.remaining()) {
            throw new IllegalArgumentException("Bad redo key length: " + len);
        }
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void rewrite(List<Entry> keep) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(encodeHeader(), 0, HEADER_SIZE);
        for (Entry entry : keep) {
            byte[] bytes = encodeRecord(entry.seq, entry.record);
            body.write(bytes, 0, bytes.length);
        }
        byte[] full = body.toByteArray();

        String tmpName = path + ".tmp";
        try (OutputStream os = fileAccess.openWrite(tmpName)) {
            os.write(full);
            os.flush();
            fileAccess.sync(os);
        }
        FileBackend.renameWithFallback(fileAccess, tmpName, path);

        // keep 可能正是当前 entries 列表本身，先复制再清空
        List<Entry> kept = new ArrayList<>(keep);
        entries.clear();
        entries.addAll(kept);
        headerPresent = true;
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
