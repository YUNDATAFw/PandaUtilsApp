package cn.panda.utils.library.Registry;

import android.content.Context;
import android.net.Uri;
import cn.panda.utils.library.Registry.exceptions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

public class Registry {

    private final String registryName;
    private final FileAccess fileAccess;
    private final RegistrySettings settings;
    private final FileBackend fileBackend;
    /**
     * P0-2 / P2-4: 索引可能被同步或后台 compact 替换，Registry 不允许缓存该引用，
     * 每次使用时都从 {@link FileBackend} 取当前索引。
     */
    private IdManager idManager;
    private RelationManager relationManager;
    private CycleDetector cycleDetector;
    private Propagator propagator;
    private UndoManager undoManager;
    private TransactionManager txManager;
    /** P2-2: 读缓存用 ConcurrentHashMap，读路径可以在读锁下并发填充。 */
    private final Map<String, Object> memtable;
    private final Map<Long, byte[]> redoNewValues;
    /** volatile：定时刷盘/关闭钩子在其他线程读取，需保证可见性。 */
    private volatile boolean closed;

    /**
     * P2-2: 读写锁。写方法持写锁，纯读方法持读锁，允许多个读并发。
     * <p>注意：ReentrantReadWriteLock 不支持读锁升级为写锁，任何会修改状态的路径都必须直接走写锁。
     */
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
    private final Lock readLock = rwLock.readLock();
    private final Lock writeLock = rwLock.writeLock();

    /** P2-1: redo log（未 checkpoint 的最近写入），用于崩溃后回放。 */
    private RedoLog redoLog;
    /** P2-1: redo 里带回了 V3 关系段时，加载阶段按关系段重建（即使主文件还是 V1/V2 或不存在）。 */
    private boolean replayedRelations;

    /** P2-3: 每个 key 的最近修改版本号，用于事务冲突检测。 */
    private final Map<String, Long> keyVersions = new HashMap<>();
    private long versionCounter;
    /** 事务提交期间抑制单条 redo 记录与中途自动刷盘。 */
    private boolean applyingTransaction;

    /** 定时刷盘调度器 (P1-1)。P1-9: 所有实例共享一条线程，避免每个 Registry 泄漏线程。 */
    private static final ScheduledExecutorService FLUSH_SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "Registry-Flush");
                t.setDaemon(true);
                return t;
            });

    /** 当前实例的定时刷盘任务，close() 时只取消自己这一个。 */
    private java.util.concurrent.ScheduledFuture<?> flushFuture;

    /** ShutdownHook 引用，用于注销 (P1-1)。 */
    private Thread shutdownHook;

    public static Registry open(Context context, Uri uri) throws IOException {
        FileAccess fileAccess = resolveFileAccess(context, uri);
        String name = extractFileName(uri);
        RegistrySettings settings = RegistrySettings.defaults();
        return open(name, fileAccess, settings);
    }

    public static Registry open(Context context, Uri uri, RegistrySettings settings) throws IOException {
        FileAccess fileAccess = resolveFileAccess(context, uri);
        String name = extractFileName(uri);
        return open(name, fileAccess, settings);
    }

    private static Registry open(String name, FileAccess fileAccess, RegistrySettings settings) throws IOException {
        // 关系重建已在构造器内完成，这里直接返回
        return new Registry(name, fileAccess, settings);
    }

    private static FileAccess resolveFileAccess(Context context, Uri uri) {
        String scheme = uri.getScheme();
        if ("file".equals(scheme)) {
            return new LocalFileAccess(new File(uri.getPath()));
        } else {
            return new ContentFileAccess(context, uri);
        }
    }

    private static String extractFileName(Uri uri) {
        String path = uri.getPath();
        int lastSlash = path.lastIndexOf('/');
        String name = lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
        if (name.endsWith(".regbin")) {
            name = name.substring(0, name.length() - 7);
        }
        return name;
    }

    public static class RegistryBuilder {

        private final Context context;
        private final Uri uri;
        private RegistrySettings settings;

        RegistryBuilder(Context context, Uri uri) {
            this.context = context;
            this.uri = uri;
            this.settings = RegistrySettings.defaults();
        }

        public RegistrySettings settings() {
            return settings;
        }

        public Registry build() {
            FileAccess fa = resolveFileAccess(context, uri);
            String name = extractFileName(uri);
            return new Registry(name, fa, settings);
        }
    }

    Registry(String name, FileAccess fileAccess, RegistrySettings settings) {
        this.registryName = name;
        this.fileAccess = fileAccess;
        this.settings = settings;
        // P2-7: 加密尚未实现，必须 fail-fast，避免调用方误以为数据已被加密
        if (settings.getEncryptionKey() != null) {
            throw new UnsupportedOperationException(
                "Registry encryption is not implemented; remove RegistrySettings.setEncryptionKey()");
        }
        this.memtable = new ConcurrentHashMap<>();
        this.redoNewValues = new HashMap<>();
        this.closed = false;

        String regbinPath = name + ".regbin";
        this.fileBackend = FileBackend.open(regbinPath, fileAccess);
        this.idManager = fileBackend.getIdManager();

        // P2-7: 把原先从未被读取的配置接线到 FileBackend
        this.fileBackend.setCompressThreshold(settings.getCompressThreshold());
        this.fileBackend.setAutoCompact(settings.isAutoCompact());
        this.fileBackend.setCompactThreshold(settings.getCompactThreshold());

        // P2-1: redo log。先回放，再由 rebuildRelations 统一从内存关系段重建关系表。
        if (settings.isRedoLogEnabled()) {
            this.redoLog = RedoLog.open(regbinPath, fileAccess);
            this.fileBackend.setCheckpointListener(seq -> {
                try {
                    redoLog.clearUpTo(seq);
                } catch (IOException e) {
                    logError("Failed to checkpoint redo log: " + e.getMessage(), e);
                }
            });
            replayRedoLog();
        }

        WALBackend wal = WALBackend.open(regbinPath, fileAccess, settings.getWalMaxEntries());
        this.undoManager = new UndoManager(wal, settings.getMaxUndoDepth(), settings.isUndoEnabled());

        this.relationManager = new RelationManager();
        this.cycleDetector = new CycleDetector(relationManager);
        this.propagator = new Propagator(relationManager, this::propagationCallback);
        this.txManager = new TransactionManager();

        // P2-9: 主文件损坏但 .bak 可用时已自动恢复，记录以便调用方告警
        if (fileBackend.isRecoveredFromBackup()) {
            logWarning("Registry '" + name + "' was recovered from " + regbinPath
                + ".bak; damaged file quarantined as .corrupt");
        }

        // 先重建关系再从内存表落盘：定时刷盘/退出钩子必须放在这之后，
        // 否则首轮 flush 会在关系表为空时把关系段覆盖为空。
        rebuildRelations();

        // P1-1: 启动定时刷盘
        startPeriodicFlush();

        // P1-1: 注册 ShutdownHook 兜底保存
        registerShutdownHook();
    }

    /**
     * P1-1: 启动定时刷盘任务
     */
    private void startPeriodicFlush() {
        long interval = settings.getFlushIntervalMs();
        if (interval <= 0) return;
        try {
            flushFuture = FLUSH_SCHEDULER.scheduleAtFixedRate(() -> {
                try {
                    if (!closed && isDirty()) {
                        save();
                    }
                } catch (Throwable t) {
                    logError("Periodic flush failed: " + t.getMessage(), t);
                }
            }, interval, interval, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // 调度器已关闭（例如测试环境反复创建 Registry），退化为仅显式 save
            logWarning("Periodic flush disabled: " + e.getMessage());
        }
    }

    /**
     * P1-1: 注册 ShutdownHook 兜底保存
     */
    private void registerShutdownHook() {
        shutdownHook = new Thread(() -> {
            try {
                if (!closed && isDirty()) {
                    save();
                }
            } catch (Throwable t) {
                logError("ShutdownHook save failed: " + t.getMessage(), t);
            }
            // 注意：调度器/执行器是全局共享的，JVM 退出时由守护线程自然结束，不能在这里 shutdown
        }, "Registry-ShutdownHook");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    /**
     * P1-1: 注销 ShutdownHook（close 时调用）
     */
    private void unregisterShutdownHook() {
        if (shutdownHook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException e) {
                // JVM 正在关闭，无法移除，忽略
            }
            shutdownHook = null;
        }
    }

    // ------------------------------------------------------------------ locking

    private void readOp(Runnable action) {
        readLock.lock();
        try {
            action.run();
        } finally {
            readLock.unlock();
        }
    }

    private <T> T readValue(Supplier<T> action) {
        readLock.lock();
        try {
            return action.get();
        } finally {
            readLock.unlock();
        }
    }

    private void writeOp(Runnable action) {
        writeLock.lock();
        try {
            action.run();
        } finally {
            writeLock.unlock();
        }
    }

    private <T> T writeValue(Supplier<T> action) {
        writeLock.lock();
        try {
            return action.get();
        } finally {
            writeLock.unlock();
        }
    }

    // ------------------------------------------------------------------ data API

    public Object get(String key) {
        return readValue(() -> {
            checkClosed();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Key must not be empty");
            }
            Object cached = memtable.get(key);
            if (cached != null) {
                return cached;
            }
            IndexTable.IndexEntry entry;
            try {
                entry = indexTable().findByName(key);
            } catch (KeyNotFoundException e) {
                return null;
            }
            byte[] data = fileBackend.getValueData(entry);
            Object value;
            try {
                value = Serializer.deserialize(data);
            } catch (Exception e) {
                throw new RuntimeException(
                    "Failed to deserialize value for key '" + key + "': " + e.getMessage(), e);
            }
            memtable.put(key, value);
            return value;
        });
    }

    public void set(String key, Object value) {
        writeOp(() -> {
            checkClosed();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Key must not be empty");
            }
            if (key.contains("..")) {
                throw new IllegalArgumentException(
                    "Key must not contain consecutive dots: " + key);
            }
            if (key.startsWith(".") || key.endsWith(".")) {
                throw new IllegalArgumentException(
                    "Key must not start or end with a dot: " + key);
            }
            if (value == null) {
                throw new IllegalArgumentException("Value must not be null");
            }
            if (isRefTarget(key)) {
                throw new InvalidOperationException(
                    "Cannot directly set a ref target: " + key, key, "set");
            }

            int typeId = Serializer.getTypeId(value);
            if (typeId == Serializer.NULL) {
                throw new InvalidTypeError(
                    "Unsupported value type for key '" + key + "': " + value.getClass().getName(),
                    key, "set");
            }

            byte[] serialized;
            try {
                serialized = Serializer.serialize(value);
            } catch (Exception e) {
                throw new InvalidTypeError(
                    "Failed to serialize value for key '" + key + "': " + e.getMessage(),
                    key, "set");
            }

            // P2-1: 先持久化 redo 意图，再改内存；失败时不会留下「已写内存但不可恢复」的状态
            appendRedoUpsert(key, typeId, serialized);

            undoManager.newTxId();
            IndexTable.IndexEntry existing;
            try {
                existing = indexTable().findByName(key);
            } catch (KeyNotFoundException e) {
                existing = null;
            }

            if (existing != null) {
                byte[] oldData = fileBackend.getValueData(existing);
                undoManager.recordSet(existing.getId(), key, existing.getTypeId(), oldData);
                fileBackend.updateEntryData(key, typeId, serialized);
            } else {
                long id = fileBackend.addEntry(key, typeId, serialized);
                undoManager.recordAdd(id, key);
            }

            memtable.put(key, value);
            bumpVersionLocked(key);
            afterDataMutation();
        });
    }

    public void delete(String key) {
        writeOp(() -> {
            checkClosed();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Key must not be empty");
            }
            IndexTable.IndexEntry entry;
            try {
                entry = indexTable().findByName(key);
            } catch (KeyNotFoundException e) {
                return;
            }

            appendRedoDelete(key);

            undoManager.newTxId();
            byte[] oldData = fileBackend.getValueData(entry);
            undoManager.recordDelete(entry.getId(), key, entry.getTypeId(), oldData);

            memtable.remove(key);
            fileBackend.deleteEntry(key);
            // 级联删除该 key 作为 source/target 的所有关系
            relationManager.removeAllFor(key);
            bumpVersionLocked(key);
            afterRelationMutation();
        });
    }

    public boolean exists(String key) {
        return readValue(() -> {
            checkClosed();
            try {
                indexTable().findByName(key);
                return true;
            } catch (KeyNotFoundException e) {
                return false;
            }
        });
    }

    public List<String> list() {
        return readValue(() -> {
            checkClosed();
            return indexTable().listNames();
        });
    }

    public List<String> getChildren(String parentKey) {
        return readValue(() -> {
            checkClosed();
            return indexTable().listChildren(parentKey);
        });
    }

    public boolean hasChildren(String parentKey) {
        return readValue(() -> {
            checkClosed();
            return indexTable().hasChildren(parentKey);
        });
    }

    public String getString(String key) {
        Object val = get(key);
        return val instanceof String ? (String) val : val != null ? val.toString() : "";
    }

    public int getInt(String key) {
        Object val = get(key);
        if (val instanceof Number) return ((Number) val).intValue();
        if (val instanceof String) return Integer.parseInt((String) val);
        return 0;
    }

    public float getFloat(String key) {
        Object val = get(key);
        if (val instanceof Number) return ((Number) val).floatValue();
        if (val instanceof String) return Float.parseFloat((String) val);
        return 0f;
    }

    public boolean getBoolean(String key) {
        Object val = get(key);
        if (val instanceof Boolean) return (Boolean) val;
        if (val instanceof String) return Boolean.parseBoolean((String) val);
        return false;
    }

    public byte[] getBytes(String key) {
        Object val = get(key);
        return val instanceof byte[] ? (byte[]) val : null;
    }

    public List<?> getList(String key) {
        Object val = get(key);
        return val instanceof List ? (List<?>) val : null;
    }

    public Map<?, ?> getMap(String key) {
        Object val = get(key);
        return val instanceof Map ? (Map<?, ?>) val : null;
    }

    public Set<?> getSet(String key) {
        Object val = get(key);
        return val instanceof Set ? (Set<?>) val : null;
    }

    public void setString(String key, String value) {
        writeOp(() -> {
            if (value == null) throw new IllegalArgumentException("Value must not be null");
            assertTypeOrNew(key, Serializer.STRING);
            set(key, value);
        });
    }

    public void setInt(String key, int value) {
        writeOp(() -> {
            assertTypeOrNew(key, Serializer.INT);
            set(key, value);
        });
    }

    public void setLong(String key, long value) {
        writeOp(() -> {
            assertTypeOrNew(key, Serializer.INT);
            set(key, value);
        });
    }

    public void setFloat(String key, float value) {
        writeOp(() -> {
            assertTypeOrNew(key, Serializer.FLOAT);
            set(key, value);
        });
    }

    public void setDouble(String key, double value) {
        writeOp(() -> {
            assertTypeOrNew(key, Serializer.FLOAT);
            set(key, value);
        });
    }

    public void setBoolean(String key, boolean value) {
        writeOp(() -> {
            assertTypeOrNew(key, Serializer.BOOL);
            set(key, value);
        });
    }

    public void setBytes(String key, byte[] value) {
        writeOp(() -> {
            if (value == null) throw new IllegalArgumentException("Value must not be null");
            assertTypeOrNew(key, Serializer.BYTES);
            set(key, value);
        });
    }

    public void setList(String key, List<?> value) {
        writeOp(() -> {
            if (value == null) throw new IllegalArgumentException("Value must not be null");
            assertTypeOrNew(key, Serializer.LIST);
            set(key, value);
        });
    }

    public void setMap(String key, Map<?, ?> value) {
        writeOp(() -> {
            if (value == null) throw new IllegalArgumentException("Value must not be null");
            assertTypeOrNew(key, Serializer.DICT);
            set(key, value);
        });
    }

    public void setSet(String key, Set<?> value) {
        writeOp(() -> {
            if (value == null) throw new IllegalArgumentException("Value must not be null");
            assertTypeOrNew(key, Serializer.SET);
            set(key, value);
        });
    }

    public void retype(String key, int newTypeId) {
        retype(key, newTypeId, getDefaultForType(newTypeId));
    }

    public void retype(String key, int newTypeId, Object defaultValue) {
        writeOp(() -> retypeInternal(key, newTypeId, defaultValue));
    }

    private void retypeInternal(String key, int newTypeId, Object defaultValue) {
        checkClosed();
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be empty");
        }
        IndexTable.IndexEntry existing;
        try {
            existing = indexTable().findByName(key);
        } catch (KeyNotFoundException e) {
            throw new KeyNotFoundException("Cannot retype: key not found: " + key, key, "retype");
        }

        if (existing.getTypeId() == newTypeId) {
            return;
        }

        if (defaultValue != null) {
            int actualType = Serializer.getTypeId(defaultValue);
            if (actualType != newTypeId) {
                throw new IllegalArgumentException(
                    "Default value type mismatch: expected " + Serializer.getTypeName(newTypeId)
                    + " but got " + Serializer.getTypeName(actualType));
            }
        }

        // P2-1: retype 的最终状态等价于「删除 + 以新类型写回」
        if (defaultValue == null) {
            appendRedoDelete(key);
        } else {
            try {
                appendRedoUpsert(key, newTypeId, Serializer.serialize(defaultValue));
            } catch (Exception e) {
                throw new InvalidTypeError(
                    "Failed to serialize default value for key '" + key + "': " + e.getMessage(),
                    key, "retype");
            }
        }

        undoManager.newTxId();
        byte[] oldData = fileBackend.getValueData(existing);
        undoManager.recordSet(existing.getId(), key, existing.getTypeId(), oldData);

        memtable.remove(key);
        fileBackend.deleteEntry(key);

        if (defaultValue == null) {
            bumpVersionLocked(key);
            afterDataMutation();
            return;
        }

        byte[] serialized = Serializer.serialize(defaultValue);
        long id = fileBackend.addEntry(key, newTypeId, serialized);
        undoManager.recordAdd(id, key);
        memtable.put(key, defaultValue);
        bumpVersionLocked(key);
        afterDataMutation();
    }

    private void assertTypeOrNew(String key, int expectedType) {
        IndexTable.IndexEntry existing;
        try {
            existing = indexTable().findByName(key);
        } catch (KeyNotFoundException e) {
            return;
        }
        if (existing.getTypeId() != expectedType) {
            throw new TypeMismatchException(
                "Type mismatch for key '" + key + "': expected "
                + Serializer.getTypeName(expectedType) + " but got "
                + Serializer.getTypeName(existing.getTypeId()),
                key, "set", Serializer.getTypeName(expectedType),
                Serializer.getTypeName(existing.getTypeId()));
        }
    }

    private static Object getDefaultForType(int typeId) {
        switch (typeId) {
            case Serializer.BOOL: return false;
            case Serializer.INT: return 0L;
            case Serializer.FLOAT: return 0.0d;
            case Serializer.STRING: return "";
            case Serializer.BYTES: return new byte[0];
            case Serializer.LIST: return new ArrayList<>();
            case Serializer.DICT: return new HashMap<>();
            case Serializer.SET: return new LinkedHashSet<>();
            case Serializer.NULL: return null;
            default:
                throw new IllegalArgumentException("Unknown type ID: " + typeId);
        }
    }

    public long add(String className, String name, Object value) {
        String key = className + "." + name;
        set(key, value);
        return readValue(() -> {
            IndexTable.IndexEntry entry;
            try {
                entry = indexTable().findByName(key);
                return entry.getId();
            } catch (KeyNotFoundException e) {
                return -1L;
            }
        });
    }

    public void create(String className) {
        String key = className + ".__class__";
        if (!exists(key)) {
            set(key, className);
            delete(key);
        }
    }

    public Object get_by_id(long id) {
        return readValue(() -> {
            checkClosed();
            try {
                IndexTable.IndexEntry entry = indexTable().findById(id);
                byte[] data = fileBackend.getValueData(entry);
                return Serializer.deserialize(data);
            } catch (IdNotFoundException e) {
                return null;
            }
        });
    }

    public boolean exists_by_id(long id, String className) {
        return readValue(() -> {
            checkClosed();
            try {
                indexTable().findById(id);
                return true;
            } catch (IdNotFoundException e) {
                return false;
            }
        });
    }

    public void delete_by_id(long id, String className) {
        writeOp(() -> {
            checkClosed();
            try {
                IndexTable.IndexEntry entry = indexTable().findById(id);
                delete(entry.getName());
            } catch (IdNotFoundException e) {
                // ignore
            }
        });
    }

    // -------------------------------------------------------------- relations API

    public void link(String sourceKey, String targetKey) {
        writeOp(() -> {
            checkClosed();
            ensureExists(sourceKey);
            ensureExists(targetKey);
            cycleDetector.checkAddRef(sourceKey, targetKey);

            undoManager.newTxId();
            byte[] targetBytes = targetKey.getBytes(StandardCharsets.UTF_8);
            undoManager.recordLink(0, sourceKey, Serializer.REF, targetBytes);

            relationManager.addRef(sourceKey, targetKey);
            afterRelationMutation();
        });
    }

    public void associate(String sourceKey, String targetKey) {
        writeOp(() -> {
            checkClosed();
            ensureExists(sourceKey);
            ensureExists(targetKey);
            cycleDetector.checkAddOneway(sourceKey, targetKey);

            undoManager.newTxId();
            byte[] targetBytes = targetKey.getBytes(StandardCharsets.UTF_8);
            undoManager.recordAssociate(0, sourceKey, Serializer.ASSOC_ONEWAY, targetBytes);

            relationManager.addOneway(sourceKey, targetKey);
            afterRelationMutation();
        });
    }

    public void mutual(String key1, String key2) {
        writeOp(() -> {
            checkClosed();
            ensureExists(key1);
            ensureExists(key2);
            cycleDetector.checkAddMutual(key1, key2);

            undoManager.newTxId();
            byte[] key2Bytes = key2.getBytes(StandardCharsets.UTF_8);
            undoManager.recordAssociate(0, key1, Serializer.ASSOC_MUTUAL, key2Bytes);

            relationManager.addMutual(key1, key2);
            afterRelationMutation();
        });
    }

    public void dissociate(String key) {
        writeOp(() -> {
            checkClosed();
            byte[] relSnapshot = captureRelationsSnapshot(key);

            undoManager.newTxId();
            undoManager.recordDissociate(0, key, 0, relSnapshot);

            relationManager.removeAllFor(key);
            afterRelationMutation();
        });
    }

    public void dissociateRef(String source) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeRef(source);
            afterRelationMutation();
        });
    }

    public void dissociateRef(String source, String target) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeRef(source, target);
            afterRelationMutation();
        });
    }

    public void dissociateOneway(String source) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeOneway(source);
            afterRelationMutation();
        });
    }

    public void dissociateOneway(String source, String target) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeOneway(source, target);
            afterRelationMutation();
        });
    }

    public void dissociateMutual(String key1, String key2) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeMutual(key1, key2);
            afterRelationMutation();
        });
    }

    /**
     * 返回可变的关系表。
     * <p>P2-2: 该方法返回的是内部对象，调用方直接读写时不受 Registry 读写锁保护；
     * 需要并发安全时请通过 Registry 的 link/associate/dissociate 方法操作。
     */
    public RelationManager getRelations() {
        return relationManager;
    }

    // ---------------------------------------------------------------- undo/redo

    public void undo() {
        writeOp(() -> {
            checkClosed();
            WALBackend.WALEntry entry;
            try {
                entry = undoManager.popUndo();
            } catch (NothingToUndoException e) {
                return;
            }
            applyUndoEntry(entry);
            appendRedoCurrentState(entry.getOldName());
            afterRelationMutation();
        });
    }

    public void redo() {
        writeOp(() -> {
            checkClosed();
            WALBackend.WALEntry entry;
            try {
                entry = undoManager.popRedo();
            } catch (NothingToRedoException e) {
                return;
            }
            applyRedoEntry(entry);
            appendRedoCurrentState(entry.getOldName());
            afterRelationMutation();
        });
    }

    public int getUndoCount() {
        return readValue(undoManager::getUndoCount);
    }

    public int getRedoCount() {
        return readValue(undoManager::getRedoCount);
    }

    private void applyUndoEntry(WALBackend.WALEntry entry) {
        switch (entry.getOpType()) {
            case WALBackend.OP_SET: {
                String name = entry.getOldName();
                try {
                    IndexTable.IndexEntry ie = indexTable().findByName(name);
                    byte[] currentData = fileBackend.getValueData(ie);
                    redoNewValues.put(entry.getTargetId(), currentData);
                } catch (KeyNotFoundException e) {
                    // entry may not exist
                }
                fileBackend.updateEntryData(name, entry.getOldType(), entry.getOldValue());
                Object restored = Serializer.deserialize(entry.getOldValue());
                memtable.put(name, restored);
                bumpVersionLocked(name);
                break;
            }
            case WALBackend.OP_DELETE: {
                String name = entry.getOldName();
                fileBackend.addEntry(name, entry.getOldType(), entry.getOldValue());
                Object restored = Serializer.deserialize(entry.getOldValue());
                memtable.put(name, restored);
                bumpVersionLocked(name);
                break;
            }
            case WALBackend.OP_ADD: {
                String name = entry.getOldName();
                try {
                    IndexTable.IndexEntry ie = indexTable().findByName(name);
                    byte[] currentData = fileBackend.getValueData(ie);
                    redoNewValues.put(entry.getTargetId(), currentData);
                } catch (KeyNotFoundException e) {
                    // entry may not exist
                }
                fileBackend.deleteEntry(name);
                memtable.remove(name);
                bumpVersionLocked(name);
                break;
            }
            case WALBackend.OP_LINK: {
                String source = entry.getOldName();
                String target = new String(entry.getOldValue(), StandardCharsets.UTF_8);
                try {
                    relationManager.addRef(source, target);
                } catch (RelationConflictException e) {
                    // skip during undo restore
                }
                break;
            }
            case WALBackend.OP_ASSOCIATE: {
                String source = entry.getOldName();
                String target = new String(entry.getOldValue(), StandardCharsets.UTF_8);
                int relType = entry.getOldType();
                try {
                    if (relType == Serializer.ASSOC_MUTUAL) {
                        relationManager.addMutual(source, target);
                    } else {
                        relationManager.addOneway(source, target);
                    }
                } catch (RelationConflictException e) {
                    // skip during undo restore
                }
                break;
            }
            case WALBackend.OP_DISSOCIATE: {
                String key = entry.getOldName();
                byte[] relData = entry.getOldValue();
                restoreRelationsFromSnapshot(relData);
                break;
            }
            default:
                break;
        }
    }

    private void applyRedoEntry(WALBackend.WALEntry entry) {
        switch (entry.getOpType()) {
            case WALBackend.OP_SET: {
                String name = entry.getOldName();
                byte[] newData = redoNewValues.remove(entry.getTargetId());
                if (newData != null) {
                    int typeId = Serializer.getTypeId(Serializer.deserialize(newData));
                    fileBackend.updateEntryData(name, typeId, newData);
                    Object value = Serializer.deserialize(newData);
                    memtable.put(name, value);
                    bumpVersionLocked(name);
                }
                break;
            }
            case WALBackend.OP_DELETE: {
                String name = entry.getOldName();
                try {
                    indexTable().findByName(name);
                    fileBackend.deleteEntry(name);
                } catch (KeyNotFoundException e) {
                    // already deleted
                }
                memtable.remove(name);
                bumpVersionLocked(name);
                break;
            }
            case WALBackend.OP_ADD: {
                String name = entry.getOldName();
                byte[] data = redoNewValues.remove(entry.getTargetId());
                if (data != null) {
                    int typeId = Serializer.getTypeId(Serializer.deserialize(data));
                    fileBackend.addEntry(name, typeId, data);
                    Object value = Serializer.deserialize(data);
                    memtable.put(name, value);
                    bumpVersionLocked(name);
                }
                break;
            }
            case WALBackend.OP_LINK: {
                String source = entry.getOldName();
                relationManager.removeRef(source);
                break;
            }
            case WALBackend.OP_ASSOCIATE: {
                String source = entry.getOldName();
                String target = new String(entry.getOldValue(), StandardCharsets.UTF_8);
                int relType = entry.getOldType();
                if (relType == Serializer.ASSOC_MUTUAL) {
                    relationManager.removeMutual(source, target);
                } else {
                    relationManager.removeOneway(source);
                }
                break;
            }
            case WALBackend.OP_DISSOCIATE: {
                String key = entry.getOldName();
                relationManager.removeAllFor(key);
                break;
            }
            default:
                break;
        }
    }

    // --------------------------------------------------------------- transactions

    public Transaction beginTransaction() {
        return writeValue(() -> {
            checkClosed();
            final TransactionManager manager = this.txManager;
            return txManager.begin(new Transaction.TransactionCallback() {
                @Override
                public void onSet(String key, Object value, int txId) {
                    // P2-3: 缓冲模式，不再即时应用
                }

                @Override
                public void onDelete(String key, int txId) {
                    // P2-3: 缓冲模式，不再即时应用
                }

                @Override
                public void onAdd(String className, String name, Object value, int txId) {
                    // P2-3: 缓冲模式，不再即时应用
                }

                @Override
                public void onCommit(Transaction tx) {
                    applyTransaction(tx);
                }

                @Override
                public void onFinished(Transaction tx) {
                    manager.finish(tx);
                }
            }, versionCounter);
        });
    }

    /**
     * P2-3: 在写锁内完成「冲突检测 → 全量应用 → 失败回滚」。
     * <p>其他线程在整个过程中拿不到写锁，因此不会看到半提交状态。
     */
    private void applyTransaction(Transaction tx) {
        writeLock.lock();
        try {
            checkClosed();

            for (String key : tx.getTouchedKeys()) {
                if (versionOfLocked(key) > tx.getBeginVersion()) {
                    throw new TransactionConflictException(
                        "Transaction conflict: key '" + key + "' was modified by another writer",
                        key, "commit");
                }
            }

            Map<String, SavedEntry> backup = new LinkedHashMap<>();
            for (String key : tx.getTouchedKeys()) {
                backup.put(key, captureEntry(key));
            }
            Map<String, Long> versionBackup = new HashMap<>(keyVersions);
            long counterBackup = versionCounter;
            int walCount = undoManager.snapshotUndoCount();
            List<WALBackend.WALEntry> redoBackup = undoManager.snapshotRedo();
            List<RedoLog.Record> redoRecords = new ArrayList<>();

            boolean previous = applyingTransaction;
            applyingTransaction = true;
            try {
                for (Transaction.Op op : tx.getOperations()) {
                    switch (op.getType()) {
                        case Transaction.OP_SET:
                        case Transaction.OP_ADD: {
                            set(op.getKey(), op.getValue());
                            redoRecords.add(RedoLog.Record.upsert(
                                    op.getKey(),
                                    Serializer.getTypeId(op.getValue()),
                                    Serializer.serialize(op.getValue())));
                            break;
                        }
                        case Transaction.OP_DELETE: {
                            delete(op.getKey());
                            redoRecords.add(RedoLog.Record.delete(op.getKey()));
                            break;
                        }
                        default:
                            throw new IllegalStateException("Unknown transaction op: " + op.getType());
                    }
                }
            } catch (RuntimeException e) {
                // 恢复数据、版本号与 undo/redo 历史，保证事务「要么全做，要么全不做」
                for (Map.Entry<String, SavedEntry> saved : backup.entrySet()) {
                    restoreEntry(saved.getKey(), saved.getValue());
                }
                keyVersions.clear();
                keyVersions.putAll(versionBackup);
                versionCounter = counterBackup;
                undoManager.restoreUndoState(walCount, redoBackup);
                applyingTransaction = previous;
                throw e;
            }
            applyingTransaction = previous;

            appendRedoBatch(redoRecords);
            afterDataMutation();
        } finally {
            writeLock.unlock();
        }
    }

    private static final class SavedEntry {
        final boolean exists;
        final long id;
        final int typeId;
        final byte[] data;

        SavedEntry(boolean exists, long id, int typeId, byte[] data) {
            this.exists = exists;
            this.id = id;
            this.typeId = typeId;
            this.data = data;
        }
    }

    private SavedEntry captureEntry(String key) {
        try {
            IndexTable.IndexEntry entry = indexTable().findByName(key);
            return new SavedEntry(true, entry.getId(), entry.getTypeId(),
                    fileBackend.getValueData(entry));
        } catch (KeyNotFoundException e) {
            return new SavedEntry(false, 0L, 0, null);
        }
    }

    private void restoreEntry(String key, SavedEntry saved) {
        try {
            if (saved == null || !saved.exists) {
                try {
                    fileBackend.deleteEntry(key);
                } catch (KeyNotFoundException ignored) {
                }
                memtable.remove(key);
            } else {
                fileBackend.restoreEntry(saved.id, key, saved.typeId, saved.data);
                memtable.put(key, Serializer.deserialize(saved.data));
            }
        } catch (RuntimeException e) {
            logError("Failed to roll back key '" + key + "': " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ redo log

    private void replayRedoLog() {
        if (redoLog == null || redoLog.isEmpty()) {
            return;
        }
        final boolean[] changed = {false};
        redoLog.apply(new RedoLog.Applier() {
            @Override
            public void upsert(String key, int typeId, byte[] data) {
                try {
                    indexTable().findByName(key);
                    fileBackend.updateEntryData(key, typeId, data);
                } catch (KeyNotFoundException e) {
                    fileBackend.addEntry(key, typeId, data);
                }
                memtable.put(key, Serializer.deserialize(data));
                changed[0] = true;
            }

            @Override
            public void delete(String key) {
                try {
                    fileBackend.deleteEntry(key);
                    memtable.remove(key);
                    changed[0] = true;
                } catch (KeyNotFoundException ignored) {
                    // already absent
                }
            }

            @Override
            public void relations(byte[] encoded) {
                fileBackend.setRelationsData(encoded);
                replayedRelations = true;
                changed[0] = true;
            }
        });
        if (changed[0]) {
            fileBackend.markDirty();
            logWarning("Replayed " + redoLog.size() + " redo record(s) for '"
                    + registryName + "' after an unclean shutdown");
        }
    }

    private void appendRedoUpsert(String key, int typeId, byte[] data) {
        if (redoLog == null || applyingTransaction) {
            return;
        }
        try {
            redoLog.appendUpsert(key, typeId, data);
            redoLog.compactIfNeeded(settings.getRedoCompactThreshold());
        } catch (IOException e) {
            throw new RuntimeException("Failed to append redo log: " + e.getMessage(), e);
        }
    }

    private void appendRedoDelete(String key) {
        if (redoLog == null || applyingTransaction) {
            return;
        }
        try {
            redoLog.appendDelete(key);
            redoLog.compactIfNeeded(settings.getRedoCompactThreshold());
        } catch (IOException e) {
            throw new RuntimeException("Failed to append redo log: " + e.getMessage(), e);
        }
    }

    private void appendRedoRelations() {
        if (redoLog == null || applyingTransaction) {
            return;
        }
        try {
            redoLog.appendRelations(RelationCodec.encode(relationManager.getAllRelations()));
            redoLog.compactIfNeeded(settings.getRedoCompactThreshold());
        } catch (IOException e) {
            throw new RuntimeException("Failed to append redo log: " + e.getMessage(), e);
        }
    }

    private void appendRedoBatch(List<RedoLog.Record> records) {
        if (redoLog == null || records.isEmpty()) {
            return;
        }
        try {
            redoLog.appendBatch(records);
            redoLog.compactIfNeeded(settings.getRedoCompactThreshold());
        } catch (IOException e) {
            throw new RuntimeException("Failed to append redo log: " + e.getMessage(), e);
        }
    }

    /** 记录某个 key 当前的内存状态（undo/redo 后调用，保证崩溃回放的是最终值）。 */
    private void appendRedoCurrentState(String key) {
        if (key == null || key.isEmpty()) {
            appendRedoRelations();
            return;
        }
        try {
            IndexTable.IndexEntry entry = indexTable().findByName(key);
            appendRedoUpsert(key, entry.getTypeId(), fileBackend.getValueData(entry));
        } catch (KeyNotFoundException e) {
            appendRedoDelete(key);
        }
        appendRedoRelations();
    }

    // ------------------------------------------------------------------- saving

    /**
     * 同步落盘：关系段编码 + 主文件 + WAL。
     * <p>P2-10: 脏标记/序列化/写入统一由 {@link FileBackend} 负责，Registry 只负责把内存关系表
     * 同步到 FileBackend 的关系段。
     */
    public void save() {
        long seq;
        writeLock.lock();
        try {
            checkClosed();
            prepareForSave();
            seq = currentRedoSeq();
        } finally {
            writeLock.unlock();
        }
        try {
            fileBackend.save(seq);
        } catch (IOException e) {
            throw new RuntimeException("Failed to save registry: " + e.getMessage(), e);
        }
        if (undoManager.isEnabled()) {
            undoManager.saveWal();
        }
    }

    /**
     * 异步保存：把关系段同步到 FileBackend 后交给它的后台队列合并落盘。
     * <p>适用于 UI 线程上的设置写入，避免磁盘 I/O 造成主线程卡顿。
     * 进程退出前如需确保落盘，请再调用一次同步的 {@link #save()}（例如 close 时）。
     * <p>注意：异步路径只落盘主文件，WAL（undo 历史）仍由同步 {@link #save()} 写入。
     * <p>P2-4: 异步路径把 compact 放到后台线程，避免在 UI 线程做数据区重建。
     */
    public void saveAsync() {
        long seq;
        writeLock.lock();
        try {
            if (closed) {
                return;
            }
            prepareForAsyncSave();
            seq = currentRedoSeq();
        } finally {
            writeLock.unlock();
        }
        fileBackend.saveAsync(seq);
    }

    private long currentRedoSeq() {
        return redoLog == null ? -1L : redoLog.getLastSeq();
    }

    /**
     * 落盘前准备（同步路径）：按配置回收死值（必须在 Registry 锁内，避免 compact 与索引读取交叉），
     * 然后把内存关系表编码到 V3 关系段。
     */
    private void prepareForSave() {
        fileBackend.autoCompactIfNeeded();
        syncRelationsToBackend();
    }

    /** P2-4: 异步路径只排队后台 compact，不在调用线程重建数据区。 */
    private void prepareForAsyncSave() {
        if (fileBackend.shouldCompactAsync()) {
            fileBackend.compactAsync();
        }
        syncRelationsToBackend();
    }

    /** 索引由 FileBackend 持有，compact 后无需刷新缓存；这里只同步 ID 管理器引用。 */
    private void refreshAfterCompact() {
        this.idManager = fileBackend.getIdManager();
    }

    /** 当前索引（可能已被后台 compact 替换）。 */
    private IndexTable indexTable() {
        return fileBackend.getIndexTable();
    }

    private void syncRelationsToBackend() {
        fileBackend.setRelationsData(
                RelationCodec.encode(relationManager.getAllRelations()));
    }

    /** 数据区变更后：由 FileBackend 记脏，再按 flushDirtyThreshold 决定是否异步落盘。 */
    private void afterDataMutation() {
        if (applyingTransaction) {
            fileBackend.markDirty();
            return;
        }
        maybeCompactWal();
        if (shouldFlushNow()) {
            saveAsync();
        }
    }

    /** 关系表变更后：先标记脏（关系段变更本身不在 data 区），再按阈值决定是否异步落盘。 */
    private void afterRelationMutation() {
        appendRedoRelations();
        fileBackend.markDirty();
        if (applyingTransaction) {
            return;
        }
        maybeCompactWal();
        if (shouldFlushNow()) {
            saveAsync();
        }
    }

    /** P2-6: WAL 达到上限时轮转（裁剪最旧历史 + 立即落盘）。 */
    private void maybeCompactWal() {
        try {
            if (undoManager.shouldCompactWal()) {
                undoManager.compactWal();
            }
        } catch (RuntimeException e) {
            logError("WAL compact failed: " + e.getMessage(), e);
        }
    }

    private boolean shouldFlushNow() {
        int threshold = settings.getFlushDirtyThreshold();
        return threshold > 0 && fileBackend.getDirtyKeyCount() >= threshold;
    }

    public void close() {
        writeLock.lock();
        try {
            if (closed) {
                return;
            }
            unregisterShutdownHook();
            if (flushFuture != null) {
                flushFuture.cancel(false);
                flushFuture = null;
            }
            try {
                save();
            } finally {
                // P2-10: 阻止已排队的异步保存继续写盘
                fileBackend.close();
                closed = true;
            }
        } finally {
            writeLock.unlock();
        }
    }

    public void compact() {
        writeOp(() -> {
            checkClosed();
            fileBackend.compact();
            // P0-2: 刷新引用，否则会拿旧 offset 去切新 dataArea
            refreshAfterCompact();
            memtable.clear();
            afterDataMutation();
        });
    }

    public String getRegistryName() {
        return registryName;
    }

    public FileAccess getFileAccess() {
        return fileAccess;
    }

    public RegistrySettings getSettings() {
        return settings;
    }

    public boolean isDirty() {
        return fileBackend.isDirty();
    }

    /** P2-9: 本次打开是否从 {@code *.bak} 自动恢复。 */
    public boolean isRecoveredFromBackup() {
        return fileBackend.isRecoveredFromBackup();
    }

    public boolean isClosed() {
        return closed;
    }

    private void checkClosed() {
        if (closed) {
            throw new InvalidOperationException(
                "Registry '" + registryName + "' is closed", registryName);
        }
    }

    private void bumpVersionLocked(String key) {
        keyVersions.put(key, ++versionCounter);
    }

    private long versionOfLocked(String key) {
        Long version = keyVersions.get(key);
        return version == null ? 0L : version;
    }

    private boolean isRefTarget(String key) {
        for (String target : relationManager.getRefIndex().values()) {
            if (target.equals(key)) {
                return true;
            }
        }
        return false;
    }

    private void ensureExists(String key) {
        if (!exists(key)) {
            throw new KeyNotFoundException("Key not found: " + key, key, "ensureExists");
        }
    }

    private void propagationCallback(String key, Object value) {
        // no-op propagation callback; propagation handled externally via getRelations()
    }

    /**
     * 重建内存关系表。
     * <p>V3 文件以关系段为准；V1/V2 旧文件没有关系段，继续从 REF/ASSOC 类型的索引条目还原。
     * <p>V3 加载时会自动清理悬空关系（source/target 已不存在）和冲突关系，并标记脏，
     * 使清理结果在下一次落盘时持久化。
     */
    private void rebuildRelations() {
        if (fileBackend.getLoadedVersion() >= 3 || replayedRelations) {
            rebuildRelationsFromSegment();
        } else {
            rebuildRelationsFromLegacyEntries();
        }
    }

    private void rebuildRelationsFromSegment() {
        List<RelationManager.Relation> relations =
                RelationCodec.decode(fileBackend.getRelationsData(), registryName + ".regbin");
        int dropped = 0;
        for (RelationManager.Relation relation : relations) {
            String source = relation.getSource();
            String target = relation.getTarget();
            if (!keyExistsInIndex(source) || !keyExistsInIndex(target)) {
                dropped++;
                continue;
            }
            try {
                switch (relation.getRelType()) {
                    case RelationManager.REL_REF:
                        relationManager.addRef(source, target);
                        break;
                    case RelationManager.REL_ONEWAY:
                        relationManager.addOneway(source, target);
                        break;
                    case RelationManager.REL_MUTUAL:
                        relationManager.addMutual(source, target);
                        break;
                    default:
                        dropped++;
                        break;
                }
            } catch (RelationConflictException e) {
                dropped++;
            }
        }
        if (dropped > 0) {
            logWarning("Dropped " + dropped + " dangling/conflicting relation(s) in '"
                    + registryName + "' while loading");
            fileBackend.markDirty();
        }
    }

    /** android.util.Log 在纯 JVM 单测里没有实现，这里吞掉异常避免加载路径被日志拖垮。 */
    private static void logWarning(String message) {
        try {
            android.util.Log.w("Registry", message);
        } catch (RuntimeException ignored) {
            // unit test stub
        }
    }

    private static void logError(String message, Throwable t) {
        try {
            android.util.Log.e("Registry", message, t);
        } catch (RuntimeException ignored) {
            // unit test stub
        }
    }

    private void rebuildRelationsFromLegacyEntries() {
        for (IndexTable.IndexEntry entry : indexTable().getEntries()) {
            int typeId = entry.getTypeId();
            byte[] data = fileBackend.getValueData(entry);
            String target = new String(data, StandardCharsets.UTF_8);
            try {
                switch (typeId) {
                    case Serializer.REF:
                        relationManager.addRef(entry.getName(), target);
                        break;
                    case Serializer.ASSOC_ONEWAY:
                        relationManager.addOneway(entry.getName(), target);
                        break;
                    case Serializer.ASSOC_MUTUAL:
                        relationManager.addMutual(entry.getName(), target);
                        break;
                    default:
                        break;
                }
            } catch (RelationConflictException e) {
                // skip conflicting relation during load
            }
        }
    }

    private boolean keyExistsInIndex(String key) {
        try {
            indexTable().findByName(key);
            return true;
        } catch (KeyNotFoundException e) {
            return false;
        }
    }

    private byte[] captureRelationsSnapshot(String key) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        String refTarget = relationManager.getRefTarget(key);
        if (refTarget != null) {
            writeRelationToSnapshot(baos, WALBackend.OP_LINK, key, refTarget);
        }
        for (Map.Entry<String, String> e : relationManager.getRefIndex().entrySet()) {
            if (e.getValue().equals(key) && !e.getKey().equals(key)) {
                writeRelationToSnapshot(baos, WALBackend.OP_LINK, e.getKey(), key);
            }
        }

        Map<String, String> onewayIndex = relationManager.getOnewayIndex();
        String onewayTarget = onewayIndex.get(key);
        if (onewayTarget != null) {
            writeRelationToSnapshot(baos, WALBackend.OP_ASSOCIATE, key, onewayTarget);
        }
        for (Map.Entry<String, String> e : onewayIndex.entrySet()) {
            if (e.getValue().equals(key) && !e.getKey().equals(key)) {
                writeRelationToSnapshot(baos, WALBackend.OP_ASSOCIATE, e.getKey(), key);
            }
        }

        Set<String> mutualPartners = relationManager.getMutualPartners(key);
        for (String partner : mutualPartners) {
            if (key.compareTo(partner) < 0) {
                writeRelationToSnapshot(baos, WALBackend.OP_DISSOCIATE, key, partner);
            }
        }

        return baos.toByteArray();
    }

    private void writeRelationToSnapshot(ByteArrayOutputStream baos, int opType,
                                         String source, String target) {
        byte[] srcBytes = source.getBytes(StandardCharsets.UTF_8);
        byte[] tgtBytes = target.getBytes(StandardCharsets.UTF_8);
        baos.write(opType);
        baos.write((srcBytes.length >> 8) & 0xFF);
        baos.write(srcBytes.length & 0xFF);
        baos.write(srcBytes, 0, srcBytes.length);
        baos.write((tgtBytes.length >> 8) & 0xFF);
        baos.write(tgtBytes.length & 0xFF);
        baos.write(tgtBytes, 0, tgtBytes.length);
    }

    private void restoreRelationsFromSnapshot(byte[] data) {
        if (data == null || data.length == 0) {
            return;
        }
        int offset = 0;
        while (offset < data.length) {
            int opType = data[offset] & 0xFF;
            offset++;
            if (offset + 2 > data.length) break;
            int srcLen = ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
            offset += 2;
            if (offset + srcLen > data.length) break;
            String source = new String(data, offset, srcLen, StandardCharsets.UTF_8);
            offset += srcLen;
            if (offset + 2 > data.length) break;
            int tgtLen = ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
            offset += 2;
            if (offset + tgtLen > data.length) break;
            String target = new String(data, offset, tgtLen, StandardCharsets.UTF_8);
            offset += tgtLen;

            try {
                switch (opType) {
                    case WALBackend.OP_LINK:
                        relationManager.addRef(source, target);
                        break;
                    case WALBackend.OP_ASSOCIATE:
                        relationManager.addOneway(source, target);
                        break;
                    case WALBackend.OP_DISSOCIATE:
                        relationManager.addMutual(source, target);
                        break;
                    default:
                        break;
                }
            } catch (RelationConflictException e) {
                // skip conflicting relation during restore
            }
        }
    }
}
