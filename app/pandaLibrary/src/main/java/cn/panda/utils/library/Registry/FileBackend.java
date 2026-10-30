package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;
import cn.panda.utils.library.Registry.exceptions.KeyNotFoundException;
import cn.panda.utils.library.Registry.exceptions.MagicMismatchException;
import cn.panda.utils.library.Registry.exceptions.VersionMismatchException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class FileBackend {

    public static final byte[] MAGIC = {'R', 'G', 'B', 0x00};
    /**
     * 唯一可写的格式版本（4 字节 keyCount + 关系段）。
     * <p>Phase 3A：不再提供写 V1/V2 的能力。V1/V2 只作为
     * {@link LegacyFormatMigrator} 的迁移输入，升级后立即重写为最新格式。
     */
    public static final int VERSION = 3;
    /**
     * P3-4: V4 = V3 + 文件末尾的可选 TTL 元数据段。
     * <p>没有 TTL 时仍写 V3（保持「打开 V3 不会无谓升级」）；首次设置 TTL 后升级为 V4，
     * 此后即使 TTL 全部清除也继续按 V4 写，避免版本反复切换。
     */
    public static final int VERSION_V4 = 4;
    public static final int FLAG_COMPRESSED = 0x01;
    public static final int FLAG_ENCRYPTED = 0x02;
    /** P1-8: 本文件 CRC32 覆盖整个文件（含 header）；旧文件无此标记时按 body-only CRC 校验。 */
    public static final int FLAG_CRC_FULL = 0x04;
    /** 旧格式头部长度（只读，仅供迁移/测试构造旧文件使用）。 */
    public static final int HEADER_SIZE_V1 = 28; // 旧版：1 字节 keyCount
    public static final int HEADER_SIZE_V2 = 31; // 4 字节 keyCount（magic4+ver2+flags1+count4+index4+data4+nextId8+crc4）
    /** V3: 在 V2 基础上增加 relationsOffset(4) + relationsLength(4)。 */
    public static final int HEADER_SIZE_V3 = 39;
    /** V4: 在 V3 的 nextId 之后、CRC 之前增加 metaOffset(4) + metaLength(4)。 */
    public static final int HEADER_SIZE_V4 = 47;
    public static final int HEADER_SIZE = HEADER_SIZE_V3;
    public static final int CRC_SIZE = 4;

    // V3 header 字段偏移（单测按偏移 patch 字节时使用）
    public static final int OFFSET_KEY_COUNT = 7;
    public static final int OFFSET_INDEX = 11;
    public static final int OFFSET_DATA = 15;
    public static final int OFFSET_RELATIONS = 19;
    public static final int OFFSET_RELATIONS_LENGTH = 23;
    public static final int OFFSET_NEXT_ID = 27;
    /** V4 扩展段偏移；V4 的 CRC 位于 {@link #OFFSET_CRC_V4}。 */
    public static final int OFFSET_META = 35;
    public static final int OFFSET_META_LENGTH = 39;
    public static final int OFFSET_CRC = 35;
    public static final int OFFSET_CRC_V4 = 43;

    /** 索引条目最小长度：id(8) + nameLen(2) + typeId(1) + offset(4) + length(4) */
    private static final int MIN_INDEX_ENTRY_SIZE = 19;

    private final String fileName;
    private final FileAccess fileAccess;
    private IdManager idManager;
    /** P2-4: 后台 compact 会在其他线程替换索引，读取方必须能看到最新引用。 */
    private volatile IndexTable indexTable;
    /** P2-8: 可增长缓冲区 + 逻辑长度，避免每次写入都全量复制。 */
    private byte[] dataBuffer;
    private int dataLength;
    private boolean compressed;
    private int keyCount;
    private int indexOffset;
    private int dataOffset;
    private int relationsOffset;
    private int relationsLength;
    private byte[] relationsData = new byte[0];
    /** P3-4: V4 扩展段（TTL 元数据）在文件中的位置；V3 文件为 0。 */
    private int metaOffset;
    private int metaLength;
    /** P3-4: key → 过期时间（epoch millis）。没有 TTL 时为空。 */
    private Map<String, Long> ttlMetadata = new HashMap<>();
    private long nextId; // P1-4: 用于 serializeToBytes 访问

    /** 本次 load 实际读到的版本；0 表示文件尚不存在/未加载。旧版本在迁移后会被置为 {@link #VERSION}。 */
    private int loadedVersion = 0;

    // P2-7: 来自 RegistrySettings 的可调策略
    private int compressThreshold = Compressor.COMPRESS_THRESHOLD;
    private boolean autoCompact = false;
    private float compactThreshold = 0.3f;

    /** P3-6: compact 完成回调；由 Registry 注册用于指标统计。 */
    public interface CompactListener {
        void onCompacted(long durationNanos, boolean background);
    }

    private volatile CompactListener compactListener;

    /** P2-9: 本次 load 是否由 .bak 恢复而来。 */
    private boolean recoveredFromBackup = false;

    // P1-4: 异步保存相关字段
    private final Object lock = new Object();
    /** 串行化文件提交；配合 saveGeneration 防止较旧的快照覆盖较新的快照。 */
    private final Object writeLock = new Object();
    private long saveGeneration;
    private long lastWrittenGeneration;
    /** 已序列化但尚未提交的保存数；close() 需要等它们落盘，避免关闭时丢掉在途快照。 */
    private int pendingWrites;
    private volatile boolean closed = false;
    private volatile boolean dirty = false;
    private final AtomicInteger dirtyKeyCount = new AtomicInteger(0);
    private volatile boolean saveQueued = false;
    private volatile boolean saveScheduled = false;
    /** P2-1: 异步保存在合并请求时只需记住最大的待 checkpoint 序号。 */
    private long pendingCheckpointSeq = -1;

    /** P2-1: 快照落盘成功后回调，用于清理已经包含在快照里的 redo 记录。 */
    public interface CheckpointListener {
        void onCheckpoint(long seq);
    }

    private volatile CheckpointListener checkpointListener;

    /** P2-4: 数据区结构代次；compact 快照只有在代次未变时才能交换。 */
    private long dataGeneration;
    private final java.util.concurrent.atomic.AtomicBoolean compactQueued =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Registry-Save");
        t.setDaemon(true);
        return t;
    });

    /** P2-4: 后台 compact 专用线程，避免抢占保存线程。 */
    private static final ExecutorService COMPACT_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Registry-Compact");
        t.setDaemon(true);
        return t;
    });

    // Undo/Redo 由 Registry 统一管理，FileBackend 只负责持久化

    public FileBackend(String fileName, FileAccess fileAccess) {
        this.fileName = fileName;
        this.fileAccess = fileAccess;
        this.idManager = new IdManager();
        this.indexTable = new IndexTable();
        this.dataBuffer = new byte[0];
        this.dataLength = 0;
        this.compressed = false;
        this.keyCount = 0;
        this.indexOffset = HEADER_SIZE_V3;
        this.dataOffset = HEADER_SIZE_V3;
        this.relationsOffset = HEADER_SIZE_V3;
        this.relationsLength = 0;
        this.metaOffset = HEADER_SIZE_V3;
        this.metaLength = 0;
        this.nextId = 1;
    }

    /**
     * 迁移完成后的状态确认：此后所有读写都按最新格式处理。
     * <p>由 {@link LegacyFormatMigrator} 在成功落盘后调用，避免调用方误判为仍是旧文件。
     */
    void markUpgradedToLatest() {
        this.loadedVersion = VERSION;
    }

    static FileBackend open(String fileName, FileAccess fileAccess) {
        FileBackend backend = new FileBackend(fileName, fileAccess);
        if (fileAccess.exists(fileName)) {
            try {
                backend.load();
            } catch (IOException e) {
                throw new RuntimeException("Failed to open " + fileName + ": " + e.getMessage(), e);
            }
        }
        return backend;
    }

    public void load() throws IOException {
        byte[] primary;
        try (InputStream is = fileAccess.openRead(fileName)) {
            primary = readAllBytes(is);
        }

        try {
            loadFrom(primary, fileName);
        } catch (IOException e) {
            if (!tryRecoverFromBackup(e)) {
                throw e;
            }
        } catch (RuntimeException e) {
            if (!tryRecoverFromBackup(e)) {
                throw e;
            }
        }
    }

    /**
     * P2-9: 主文件损坏时尝试从 {@code *.bak} 恢复。
     * <p>恢复成功后会把损坏的主文件改名为 {@code *.corrupt} 保留现场，
     * 再把备份内容写回主文件，避免下一次写入把好备份覆盖成坏文件。
     */
    private boolean tryRecoverFromBackup(Throwable primaryError) {
        String bakName = fileName + ".bak";
        if (!fileAccess.exists(bakName)) {
            return false;
        }
        byte[] backup;
        try (InputStream is = fileAccess.openRead(bakName)) {
            backup = readAllBytes(is);
        } catch (IOException e) {
            primaryError.addSuppressed(e);
            return false;
        }

        try {
            loadFrom(backup, bakName);
        } catch (IOException | RuntimeException backupError) {
            primaryError.addSuppressed(backupError);
            return false;
        }

        try {
            restoreFromBackup(backup);
        } catch (IOException e) {
            primaryError.addSuppressed(e);
            return false;
        }
        recoveredFromBackup = true;
        return true;
    }

    private void restoreFromBackup(byte[] backup) throws IOException {
        String tmpName = fileName + ".tmp";
        try (OutputStream os = fileAccess.openWrite(tmpName)) {
            os.write(backup);
            os.flush();
            fileAccess.sync(os);
        }

        String corruptName = fileName + ".corrupt";
        boolean quarantined = false;
        if (fileAccess.exists(fileName)) {
            if (fileAccess.exists(corruptName)) {
                fileAccess.delete(corruptName);
            }
            renameWithFallback(fileAccess, fileName, corruptName);
            quarantined = true;
        }

        try {
            renameWithFallback(fileAccess, tmpName, fileName);
        } catch (IOException e) {
            if (quarantined) {
                try {
                    renameWithFallback(fileAccess, corruptName, fileName);
                } catch (IOException ignored) {
                }
            }
            try {
                fileAccess.delete(tmpName);
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    private void loadFrom(byte[] raw, String sourceName) throws IOException {
        // 允许同一实例先尝试主文件、失败后再解析备份，先重置所有解析状态
        relationsData = new byte[0];
        relationsOffset = 0;
        relationsLength = 0;
        metaOffset = 0;
        metaLength = 0;
        ttlMetadata = new HashMap<>();
        dataBuffer = new byte[0];
        dataLength = 0;

        if (raw.length < HEADER_SIZE_V1) {
            throw new FileCorruptedException(
                "File too short for header in " + sourceName + ": got " + raw.length + " bytes, minimum " + HEADER_SIZE_V1 + " required",
                sourceName, String.valueOf(HEADER_SIZE_V1), String.valueOf(raw.length), "load");
        }

        ByteBuffer hdr = ByteBuffer.wrap(raw);

        byte[] magic = new byte[4];
        hdr.get(magic);
        if (magic[0] != MAGIC[0] || magic[1] != MAGIC[1]
                || magic[2] != MAGIC[2] || magic[3] != MAGIC[3]) {
            String expectedHex = bytesToHex(MAGIC);
            String actualHex = bytesToHex(magic);
            throw new MagicMismatchException(
                "Invalid magic bytes in " + sourceName + ": expected [" + expectedHex + "], got [" + actualHex + "]",
                sourceName, expectedHex, actualHex, "load");
        }

        short version = hdr.getShort();
        boolean legacyFormat;
        int headerSize;
        if (version == 1) {
            legacyFormat = true;
            headerSize = HEADER_SIZE_V1;
        } else if (version == 2) {
            legacyFormat = false;
            headerSize = HEADER_SIZE_V2;
        } else if (version == 3) {
            legacyFormat = false;
            headerSize = HEADER_SIZE_V3;
        } else if (version == 4) {
            legacyFormat = false;
            headerSize = HEADER_SIZE_V4;
        } else {
            throw new VersionMismatchException(
                "Unsupported version " + version + " in " + sourceName + " (expected 1, 2, 3 or 4)",
                sourceName, String.valueOf(VERSION_V4), String.valueOf(version), "load");
        }
        if (raw.length < headerSize) {
            throw new FileCorruptedException(
                "File too short for V" + version + " header in " + sourceName + ": got " + raw.length
                    + " bytes, minimum " + headerSize + " required",
                sourceName, String.valueOf(headerSize), String.valueOf(raw.length), "load");
        }
        this.loadedVersion = version;

        byte flags = hdr.get();
        compressed = (flags & FLAG_COMPRESSED) != 0;
        boolean crcCoversWholeFile = (flags & FLAG_CRC_FULL) != 0;

        if (legacyFormat) {
            keyCount = hdr.get() & 0xFF; // 旧版：1 字节
        } else {
            keyCount = hdr.getInt(); // V2/V3：4 字节
        }
        indexOffset = hdr.getInt();
        dataOffset = hdr.getInt();
        int parsedRelationsOffset = dataOffset;
        int parsedRelationsLength = 0;
        if (version >= 3) {
            parsedRelationsOffset = hdr.getInt();
            parsedRelationsLength = hdr.getInt();
        }
        long nextIdVal = hdr.getLong();
        int parsedMetaOffset = -1;
        int parsedMetaLength = 0;
        if (version >= 4) {
            parsedMetaOffset = hdr.getInt();
            parsedMetaLength = hdr.getInt();
        }
        int storedCrc = hdr.getInt();

        // 结构校验
        if (indexOffset < 0 || dataOffset < 0) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName + ": indexOffset=" + indexOffset + ", dataOffset=" + dataOffset,
                    sourceName, String.valueOf(indexOffset), String.valueOf(dataOffset), "load");
        }
        if (dataOffset < indexOffset) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName + ": dataOffset < indexOffset",
                    sourceName, String.valueOf(dataOffset), String.valueOf(indexOffset), "load");
        }
        if (indexOffset > raw.length || dataOffset > raw.length) {
            throw new FileCorruptedException("Offsets beyond file in " + sourceName,
                    sourceName, String.valueOf(dataOffset), String.valueOf(raw.length), "load");
        }

        int dataEnd = raw.length;
        if (version >= 3) {
            int relationsEnd = version >= 4 ? parsedMetaOffset : raw.length;
            if (parsedRelationsLength < 0
                    || parsedRelationsOffset < dataOffset
                    || parsedRelationsOffset > raw.length
                    || parsedRelationsLength > raw.length - parsedRelationsOffset
                    || parsedRelationsOffset + parsedRelationsLength != relationsEnd) {
                throw new FileCorruptedException(
                    "Corrupt relations section in " + sourceName + ": offset=" + parsedRelationsOffset
                        + ", length=" + parsedRelationsLength + ", end=" + relationsEnd
                        + ", fileSize=" + raw.length,
                    sourceName, String.valueOf(parsedRelationsOffset), String.valueOf(parsedRelationsLength), "load");
            }
            if (version >= 4
                    && (parsedMetaLength < 0
                        || parsedMetaOffset < parsedRelationsOffset + parsedRelationsLength
                        || parsedMetaOffset > raw.length
                        || parsedMetaLength > raw.length - parsedMetaOffset
                        || parsedMetaOffset + parsedMetaLength != raw.length)) {
                throw new FileCorruptedException(
                    "Corrupt metadata section in " + sourceName + ": offset=" + parsedMetaOffset
                        + ", length=" + parsedMetaLength + ", fileSize=" + raw.length,
                    sourceName, String.valueOf(parsedMetaOffset), String.valueOf(parsedMetaLength), "load");
            }
            dataEnd = parsedRelationsOffset;
            relationsData = new byte[parsedRelationsLength];
            System.arraycopy(raw, parsedRelationsOffset, relationsData, 0, parsedRelationsLength);
            // 结构性校验：截断/未知类型等问题在这里就暴露，便于触发 .bak 回退
            RelationCodec.decode(relationsData, sourceName);
            if (version >= 4 && parsedMetaLength > 0) {
                byte[] metaData = new byte[parsedMetaLength];
                System.arraycopy(raw, parsedMetaOffset, metaData, 0, parsedMetaLength);
                ttlMetadata = TtlManager.decode(metaData, sourceName);
            }
        }

        // 解析 ID 区域：在头部之后是 idSection(nextId 8 + bitmap)
        int pos = headerSize;
        if (pos + 8 > raw.length) {
            throw new FileCorruptedException("Truncated id section in " + sourceName, sourceName, "8", String.valueOf(raw.length - pos), "load");
        }
        long storedNextId = ByteBuffer.wrap(raw, pos, 8).getLong();
        pos += 8;
        int bitmapLen = indexOffset - (headerSize + 8);
        if (bitmapLen < 0) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName + ": indexOffset=" + indexOffset,
                    sourceName, String.valueOf(indexOffset), String.valueOf(headerSize), "load");
        }
        if (pos + bitmapLen > raw.length) {
            throw new FileCorruptedException("Truncated bitmap in " + sourceName, sourceName, String.valueOf(bitmapLen), String.valueOf(raw.length - pos), "load");
        }
        byte[] bitmapData = new byte[bitmapLen];
        System.arraycopy(raw, pos, bitmapData, 0, bitmapLen);
        pos += bitmapLen;
        // 解析 index 区
        if (dataOffset < indexOffset) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName, sourceName, String.valueOf(dataOffset), String.valueOf(indexOffset), "load");
        }
        if (indexOffset < 0 || dataOffset < 0 || indexOffset > raw.length || dataOffset > raw.length) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName, sourceName, String.valueOf(indexOffset), String.valueOf(dataOffset), "load");
        }
        int indexSize = dataOffset - indexOffset;
        if (indexSize < 0 || indexOffset + indexSize > raw.length) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName + ": index out of range", sourceName, String.valueOf(indexOffset), String.valueOf(raw.length), "load");
        }
        byte[] indexData = new byte[indexSize];
        try {
            System.arraycopy(raw, indexOffset, indexData, 0, indexSize);
        } catch (Exception e) {
            throw new FileCorruptedException("Corrupt index area in " + sourceName, sourceName, String.valueOf(indexOffset), String.valueOf(indexSize), "load");
        }
        // data 区
        int dataSize = dataEnd - dataOffset;
        if (dataSize < 0) {
            throw new FileCorruptedException("Corrupt header offsets in " + sourceName + ": dataOffset=" + dataOffset,
                    sourceName, String.valueOf(dataOffset), String.valueOf(dataEnd), "load");
        }
        byte[] rawData = new byte[dataSize];
        System.arraycopy(raw, dataOffset, rawData, 0, dataSize);
        // 解压
        if (compressed) {
            try {
                dataBuffer = Compressor.decompress(rawData, true);
            } catch (Exception e) {
                if (e instanceof FileCorruptedException) {
                    throw e;
                }
                throw new FileCorruptedException("Failed to decompress data: " + e.getMessage(), sourceName, "decompress", e.getMessage(), "load");
            }
        } else {
            dataBuffer = rawData;
        }
        dataLength = dataBuffer.length;

        // 恢复 IdManager 和 IndexTable
        idManager = new IdManager();
        byte[] idSerialized = new byte[8 + bitmapData.length];
        ByteBuffer.wrap(idSerialized).putLong(storedNextId).put(bitmapData);
        idManager.deserialize(idSerialized);
        this.nextId = storedNextId;

        try {
            indexTable = new IndexTable();
            int[] cursor = new int[]{0};
            while (cursor[0] < indexData.length) {
                if (indexData.length - cursor[0] < MIN_INDEX_ENTRY_SIZE) {
                    throw new FileCorruptedException("Corrupt index area in " + sourceName + ": truncated entry at " + cursor[0],
                            sourceName, String.valueOf(cursor[0]), String.valueOf(indexData.length), "load");
                }
                IndexTable.IndexEntry entry = IndexTable.IndexEntry.deserialize(indexData, cursor);
                int entryOffset = entry.getOffset();
                int entryLength = entry.getLength();
                if (entryOffset < 0 || entryLength < 0
                        || entryOffset > dataLength
                        || entryOffset + entryLength > dataLength) {
                    throw new FileCorruptedException(
                            "Index entry out of range in " + sourceName + ": offset=" + entryOffset
                                    + ", length=" + entryLength + ", dataArea=" + dataLength,
                            sourceName, String.valueOf(entryOffset), String.valueOf(entryLength), "load");
                }
                indexTable.add(entry);
            }
        } catch (FileCorruptedException e) {
            throw e;
        } catch (Exception e) {
            throw new FileCorruptedException("Corrupt index area in " + sourceName + ": " + e.getMessage(),
                    sourceName, String.valueOf(keyCount), String.valueOf(indexData.length), "load");
        }

        // keyCount 交叉校验：V1 的 1 字节 keyCount 在 >255 时会溢出，允许「溢出值一致」的情况
        int actualCount = indexTable.count();
        if (keyCount != actualCount && !(legacyFormat && actualCount > 255 && (actualCount & 0xFF) == keyCount)) {
            throw new FileCorruptedException("keyCount mismatch in " + sourceName + ": header=" + keyCount + ", actual=" + actualCount,
                    sourceName, String.valueOf(keyCount), String.valueOf(actualCount), "load");
        }
        this.keyCount = actualCount;

        // P1-8: CRC32 校验放在最后，保证结构性损坏能先被精确诊断。
        // 新文件（FLAG_CRC_FULL）：CRC 覆盖整文件（CRC 字段按 0 参与计算）；
        // 旧文件：按「header 之后 body-only」算法校验，保持向后兼容。
        int crcPosition = headerSize - CRC_SIZE;
        if (crcCoversWholeFile) {
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(raw, 0, crcPosition);
            crc.update(new byte[CRC_SIZE], 0, CRC_SIZE);
            crc.update(raw, crcPosition + CRC_SIZE, raw.length - crcPosition - CRC_SIZE);
            int fullCrc = (int) crc.getValue();
            if (storedCrc != fullCrc) {
                throw new FileCorruptedException(
                    "CRC32 mismatch in " + sourceName + ": stored=" + storedCrc + ", computed=" + fullCrc,
                    sourceName, String.valueOf(storedCrc), String.valueOf(fullCrc), "load");
            }
        } else {
            java.util.zip.CRC32 legacyCrc = new java.util.zip.CRC32();
            if (raw.length > headerSize) {
                legacyCrc.update(raw, headerSize, raw.length - headerSize);
            }
            if (storedCrc != (int) legacyCrc.getValue()) {
                throw new FileCorruptedException(
                    "CRC32 mismatch in " + sourceName + ": stored=" + storedCrc
                        + ", computed=" + (int) legacyCrc.getValue(),
                    sourceName, String.valueOf(storedCrc), String.valueOf((int) legacyCrc.getValue()), "load");
            }
        }

        this.relationsOffset = version >= 3 ? parsedRelationsOffset : dataOffset;
        this.relationsLength = relationsData.length;
        this.metaOffset = version >= 4 ? parsedMetaOffset : raw.length;
        this.metaLength = version >= 4 ? parsedMetaLength : 0;
        synchronized (lock) {
            dirty = false;
            dirtyKeyCount.set(0);
        }
    }

    private void checkClosed() {
        if (closed) {
            throw new IllegalStateException("FileBackend is closed");
        }
    }

    /**
     * P2-5: rename 兜底。优先调用 {@link FileAccess#rename}（本地文件通常是原子的）；
     * 失败时退化为「copy + fsync + delete」，覆盖跨文件系统、SAF provider 不支持 rename 等情况。
     */
    static void renameWithFallback(FileAccess fileAccess, String from, String to) throws IOException {
        try {
            fileAccess.rename(from, to);
            return;
        } catch (IOException renameError) {
            try (InputStream is = fileAccess.openRead(from);
                 OutputStream os = fileAccess.openWrite(to)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    os.write(buf, 0, n);
                }
                os.flush();
                fileAccess.sync(os);
            } catch (IOException copyError) {
                renameError.addSuppressed(copyError);
                throw renameError;
            }
            if (!fileAccess.delete(from)) {
                throw new IOException("Failed to rename " + from + " to " + to
                        + ": fallback copy succeeded but source could not be deleted", renameError);
            }
        }
    }

    /**
     * P0-3: 先写临时文件并 fsync，再 rename 覆盖主文件，最后保留上一版本为 {@code *.bak}。
     * <p>避免「先 delete 再直写」在掉电/进程被杀/磁盘满时摧毁唯一副本。
     */
    void writeFile(byte[] fileContent) throws IOException {
        String tmpName = fileName + ".tmp";
        try (OutputStream os = fileAccess.openWrite(tmpName)) {
            os.write(fileContent);
            os.flush();
            fileAccess.sync(os);
        } catch (IOException e) {
            // 临时文件写失败不影响主文件，清理后抛出
            try {
                fileAccess.delete(tmpName);
            } catch (Exception ignored) {
            }
            throw e;
        }

        String bakName = fileName + ".bak";
        boolean backedUp = false;
        if (fileAccess.exists(fileName)) {
            try {
                if (fileAccess.exists(bakName)) {
                    fileAccess.delete(bakName);
                }
                renameWithFallback(fileAccess, fileName, bakName);
                backedUp = true;
            } catch (IOException ignored) {
                // 备份失败不阻断写入，继续 rename 覆盖（部分平台 rename 可原子覆盖）
            }
        }

        try {
            renameWithFallback(fileAccess, tmpName, fileName);
        } catch (IOException e) {
            // 提交失败：尽最大努力把上一版本还原回主文件名
            if (backedUp) {
                try {
                    if (!fileAccess.exists(fileName) && fileAccess.exists(bakName)) {
                        renameWithFallback(fileAccess, bakName, fileName);
                    }
                } catch (IOException ignored) {
                }
            }
            throw new IOException("Failed to commit " + fileName + ": " + e.getMessage(), e);
        }
    }

    public void save() throws IOException {
        save(-1);
    }

    /**
     * @param checkpointSeq P2-1: 序列化开始前捕获的 redo 序号；落盘成功后用它清理 redo。
     *                      传负数表示不触发 checkpoint（直接使用 FileBackend 的场景）。
     */
    public void save(long checkpointSeq) throws IOException {
        byte[] fileContent;
        long generation;
        synchronized (lock) {
            checkClosed();
            if (!dirty) {
                // 可能存在「已序列化但还没写盘」的异步保存：此时 dirty 已被清零，
                // 若直接返回，调用方在 save() 之后立刻打开文件会看到旧文件甚至空文件。
                awaitPendingWritesLocked();
                if (!dirty) {
                    return;
                }
            }
            fileContent = serializeToBytes();
            dirty = false;
            dirtyKeyCount.set(0);
            generation = ++saveGeneration;
            pendingWrites++;
        }
        // 锁外写文件；writeLock + generation 保证「旧快照不会覆盖新快照」
        try {
            synchronized (writeLock) {
                if (generation < lastWrittenGeneration) {
                    // 已有更新的快照落盘，其内容必然覆盖本次待 checkpoint 的状态
                    notifyCheckpoint(checkpointSeq);
                    return;
                }
                writeFile(fileContent);
                lastWrittenGeneration = generation;
                notifyCheckpoint(checkpointSeq);
            }
        } catch (IOException e) {
            synchronized (lock) {
                dirty = true;
                if (dirtyKeyCount.get() == 0) {
                    dirtyKeyCount.set(1);
                }
            }
            throw new RuntimeException("Failed to save registry: " + e.getMessage(), e);
        } finally {
            synchronized (lock) {
                pendingWrites--;
                lock.notifyAll();
            }
        }
    }

    private void notifyCheckpoint(long seq) {
        if (seq < 0) {
            return;
        }
        CheckpointListener listener = checkpointListener;
        if (listener == null) {
            return;
        }
        try {
            listener.onCheckpoint(seq);
        } catch (RuntimeException e) {
            // redo 清理失败不应影响已经成功的主文件落盘
            logError("redo checkpoint failed: " + e.getMessage(), e);
        }
    }

    public void setCheckpointListener(CheckpointListener listener) {
        this.checkpointListener = listener;
    }

    /**
     * 异步保存：在后台单线程执行 {@link #save()}，相同实例的多次调用会自动合并。
     * <p>适用于 UI 线程上的设置写入，避免磁盘 I/O 造成主线程卡顿。
     * 进程退出前如需确保落盘，请再调用一次同步的 {@link #save()}（例如 close 时）。
     */
    public void saveAsync() {
        saveAsync(-1);
    }

    public void saveAsync(long checkpointSeq) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            pendingCheckpointSeq = Math.max(pendingCheckpointSeq, checkpointSeq);
            saveQueued = true;
            if (saveScheduled) {
                return;
            }
            saveScheduled = true;
        }
        SAVE_EXECUTOR.execute(() -> {
            while (true) {
                long seq;
                synchronized (lock) {
                    if (!saveQueued || closed) {
                        saveScheduled = false;
                        return;
                    }
                    saveQueued = false;
                    seq = pendingCheckpointSeq;
                    pendingCheckpointSeq = -1;
                }
                try {
                    save(seq);
                } catch (Throwable t) {
                    logError("saveAsync failed: " + t.getMessage(), t);
                }
            }
        });
    }

    /**
     * 关闭：拒绝新的保存请求，并等待已序列化的在途快照落盘。
     * <p>必须等待，否则调用方（如 {@code Registry.close()}）返回后立即删除/退出进程，
     * 会造成「dirty 已被清零、数据尚未写入」的静默丢失。
     */
    public void close() {
        synchronized (lock) {
            closed = true;
            saveQueued = false;
            saveScheduled = false;
            awaitPendingWritesLocked();
        }
    }

    /** 等待所有已序列化的在途快照写完；调用方必须持有 {@link #lock}。 */
    /**
     * P3-7: 等待进行中的写入完成，并在 {@code action} 执行期间保持文件稳定。
     *
     * <p>持有内部 {@link #lock} 会阻止其他线程的 {@link #save(long)} / {@link #saveAsync(long)}
     * 开始新的写盘，因此调用方可以在 action 内复制主文件而不会读到写了一半的版本。
     * 本线程内重入的 save/compact 仍然可用（synchronized 可重入）。
     */
    void runWithStableFiles(Runnable action) {
        synchronized (lock) {
            awaitPendingWritesLocked();
            action.run();
        }
    }

    private void awaitPendingWritesLocked() {
        while (pendingWrites > 0) {
            try {
                lock.wait(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** android.util.Log 在纯 JVM 单测里没有实现，这里吞掉异常避免异步线程被打断。 */
    private static void logError(String message, Throwable t) {
        try {
            android.util.Log.e("Registry", message, t);
        } catch (RuntimeException ignored) {
            // unit test stub
        }
    }

    public byte[] serializeToBytes() throws IOException {
        synchronized (lock) {
            // P0-1: 以索引区实际条目数为准，避免内存字段与索引不一致时把损坏数据写进文件
            keyCount = indexTable.count();

            byte[] idSerialized = idManager.serialize();
            ByteBuffer idBuf = ByteBuffer.wrap(idSerialized);
            long nextIdVal = idBuf.getLong();
            byte[] bitmapPayload = new byte[idBuf.remaining()];
            idBuf.get(bitmapPayload);

            int bitmapSectionSize = 8 + bitmapPayload.length;
            // P3-4: 只有已经写过 TTL（或本来就是 V4）才升级；纯 V3 数据保持 V3。
            boolean writeV4 = loadedVersion >= VERSION_V4 || !ttlMetadata.isEmpty();
            int writeVersion = writeV4 ? VERSION_V4 : VERSION;
            int headerSize = writeV4 ? HEADER_SIZE_V4 : HEADER_SIZE_V3;
            int savedIndexOffset = headerSize + bitmapSectionSize;

            byte[] indexBytes = indexTable.serialize();
            int savedDataOffset = savedIndexOffset + indexBytes.length;

            // P2-8: 只序列化逻辑长度，避免把扩容后的空闲容量写进文件
            byte[] rawData = (dataLength == dataBuffer.length)
                    ? dataBuffer : java.util.Arrays.copyOf(dataBuffer, dataLength);
            byte[] writeData = rawData;
            // P1-8: 新文件统一标记「CRC 覆盖整文件」，加载端据此选择校验算法；
            // 旧文件没有这个位，仍按 body-only CRC 校验。
            byte flags = (byte) FLAG_CRC_FULL;
            if (rawData.length > 0 && Compressor.shouldCompress(rawData, compressThreshold)) {
                byte[] compressedData = Compressor.compress(rawData, compressThreshold);
                // compress() 对不可压缩数据返回原数组（长度未变），
                // 此时不能打 COMPRESSED 标记，否则 load 会把原始数据当压缩流解析
                if (compressedData.length < rawData.length) {
                    writeData = compressedData;
                    flags |= FLAG_COMPRESSED;
                }
            }

            byte[] relBytes = relationsData;
            int savedRelationsOffset = savedDataOffset + writeData.length;
            byte[] metaBytes = writeV4 ? TtlManager.encode(ttlMetadata) : new byte[0];
            int savedMetaOffset = savedRelationsOffset + relBytes.length;
            int totalSize = savedMetaOffset + metaBytes.length;
            ByteBuffer full = ByteBuffer.allocate(totalSize);

            full.put(MAGIC);
            full.putShort((short) writeVersion);
            full.put(flags);
            full.putInt(keyCount);
            full.putInt(savedIndexOffset);
            full.putInt(savedDataOffset);
            full.putInt(savedRelationsOffset);
            full.putInt(relBytes.length);
            full.putLong(nextIdVal);
            if (writeV4) {
                full.putInt(savedMetaOffset);
                full.putInt(metaBytes.length);
            }

            // P1-8: CRC32 覆盖整个文件（此时 CRC 字段仍为 0，等价于「CRC 字段置零后计算」）。
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            int crcPosition = full.position();
            full.putInt(0); // CRC placeholder

            byte[] idSection = new byte[bitmapSectionSize];
            ByteBuffer.wrap(idSection).putLong(nextIdVal).put(bitmapPayload);
            full.put(idSection);

            full.put(indexBytes);
            full.put(writeData);
            full.put(relBytes);
            if (writeV4) {
                full.put(metaBytes);
            }

            crc.update(full.array(), 0, totalSize);
            ByteBuffer crcBuf = ByteBuffer.wrap(full.array(), crcPosition, 4);
            crcBuf.putInt((int) crc.getValue());

            // 保存成功后内存中的布局也随之切换，后续增量写入不再回到 V3。
            this.loadedVersion = writeVersion;
            this.relationsOffset = savedRelationsOffset;
            this.relationsLength = relBytes.length;
            this.metaOffset = savedMetaOffset;
            this.metaLength = metaBytes.length;

            return full.array();
        }
    }

    public byte[] getValueData(IndexTable.IndexEntry entry) {
        synchronized (lock) {
            // P2-4: 调用方可能持有后台 compact 之前的旧条目（offset 指向旧数据区）。
            // 索引条目在 compact 时会被重建，因此按名字重新解析到当前条目。
            IndexTable.IndexEntry current = entry;
            try {
                IndexTable.IndexEntry found = indexTable.findByName(entry.getName());
                if (found != entry) {
                    current = found;
                }
            } catch (KeyNotFoundException e) {
                return new byte[0];
            }
            int off = current.getOffset();
            int len = current.getLength();
            if (off < 0 || len < 0 || off + len > dataLength) {
                return new byte[0];
            }
            byte[] result = new byte[len];
            System.arraycopy(dataBuffer, off, result, 0, len);
            return result;
        }
    }

    public int[] writeValueData(byte[] data) {
        synchronized (lock) {
            int offset = dataLength;
            int length = data.length;
            int required = offset + length;
            if (required > dataBuffer.length) {
                // P2-8: 扩容采用倍增，写入摊销 O(1)，不再每次复制整个 dataArea
                long capacity = Math.max(64, dataBuffer.length);
                while (capacity < required) {
                    capacity <<= 1;
                }
                if (capacity > Integer.MAX_VALUE - 8) {
                    capacity = required;
                }
                dataBuffer = java.util.Arrays.copyOf(dataBuffer, (int) capacity);
            }
            System.arraycopy(data, 0, dataBuffer, offset, length);
            dataLength = required;
            return new int[]{offset, length};
        }
    }

    public long addEntry(String name, int typeId, byte[] data) {
        synchronized (lock) {
            long id = idManager.allocate();
            int[] pos = writeValueData(data);
            IndexTable.IndexEntry entry = new IndexTable.IndexEntry(id, name, typeId, pos[0], pos[1]);
            indexTable.add(entry);
            keyCount = indexTable.count();
            dataGeneration++;
            markDirtyLocked();
            return id;
        }
    }

    public void updateEntryData(String name, int typeId, byte[] data) {
        synchronized (lock) {
            IndexTable.IndexEntry old = indexTable.findByName(name);
            int[] pos = writeValueData(data);
            IndexTable.IndexEntry updated = new IndexTable.IndexEntry(
                    old.getId(), name, typeId, pos[0], pos[1]);
            indexTable.add(updated);
            keyCount = indexTable.count();
            dataGeneration++;
            markDirtyLocked();
        }
    }

    public void deleteEntry(String name) {
        synchronized (lock) {
            IndexTable.IndexEntry entry = indexTable.findByName(name);
            idManager.free(entry.getId());
            indexTable.remove(name);
            keyCount = indexTable.count();
            dataGeneration++;
            markDirtyLocked();
        }
    }

    public void deleteEntryById(long id) {
        synchronized (lock) {
            idManager.free(id);
            indexTable.removeById(id);
            keyCount = indexTable.count();
            dataGeneration++;
            markDirtyLocked();
        }
    }

    public void compact() {
        long startNanos = System.nanoTime();
        synchronized (lock) {
            List<IndexTable.IndexEntry> entries = indexTable.getEntries();
            IndexTable newIndex = new IndexTable();
            ByteArrayOutputStream newData = new ByteArrayOutputStream();

            for (IndexTable.IndexEntry entry : entries) {
                byte[] valData = getValueData(entry);
                int offset = newData.size();
                newData.write(valData, 0, valData.length);
                // P0-2: 保留原 ID，避免 compact 后 WAL/外部引用失效
                newIndex.add(new IndexTable.IndexEntry(
                        entry.getId(), entry.getName(), entry.getTypeId(), offset, valData.length));
            }

            byte[] compacted = newData.toByteArray();
            this.indexTable = newIndex;
            this.keyCount = newIndex.count();
            this.dataBuffer = compacted;
            this.dataLength = compacted.length;
            this.compressed = false;
            dataGeneration++;
            markDirtyLocked();
        }
        notifyCompacted(System.nanoTime() - startNanos, false);
    }

    /**
     * P2-4: 后台 compact。只在「拷贝快照」时短暂持锁，重建索引/数据区在锁外完成，
     * 最后按 {@link #dataGeneration} 校验期间是否有写入；有写入则放弃本次结果。
     * <p>compact 只是回收垃圾，失败/放弃都不影响正确性，下一次保存会再尝试。
     */
    public void compactAsync() {
        if (!compactQueued.compareAndSet(false, true)) {
            return;
        }
        COMPACT_EXECUTOR.execute(() -> {
            long startNanos = System.nanoTime();
            boolean didCompact = false;
            try {
                CompactSnapshot snapshot;
                synchronized (lock) {
                    if (closed || !autoCompact || getGarbageRatioLocked() <= compactThreshold) {
                        return;
                    }
                    List<IndexTable.IndexEntry> entries = indexTable.getEntries();
                    snapshot = new CompactSnapshot(entries, dataBuffer, dataLength, dataGeneration);
                }

                IndexTable newIndex = new IndexTable();
                ByteArrayOutputStream newData = new ByteArrayOutputStream();
                for (IndexTable.IndexEntry entry : snapshot.entries) {
                    int off = newData.size();
                    if (entry.getOffset() >= 0 && entry.getLength() >= 0
                            && entry.getOffset() + entry.getLength() <= snapshot.dataLength) {
                        newData.write(snapshot.data, entry.getOffset(), entry.getLength());
                    }
                    newIndex.add(new IndexTable.IndexEntry(
                            entry.getId(), entry.getName(), entry.getTypeId(), off, entry.getLength()));
                }
                byte[] compacted = newData.toByteArray();

                synchronized (lock) {
                    if (closed || dataGeneration != snapshot.generation) {
                        return;
                    }
                    this.indexTable = newIndex;
                    this.keyCount = newIndex.count();
                    this.dataBuffer = compacted;
                    this.dataLength = compacted.length;
                    this.compressed = false;
                    dataGeneration++;
                    markDirtyLocked();
                }
                didCompact = true;
            } catch (Throwable t) {
                logError("background compact failed: " + t.getMessage(), t);
            } finally {
                compactQueued.set(false);
                if (didCompact) {
                    notifyCompacted(System.nanoTime() - startNanos, true);
                }
            }
        });
    }

    /** P2-4: 当前是否值得触发一次后台 compact。 */
    public boolean shouldCompactAsync() {
        synchronized (lock) {
            return !closed && autoCompact && getGarbageRatioLocked() > compactThreshold;
        }
    }

    private static final class CompactSnapshot {
        final List<IndexTable.IndexEntry> entries;
        final byte[] data;
        final int dataLength;
        final long generation;

        CompactSnapshot(List<IndexTable.IndexEntry> entries, byte[] data,
                        int dataLength, long generation) {
            this.entries = entries;
            this.data = data;
            this.dataLength = dataLength;
            this.generation = generation;
        }
    }

    /**
     * P2-3: 事务回滚用。按原 ID 重新放入条目，避免回滚后 ID 被重复分配。
     * <p>只恢复内存状态，数据区会追加一份新副本（旧副本成为垃圾，由 compact 回收）。
     */
    public void restoreEntry(long id, String name, int typeId, byte[] data) {
        synchronized (lock) {
            // 先清掉同名/同 ID 的临时状态
            try {
                IndexTable.IndexEntry byName = indexTable.findByName(name);
                idManager.free(byName.getId());
                indexTable.remove(name);
            } catch (cn.panda.utils.library.Registry.exceptions.KeyNotFoundException ignored) {
            }
            try {
                IndexTable.IndexEntry byId = indexTable.findById(id);
                idManager.free(byId.getId());
                indexTable.removeById(byId.getId());
            } catch (cn.panda.utils.library.Registry.exceptions.IdNotFoundException ignored) {
            }

            int[] pos = writeValueData(data);
            idManager.markUsed(id);
            indexTable.add(new IndexTable.IndexEntry(id, name, typeId, pos[0], pos[1]));
            keyCount = indexTable.count();
            dataGeneration++;
            markDirtyLocked();
        }
    }

    /**
     * P2-8: 落盘前按「垃圾字节占比」决定是否 compact。
     * <p>刻意不放在 {@link #save()} 里：{@code save()} 可能运行在异步保存线程，
     * 而 compact 会替换 {@link IndexTable}，Registry 缓存的引用与条目 offset 会短暂失效。
     * 因此由调用方（Registry）在自己的锁内调用本方法，并在返回 true 时刷新索引引用。
     *
     * @return 是否执行了 compact
     */
    public boolean autoCompactIfNeeded() {
        synchronized (lock) {
            if (!autoCompact || getGarbageRatioLocked() <= compactThreshold) {
                return false;
            }
            compact();
            return true;
        }
    }

    private void markDirtyLocked() {
        dirty = true;
        dirtyKeyCount.incrementAndGet();
    }

    /** 标记「需要落盘」（关系段等非数据区变更也走这里，保证保存时不会被脏检查短路）。 */
    public void markDirty() {
        synchronized (lock) {
            markDirtyLocked();
        }
    }

    public boolean isDirty() {
        return dirty;
    }

    public int getDirtyKeyCount() {
        return dirtyKeyCount.get();
    }

    public boolean isRecoveredFromBackup() {
        return recoveredFromBackup;
    }

    public void setRelationsData(byte[] data) {
        synchronized (lock) {
            byte[] copy = (data == null) ? new byte[0] : data.clone();
            if (!java.util.Arrays.equals(copy, relationsData)) {
                relationsData = copy;
                markDirtyLocked();
            }
        }
    }

    public byte[] getRelationsData() {
        synchronized (lock) {
            return relationsData.clone();
        }
    }

    /**
     * P3-4: 替换 TTL 元数据（key → 过期 epoch millis）。
     * <p>内容变化会标记脏，下一次保存时写入 V4 扩展段。
     */
    public void setTtlMetadata(Map<String, Long> metadata) {
        synchronized (lock) {
            Map<String, Long> copy = new java.util.TreeMap<>();
            if (metadata != null) {
                for (Map.Entry<String, Long> entry : metadata.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        copy.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (!copy.equals(ttlMetadata)) {
                ttlMetadata = copy;
                markDirtyLocked();
            }
        }
    }

    /** P3-4: 当前 TTL 元数据的快照（按 key 排序）。 */
    public Map<String, Long> getTtlMetadata() {
        synchronized (lock) {
            return new java.util.TreeMap<>(ttlMetadata);
        }
    }

    /** P3-4: V4 扩展段起始偏移；V3 文件等于文件长度。 */
    public int getMetaOffset() {
        synchronized (lock) {
            return metaOffset;
        }
    }

    /** P3-4: V4 扩展段长度；V3 文件为 0。 */
    public int getMetaLength() {
        synchronized (lock) {
            return metaLength;
        }
    }

    public void setCompressThreshold(int compressThreshold) {
        this.compressThreshold = compressThreshold;
    }

    public int getCompressThreshold() {
        return compressThreshold;
    }

    public void setAutoCompact(boolean autoCompact) {
        this.autoCompact = autoCompact;
    }

    public boolean isAutoCompact() {
        return autoCompact;
    }

    /** P3-6: 注册 compact 完成回调；传 {@code null} 移除。 */
    public void setCompactListener(CompactListener listener) {
        this.compactListener = listener;
    }

    private void notifyCompacted(long durationNanos, boolean background) {
        CompactListener listener = this.compactListener;
        if (listener == null) {
            return;
        }
        try {
            listener.onCompacted(durationNanos, background);
        } catch (RuntimeException e) {
            logError("compact listener failed: " + e.getMessage(), e);
        }
    }

    public void setCompactThreshold(float compactThreshold) {
        this.compactThreshold = compactThreshold;
    }

    public float getCompactThreshold() {
        return compactThreshold;
    }

    /** 数据区中仍然有效的字节数（索引条目的长度之和）。 */
    public int getLiveDataLength() {
        synchronized (lock) {
            int live = 0;
            for (IndexTable.IndexEntry entry : indexTable.getEntries()) {
                live += entry.getLength();
            }
            return live;
        }
    }

    public int getDataLength() {
        return dataLength;
    }

    /**
     * 死值占比 = (数据区长度 - 有效字节数) / 数据区长度，取值 [0,1]。
     * <p>用于 autoCompact 判断：比例越高说明 update/delete 留下的垃圾越多。
     */
    public float getGarbageRatio() {
        synchronized (lock) {
            return getGarbageRatioLocked();
        }
    }

    private float getGarbageRatioLocked() {
        if (dataLength <= 0) {
            return 0f;
        }
        int live = 0;
        for (IndexTable.IndexEntry entry : indexTable.getEntries()) {
            live += entry.getLength();
        }
        if (live >= dataLength) {
            return 0f;
        }
        return (dataLength - live) / (float) dataLength;
    }

    public IdManager getIdManager() {
        return idManager;
    }

    public IndexTable getIndexTable() {
        return indexTable;
    }

    public String getFileName() {
        return fileName;
    }

    /** 本次 load 实际读到的文件版本；0 表示文件不存在。 */
    public int getLoadedVersion() {
        return loadedVersion;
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