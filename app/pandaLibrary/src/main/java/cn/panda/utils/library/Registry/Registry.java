package cn.panda.utils.library.Registry;

import android.content.Context;
import android.net.Uri;
import cn.panda.utils.library.Registry.exceptions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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
    /** 与 {@link #redoNewValues} 配对：redo 的新值类型，避免 P3-1 类型按内容猜测。 */
    private final Map<Long, Integer> redoNewTypes;
    /** volatile：定时刷盘/关闭钩子在其他线程读取，需保证可见性。 */
    private volatile boolean closed;

    /** Phase 3A: 本次打开是否由 V1/V2 升级而来；0 表示原生就是最新格式。 */
    private int migratedFromVersion = 0;
    private MigrationReport migrationReport;

    /** P3-2: 可选 Schema 校验；null 表示没有规则表。允许运行期替换。 */
    private volatile SchemaRegistry schemaRegistry;
    private volatile SchemaRegistry.Mode schemaMode;
    /** P3-2: LENIENT 模式最近一次写入产生的违规；其他模式保持为空。 */
    private volatile List<SchemaRegistry.Violation> lastSchemaViolations = Collections.emptyList();

    /** P3-4: TTL 元数据 + 后台过期调度；构造后立即存在，调度在关系重建完成后启动。 */
    private final TtlManager ttlManager;

    /** P3-6: 进程内指标（读/写/compact/大小），热路径只做原子自增。 */
    private final RegistryMetrics metrics = new RegistryMetrics();
    /** P3-6: 读写作用域深度，用于只统计最外层操作，避免嵌套调用重复计数。 */
    private final ThreadLocal<int[]> readDepth = ThreadLocal.withInitial(() -> new int[1]);
    private final ThreadLocal<int[]> writeDepth = ThreadLocal.withInitial(() -> new int[1]);

    /** P3-3: 变更监听注册表；copy-on-write，写锁内只做无锁快照读取。 */
    private final List<ListenerRegistration> changeListeners = new CopyOnWriteArrayList<>();
    /** P3-3: 事件序号，写锁内递增，单实例内单调。 */
    private long eventSeq;
    /** P3-3: 当前事务提交的 txId；0 表示普通写入。 */
    private int currentEventTxId;
    /**
     * P3-3: 线程内事件收集器。写入作用域嵌套时只在最外层释放写锁后投递，
     * 保证监听器不会在持锁状态下被调用。
     */
    private static final ThreadLocal<EventContext> EVENT_CONTEXT = new ThreadLocal<>();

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
        this.redoNewTypes = new HashMap<>();
        this.closed = false;
        this.schemaRegistry = settings.getSchemaRegistry();
        this.schemaMode = settings.getSchemaMode() != null
                ? settings.getSchemaMode() : SchemaRegistry.Mode.OFF;

        String regbinPath = name + ".regbin";
        this.fileBackend = FileBackend.open(regbinPath, fileAccess);
        this.idManager = fileBackend.getIdManager();
        this.ttlManager = new TtlManager(this::purgeExpiredTtl, fileBackend.getTtlMetadata());

        // P3-6: 同步与后台 compact 都通过这个回调计入指标
        this.fileBackend.setCompactListener(
                (durationNanos, background) -> metrics.recordCompact(durationNanos));

        // P2-7: 把原先从未被读取的配置接线到 FileBackend
        this.fileBackend.setCompressThreshold(settings.getCompressThreshold());
        this.fileBackend.setAutoCompact(settings.isAutoCompact());
        this.fileBackend.setCompactThreshold(settings.getCompactThreshold());

        // Phase 3A: V1/V2 只作为迁移输入；必须在打开 redo/WAL 之前完成升级。
        // 旧格式时代的 redo/wal 引用旧索引布局，先重写主文件再回放会让旧关系条目复活。
        int loadedVersion = fileBackend.getLoadedVersion();
        if (loadedVersion > 0 && loadedVersion < FileBackend.VERSION) {
            if (!settings.isUpgradeLegacyOnOpen()) {
                throw new VersionMismatchException(
                        "Registry '" + name + "' is stored in legacy format V" + loadedVersion
                                + "; set RegistrySettings.setUpgradeLegacyOnOpen(true) to migrate it to V"
                                + FileBackend.VERSION,
                        regbinPath, String.valueOf(FileBackend.VERSION),
                        String.valueOf(loadedVersion), "open");
            }
            this.migrationReport = LegacyFormatMigrator.upgrade(
                    fileBackend, fileAccess, regbinPath, loadedVersion, settings.isKeepLegacyBackup());
            this.migratedFromVersion = loadedVersion;
            logWarning("Upgraded legacy registry '" + name + "' from V" + loadedVersion
                    + " to V" + FileBackend.VERSION + ": " + migrationReport);
        }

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

        // P3-4: 关系/索引就绪后再启动 TTL 调度；打开时已过期的 key 会在首个任务里立即清理。
        if (settings.isTtlCleanupEnabled()) {
            ttlManager.start();
        }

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
        int[] depth = readDepth.get();
        boolean outer = depth[0]++ == 0;
        long start = outer ? System.nanoTime() : 0L;
        readLock.lock();
        try {
            action.run();
        } finally {
            readLock.unlock();
            long elapsed = outer ? System.nanoTime() - start : 0L;
            if (--depth[0] == 0) {
                readDepth.remove();
            }
            if (outer) {
                metrics.recordRead(elapsed);
            }
        }
    }

    private <T> T readValue(Supplier<T> action) {
        int[] depth = readDepth.get();
        boolean outer = depth[0]++ == 0;
        long start = outer ? System.nanoTime() : 0L;
        readLock.lock();
        try {
            return action.get();
        } finally {
            readLock.unlock();
            long elapsed = outer ? System.nanoTime() - start : 0L;
            if (--depth[0] == 0) {
                readDepth.remove();
            }
            if (outer) {
                metrics.recordRead(elapsed);
            }
        }
    }

    /**
     * P3-3: 写操作统一入口，负责「持写锁执行 + 锁外投递事件」。
     *
     * <p>嵌套写操作（例如 retype 内部调用 set）共享同一个事件批次，
     * 只有最外层释放写锁后才回调监听器；任何一步抛异常则整批丢弃，
     * 避免监听器看到未提交/已回滚的中间状态。
     *
     * <p>P3-6: 只有最外层且成功的写操作才计入 writeCount 与耗时。
     */
    private void writeOp(Runnable action) {
        beginEventScope();
        int[] depth = writeDepth.get();
        boolean outer = depth[0]++ == 0;
        long start = outer ? System.nanoTime() : 0L;
        Throwable failure = null;
        writeLock.lock();
        long elapsed = 0L;
        try {
            action.run();
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            writeLock.unlock();
            if (outer) {
                elapsed = System.nanoTime() - start;
            }
            List<RegistryEvent> batch = endEventScope();
            if (--depth[0] == 0) {
                writeDepth.remove();
            }
            if (failure == null && batch != null && !batch.isEmpty()) {
                dispatchEvents(batch);
            }
            if (outer && failure == null) {
                metrics.recordWrite(elapsed);
            }
        }
    }

    private <T> T writeValue(Supplier<T> action) {
        int[] depth = writeDepth.get();
        boolean outer = depth[0]++ == 0;
        long start = outer ? System.nanoTime() : 0L;
        writeLock.lock();
        boolean success = false;
        try {
            T value = action.get();
            success = true;
            return value;
        } finally {
            writeLock.unlock();
            long elapsed = outer ? System.nanoTime() - start : 0L;
            if (--depth[0] == 0) {
                writeDepth.remove();
            }
            if (outer && success) {
                metrics.recordWrite(elapsed);
            }
        }
    }

    // ------------------------------------------------------------------- events

    private void beginEventScope() {
        EventContext context = EVENT_CONTEXT.get();
        if (context == null) {
            context = new EventContext();
            EVENT_CONTEXT.set(context);
        }
        context.depth++;
    }

    /** @return 仅在最外层返回本批次事件；嵌套作用域返回 {@code null}。 */
    private List<RegistryEvent> endEventScope() {
        EventContext context = EVENT_CONTEXT.get();
        if (context == null) {
            return null;
        }
        if (--context.depth > 0) {
            return null;
        }
        EVENT_CONTEXT.remove();
        return context.events;
    }

    /** 必须在写锁内调用；真正投递发生在 {@link #writeOp} 释放写锁之后。 */
    private void emitEvent(RegistryEvent.Type type, String key, Object oldValue, Object newValue) {
        EventContext context = EVENT_CONTEXT.get();
        if (context != null && context.suppression > 0) {
            return;
        }
        RegistryEvent event = new RegistryEvent(type, key, oldValue, newValue,
                ++eventSeq, currentEventTxId, System.currentTimeMillis());
        if (context == null) {
            // 理论上不会发生：所有写入口都经过 writeOp。直接投递以不丢事件。
            dispatchEvents(Collections.singletonList(event));
            return;
        }
        context.events.add(event);
    }

    /** 内部维护操作使用：执行期间不产生用户可见事件（嵌套在外层写入里也安全）。 */
    private void runWithoutEvents(Runnable action) {
        boolean ownScope = EVENT_CONTEXT.get() == null;
        if (ownScope) {
            beginEventScope();
        }
        EventContext context = EVENT_CONTEXT.get();
        context.suppression++;
        try {
            action.run();
        } finally {
            context.suppression--;
            if (ownScope) {
                endEventScope();
            }
        }
    }

    private void dispatchEvents(List<RegistryEvent> events) {
        List<ListenerRegistration> snapshot = changeListeners;
        if (snapshot.isEmpty() || events.isEmpty()) {
            return;
        }
        for (ListenerRegistration registration : snapshot) {
            List<RegistryEvent> matched = events;
            if (registration.prefix != null) {
                matched = new ArrayList<>(events.size());
                for (RegistryEvent event : events) {
                    if (event.getKey() != null && event.getKey().startsWith(registration.prefix)) {
                        matched.add(event);
                    }
                }
                if (matched.isEmpty()) {
                    continue;
                }
            }
            try {
                registration.listener.onBatch(Collections.unmodifiableList(matched));
            } catch (Throwable t) {
                logError("ChangeListener failed (prefix=" + registration.prefix + "): "
                        + t.getMessage(), t);
            }
        }
    }

    private static Object deserializeQuietly(int typeId, byte[] data) {
        try {
            return Serializer.deserialize(typeId, data);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class EventContext {
        final List<RegistryEvent> events = new ArrayList<>();
        int depth;
        int suppression;
    }

    private static final class ListenerRegistration {
        final String prefix;
        final ChangeListener listener;

        ListenerRegistration(String prefix, ChangeListener listener) {
            this.prefix = prefix;
            this.listener = listener;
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
                metrics.recordMemtableHit();
                return cached;
            }
            IndexTable.IndexEntry entry;
            try {
                entry = indexTable().findByName(key);
            } catch (KeyNotFoundException e) {
                metrics.recordNotFound();
                return null;
            }
            byte[] data = fileBackend.getValueData(entry);
            Object value;
            try {
                value = Serializer.deserialize(entry.getTypeId(), data);
            } catch (Exception e) {
                throw new RuntimeException(
                    "Failed to deserialize value for key '" + key + "': " + e.getMessage(), e);
            }
            metrics.recordDiskRead();
            if (value != null) {
                // ConcurrentHashMap 不接受 null：迁移后的关系 source 是 NULL 值条目，
                // 这类键每次读取都会回落到索引查找，不做缓存。
                memtable.put(key, value);
            }
            return value;
        });
    }

    public void set(String key, Object value) {
        writeOp(() -> {
            checkClosed();
            validateKey(key);
            if (value == null) {
                throw new IllegalArgumentException("Value must not be null");
            }
            if (isRefTarget(key)) {
                throw new InvalidOperationException(
                    "Cannot directly set a ref target: " + key, key, "set");
            }

            int typeId;
            try {
                typeId = Serializer.getTypeId(value);
            } catch (InvalidTypeError e) {
                // P3-1: 未知类型 fail-fast，并补上 key 上下文（Serializer 不知道 key）
                throw new InvalidTypeError(
                    "Unsupported value type for key '" + key + "': " + value.getClass().getName(),
                    key, "set");
            }
            if (typeId == Serializer.NULL) {
                throw new InvalidTypeError(
                    "Unsupported value type for key '" + key + "': " + value.getClass().getName(),
                    key, "set");
            }

            // P3-2: Schema 校验放在任何持久化/内存变更之前；STRICT 失败不会留下 redo/undo 痕迹
            validateSchemaBeforeWrite(key, value, typeId);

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

            Object oldValue = null;
            if (existing != null) {
                byte[] oldData = fileBackend.getValueData(existing);
                undoManager.recordSet(existing.getId(), key, existing.getTypeId(), oldData);
                fileBackend.updateEntryData(key, typeId, serialized);
                oldValue = deserializeQuietly(existing.getTypeId(), oldData);
            } else {
                long id = fileBackend.addEntry(key, typeId, serialized);
                undoManager.recordAdd(id, key);
            }

            memtable.put(key, value);
            bumpVersionLocked(key);
            emitEvent(RegistryEvent.Type.SET, key, oldValue, value);
            afterDataMutation();
        });
    }

    /**
     * P3-1: 显式写入 TUPLE（定长异构数组）。
     * <p>普通 {@code set(key, Object[])} 也会推断为 TUPLE，但这里能把意图写清楚，
     * 且能避免调用方误传 {@code List} 导致类型变成 LIST。
     */
    public void setTuple(String key, Object... values) {
        set(key, RegistryTuple.of(values));
    }

    /**
     * P3-1: 显式写入 MULTI（有序多值，允许重复）。
     */
    public void setMulti(String key, Collection<?> values) {
        set(key, RegistryMulti.of(values));
    }

    /**
     * P3-1: 显式写入 MULTI（有序多值，允许重复）。
     */
    public void setMulti(String key, Object... values) {
        set(key, RegistryMulti.of(values));
    }

    // ---------------------------------------------------------------------- ttl

    /**
     * P3-4: 为已存在的 key 设置相对过期时间。
     *
     * <p>过期后由后台清理线程调用正常 {@code delete()}：级联关系、redo、变更事件都会生效。
     * 首次设置 TTL 时文件会升级为 V4（V3 仍然可读）。
     *
     * @param durationMs 相对当前时间的存活毫秒数，必须 &gt; 0
     * @throws KeyNotFoundException key 不存在时
     */
    public void setTtl(String key, long durationMs) {
        if (durationMs <= 0) {
            throw new IllegalArgumentException("TTL duration must be > 0: " + durationMs);
        }
        writeOp(() -> {
            checkClosed();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Key must not be empty");
            }
            ensureExists(key);
            long now = System.currentTimeMillis();
            long expireAt = durationMs > Long.MAX_VALUE - now ? Long.MAX_VALUE : now + durationMs;
            ttlManager.put(key, expireAt);
            syncTtlMetadata();
            appendRedoTtlMetadata();
            afterTtlMutation();
        });
    }

    /** P3-4: 剩余存活毫秒；无 TTL 返回 {@code -1}，已到期返回 {@code 0}。 */
    public long getTtl(String key) {
        return readValue(() -> {
            checkClosed();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Key must not be empty");
            }
            return ttlManager.getRemaining(key);
        });
    }

    /** P3-4: 绝对过期时间（epoch millis）；无 TTL 返回 {@code -1}。 */
    public long getTtlExpireAt(String key) {
        return readValue(() -> {
            checkClosed();
            return ttlManager.getExpireAt(key);
        });
    }

    /** P3-4: 是否设置了 TTL。 */
    public boolean hasTtl(String key) {
        return readValue(() -> {
            checkClosed();
            return ttlManager.contains(key);
        });
    }

    /** P3-4: 清除 TTL；返回是否真的清掉了一条。 */
    public boolean clearTtl(String key) {
        final boolean[] removed = {false};
        writeOp(() -> {
            checkClosed();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Key must not be empty");
            }
            if (ttlManager.remove(key)) {
                removed[0] = true;
                syncTtlMetadata();
                appendRedoTtlMetadata();
                afterTtlMutation();
            }
        });
        return removed[0];
    }

    /**
     * P3-4: 立即清理所有已到期的 key，返回删除数量。
     *
     * <p>后台调度关闭（{@link RegistrySettings#setTtlCleanupEnabled(boolean)}）时可手动调用。
     * 删除走正常写路径，因此会触发监听器与关系级联。
     */
    public int purgeExpiredTtl() {
        final int[] removed = {0};
        writeOp(() -> {
            checkClosed();
            List<String> expired = ttlManager.pollExpired(System.currentTimeMillis());
            if (expired.isEmpty()) {
                return;
            }
            // 先把元数据同步到 FileBackend，避免中途异步保存写入旧的 TTL 表
            syncTtlMetadata();
            for (String key : expired) {
                delete(key);
            }
            appendRedoTtlMetadata();
            afterTtlMutation();
            removed[0] = expired.size();
        });
        return removed[0];
    }

    /** P3-4: 当前 TTL 条目数。 */
    public int getTtlCount() {
        return readValue(ttlManager::size);
    }

    private void syncTtlMetadata() {
        fileBackend.setTtlMetadata(ttlManager.snapshot());
    }

    private void appendRedoTtlMetadata() {
        if (redoLog == null || applyingTransaction) {
            return;
        }
        try {
            redoLog.appendTtlMetadata(TtlManager.encode(ttlManager.snapshot()));
            redoLog.compactIfNeeded(settings.getRedoCompactThreshold());
        } catch (IOException e) {
            throw new RuntimeException("Failed to append redo log: " + e.getMessage(), e);
        }
    }

    private void afterTtlMutation() {
        // metadata setter 只在内容变化时记脏；这里再兜底一次，保证“TTL 变了但 map 未变”也落盘。
        fileBackend.markDirty();
        if (applyingTransaction) {
            return;
        }
        maybeCompactWal();
        if (shouldFlushNow()) {
            saveAsync();
        }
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
            // P3-4: TTL 随 key 一起消失，避免过期元数据指向不存在的键
            if (ttlManager.remove(key)) {
                syncTtlMetadata();
                appendRedoTtlMetadata();
            }
            bumpVersionLocked(key);
            emitEvent(RegistryEvent.Type.DELETE, key,
                    deserializeQuietly(entry.getTypeId(), oldData), null);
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
        if (Serializer.isLegacyType(newTypeId)) {
            throw new InvalidTypeError(
                "Type " + Serializer.getTypeName(newTypeId)
                    + " is a V1/V2 legacy relation encoding and cannot be written to V"
                    + FileBackend.VERSION + " files; use link()/associate() instead",
                key, "retype");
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
            // P3-2: retype 也是写入路径，必须走同一套 Schema 校验
            validateSchemaBeforeWrite(key, defaultValue, newTypeId);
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
        Object oldValue = deserializeQuietly(existing.getTypeId(), oldData);

        memtable.remove(key);
        fileBackend.deleteEntry(key);

        if (defaultValue == null) {
            bumpVersionLocked(key);
            emitEvent(RegistryEvent.Type.DELETE, key, oldValue, null);
            afterDataMutation();
            return;
        }

        byte[] serialized = Serializer.serialize(defaultValue);
        long id = fileBackend.addEntry(key, newTypeId, serialized);
        undoManager.recordAdd(id, key);
        memtable.put(key, defaultValue);
        bumpVersionLocked(key);
        emitEvent(RegistryEvent.Type.SET, key, oldValue, defaultValue);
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
            case Serializer.DATETIME: return RegistryDateTime.ofEpochMillis(0L);
            case Serializer.TIMESTAMP: return RegistryTimestamp.of(0L);
            case Serializer.TUPLE: return RegistryTuple.of();
            case Serializer.MULTI: return RegistryMulti.of();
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
        // P3-3: 这只是「让类名进入索引」的内部技巧（写后立刻删），不应产生用户可见的变更事件
        runWithoutEvents(() -> {
            if (!exists(key)) {
                set(key, className);
                delete(key);
            }
        });
    }

    public Object get_by_id(long id) {
        return readValue(() -> {
            checkClosed();
            try {
                IndexTable.IndexEntry entry = indexTable().findById(id);
                byte[] data = fileBackend.getValueData(entry);
                return Serializer.deserialize(entry.getTypeId(), data);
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
            emitEvent(RegistryEvent.Type.LINK, sourceKey, null, targetKey);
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
            emitEvent(RegistryEvent.Type.ASSOCIATE, sourceKey, null, targetKey);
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
            emitEvent(RegistryEvent.Type.MUTUAL, key1, null, key2);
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
            emitEvent(RegistryEvent.Type.UNLINK, key, null, null);
            afterRelationMutation();
        });
    }

    public void dissociateRef(String source) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeRef(source);
            emitEvent(RegistryEvent.Type.UNLINK, source, null, null);
            afterRelationMutation();
        });
    }

    public void dissociateRef(String source, String target) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeRef(source, target);
            emitEvent(RegistryEvent.Type.UNLINK, source, null, target);
            afterRelationMutation();
        });
    }

    public void dissociateOneway(String source) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeOneway(source);
            emitEvent(RegistryEvent.Type.UNLINK, source, null, null);
            afterRelationMutation();
        });
    }

    public void dissociateOneway(String source, String target) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeOneway(source, target);
            emitEvent(RegistryEvent.Type.UNLINK, source, null, target);
            afterRelationMutation();
        });
    }

    public void dissociateMutual(String key1, String key2) {
        writeOp(() -> {
            checkClosed();
            undoManager.newTxId();
            relationManager.removeMutual(key1, key2);
            emitEvent(RegistryEvent.Type.UNLINK, key1, null, key2);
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
                Object before = null;
                try {
                    IndexTable.IndexEntry ie = indexTable().findByName(name);
                    byte[] currentData = fileBackend.getValueData(ie);
                    redoNewValues.put(entry.getTargetId(), currentData);
                    redoNewTypes.put(entry.getTargetId(), ie.getTypeId());
                    before = deserializeQuietly(ie.getTypeId(), currentData);
                } catch (KeyNotFoundException e) {
                    // entry may not exist
                }
                fileBackend.updateEntryData(name, entry.getOldType(), entry.getOldValue());
                Object restored = Serializer.deserialize(entry.getOldType(), entry.getOldValue());
                if (restored != null) {
                    memtable.put(name, restored);
                }
                bumpVersionLocked(name);
                emitEvent(RegistryEvent.Type.SET, name, before, restored);
                break;
            }
            case WALBackend.OP_DELETE: {
                String name = entry.getOldName();
                fileBackend.addEntry(name, entry.getOldType(), entry.getOldValue());
                Object restored = Serializer.deserialize(entry.getOldType(), entry.getOldValue());
                if (restored != null) {
                    memtable.put(name, restored);
                }
                bumpVersionLocked(name);
                emitEvent(RegistryEvent.Type.SET, name, null, restored);
                break;
            }
            case WALBackend.OP_ADD: {
                String name = entry.getOldName();
                Object before = null;
                try {
                    IndexTable.IndexEntry ie = indexTable().findByName(name);
                    byte[] currentData = fileBackend.getValueData(ie);
                    redoNewValues.put(entry.getTargetId(), currentData);
                    redoNewTypes.put(entry.getTargetId(), ie.getTypeId());
                    before = deserializeQuietly(ie.getTypeId(), currentData);
                } catch (KeyNotFoundException e) {
                    // entry may not exist
                }
                fileBackend.deleteEntry(name);
                memtable.remove(name);
                bumpVersionLocked(name);
                emitEvent(RegistryEvent.Type.DELETE, name, before, null);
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
                Integer newType = redoNewTypes.remove(entry.getTargetId());
                byte[] newData = redoNewValues.remove(entry.getTargetId());
                if (newData != null && newType != null) {
                    Object before = null;
                    try {
                        IndexTable.IndexEntry ie = indexTable().findByName(name);
                        before = deserializeQuietly(ie.getTypeId(), fileBackend.getValueData(ie));
                    } catch (KeyNotFoundException ignored) {
                        // key may not exist yet
                    }
                    fileBackend.updateEntryData(name, newType, newData);
                    Object value = Serializer.deserialize(newType, newData);
                    if (value != null) {
                        memtable.put(name, value);
                    }
                    bumpVersionLocked(name);
                    emitEvent(RegistryEvent.Type.SET, name, before, value);
                }
                break;
            }
            case WALBackend.OP_DELETE: {
                String name = entry.getOldName();
                Object before = null;
                try {
                    IndexTable.IndexEntry ie = indexTable().findByName(name);
                    before = deserializeQuietly(ie.getTypeId(), fileBackend.getValueData(ie));
                    fileBackend.deleteEntry(name);
                } catch (KeyNotFoundException e) {
                    // already deleted
                }
                memtable.remove(name);
                bumpVersionLocked(name);
                emitEvent(RegistryEvent.Type.DELETE, name, before, null);
                break;
            }
            case WALBackend.OP_ADD: {
                String name = entry.getOldName();
                Integer newType = redoNewTypes.remove(entry.getTargetId());
                byte[] data = redoNewValues.remove(entry.getTargetId());
                if (data != null && newType != null) {
                    fileBackend.addEntry(name, newType, data);
                    Object value = Serializer.deserialize(newType, data);
                    if (value != null) {
                        memtable.put(name, value);
                    }
                    bumpVersionLocked(name);
                    emitEvent(RegistryEvent.Type.SET, name, null, value);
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
     * <p>P3-3: 事务内的事件先收集，提交成功后释放写锁再一次性投递；
     * 回滚或冲突时整批丢弃，监听器不会看到中间状态。
     */
    private void applyTransaction(Transaction tx) {
        beginEventScope();
        Throwable failure = null;
        int previousTxId = currentEventTxId;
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
            currentEventTxId = tx.getTxId();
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
            } finally {
                currentEventTxId = previousTxId;
            }
            applyingTransaction = previous;

            appendRedoBatch(redoRecords);
            afterDataMutation();
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            writeLock.unlock();
            List<RegistryEvent> batch = endEventScope();
            if (failure == null && batch != null && !batch.isEmpty()) {
                dispatchEvents(batch);
            }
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
                Object value = Serializer.deserialize(saved.typeId, saved.data);
                if (value != null) {
                    memtable.put(key, value);
                }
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
                Object value = Serializer.deserialize(typeId, data);
                if (value != null) {
                    memtable.put(key, value);
                }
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
                // 主文件里的 TTL 表可能比 redo 新/旧不同步：删除回放时同时清掉元数据
                if (ttlManager.remove(key)) {
                    fileBackend.setTtlMetadata(ttlManager.snapshot());
                }
            }

            @Override
            public void relations(byte[] encoded) {
                fileBackend.setRelationsData(encoded);
                replayedRelations = true;
                changed[0] = true;
            }

            @Override
            public void ttlMetadata(byte[] encoded) {
                Map<String, Long> metadata =
                        TtlManager.decode(encoded, registryName + ".regbin");
                ttlManager.replaceAll(metadata);
                fileBackend.setTtlMetadata(metadata);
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

    /**
     * P3-7: 在写锁内执行快照任务，保证 {@code save()} 与复制主文件/redo/WAL 之间没有写入。
     *
     * <p>仅供 {@code SnapshotManager} 使用；任务内不要执行会等待其他线程的阻塞操作，
     * 否则会长时间持锁。
     */
    void runExclusiveSnapshotTask(Runnable task) {
        writeLock.lock();
        try {
            checkClosed();
            // 阻止写锁之外的异步保存（Registry-Save 线程）在复制期间写盘
            fileBackend.runWithStableFiles(task);
        } finally {
            writeLock.unlock();
        }
    }

    /** P3-7: 快照清单里的 key 数；调用方应已持有写锁（{@link #runExclusiveSnapshotTask}）。 */
    int keyCountForSnapshot() {
        return indexTable().count();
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
            // P3-4: 先停掉 TTL 调度，避免关闭过程中后台线程还在排队删除
            ttlManager.close();
            try {
                save();
            } finally {
                // P2-10: 阻止已排队的异步保存继续写盘
                fileBackend.close();
                closed = true;
                // P3-3: 关闭后不再持有监听器引用
                changeListeners.clear();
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

    /** Phase 3A: 本次打开由哪个旧版本升级而来；0 表示文件本来就是最新格式。 */
    public int getMigratedFromVersion() {
        return migratedFromVersion;
    }

    /** P3-4: 当前内存/磁盘布局版本（V3 或 V4）；首次设置 TTL 并保存后为 V4。 */
    public int getStorageVersion() {
        return fileBackend.getLoadedVersion();
    }

    /**
     * P3-6: 当前指标快照（不可变）。
     *
     * <p>文件大小等 gauge 在调用时实时读取；读/写耗时的 P50/P99 来自固定桶直方图。
     * 本方法本身不计入读指标，因此可以安全地被监控系统周期性轮询。
     */
    public RegistryMetrics.Snapshot getMetrics() {
        readLock.lock();
        try {
            String fileName = fileBackend.getFileName();
            return metrics.snapshot(
                    safeLength(fileName),
                    safeLength(fileName + ".redo"),
                    safeLength(fileName + ".wal"),
                    indexTable().count(),
                    undoManager.getUndoCount(),
                    undoManager.getRedoCount(),
                    fileBackend.getLoadedVersion());
        } finally {
            readLock.unlock();
        }
    }

    /** P3-6: 清零指标计数与直方图，不影响 Registry 数据。 */
    public void resetMetrics() {
        metrics.reset();
    }

    private long safeLength(String fileName) {
        try {
            return fileAccess.length(fileName);
        } catch (RuntimeException e) {
            return -1L;
        }
    }

    /** Phase 3A: 旧格式升级明细；未发生升级时为 {@code null}。 */
    public MigrationReport getMigrationReport() {
        return migrationReport;
    }

    // ----------------------------------------------------------------- listeners

    /** P3-3: 订阅所有 key 的变更。 */
    public void addChangeListener(ChangeListener listener) {
        addChangeListener(null, listener);
    }

    /**
     * P3-3: 只订阅指定前缀的变更（例如 {@code "user."}）。
     * <p>前缀为 {@code null} 或空字符串等价于订阅全部；
     * 同一监听器可以注册多次（不同前缀各算一条订阅）。
     */
    public void addChangeListener(String keyPrefix, ChangeListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("ChangeListener must not be null");
        }
        String prefix = keyPrefix == null || keyPrefix.isEmpty() ? null : keyPrefix;
        changeListeners.add(new ListenerRegistration(prefix, listener));
    }

    /** P3-3: 按对象身份移除该监听器的全部注册。 */
    public boolean removeChangeListener(ChangeListener listener) {
        if (listener == null) {
            return false;
        }
        boolean removed = false;
        for (ListenerRegistration registration : changeListeners) {
            if (registration.listener == listener) {
                removed |= changeListeners.remove(registration);
            }
        }
        return removed;
    }

    /** P3-3: 当前注册数（含同一监听器的多条前缀订阅）。 */
    public int getChangeListenerCount() {
        return changeListeners.size();
    }

    // -------------------------------------------------------------------- schema

    /**
     * P3-2: 当前 Schema 校验模式（默认 {@link SchemaRegistry.Mode#OFF}，决策 D9）。
     */
    public SchemaRegistry.Mode getSchemaMode() {
        return schemaMode;
    }

    /** 运行期切换校验模式；切换后清空上一次的违规记录。 */
    public void setSchemaMode(SchemaRegistry.Mode mode) {
        this.schemaMode = mode != null ? mode : SchemaRegistry.Mode.OFF;
        this.lastSchemaViolations = Collections.emptyList();
    }

    /** P3-2: 当前规则表；未设置时为 {@code null}。 */
    public SchemaRegistry getSchemaRegistry() {
        return schemaRegistry;
    }

    /** 运行期替换规则表；传 {@code null} 表示停止校验。 */
    public void setSchemaRegistry(SchemaRegistry schemaRegistry) {
        this.schemaRegistry = schemaRegistry;
        this.lastSchemaViolations = Collections.emptyList();
    }

    /**
     * P3-2: {@link SchemaRegistry.Mode#LENIENT} 模式下最近一次写入产生的违规。
     * <p>OFF/STRICT 模式或最近一次写入合规时返回空列表。
     */
    public List<SchemaRegistry.Violation> getLastSchemaViolations() {
        return lastSchemaViolations;
    }

    /**
     * P3-2: 对现有数据做一次全量 Schema 自检（含必填字段缺失）。
     * <p>只读操作，不抛异常、不修改数据；STRICT 模式同样返回列表，
     * 方便在「导入后 / 迁移后」统一收集问题再决定如何处理。
     */
    public List<SchemaRegistry.Violation> checkSchema() {
        return readValue(() -> {
            checkClosed();
            SchemaRegistry registry = schemaRegistry;
            if (registry == null || registry.isEmpty()
                    || schemaMode == SchemaRegistry.Mode.OFF) {
                return Collections.emptyList();
            }
            Map<String, Object> snapshot = new LinkedHashMap<>();
            for (String key : indexTable().listNames()) {
                snapshot.put(key, get(key));
            }
            return registry.validateAll(snapshot);
        });
    }

    /**
     * P3-2: 写入前的 Schema 校验。
     * <p>LENIENT 只记录并放行；STRICT 直接抛异常，此时尚未写 redo/undo/文件。
     */
    private void validateSchemaBeforeWrite(String key, Object value, int typeId) {
        SchemaRegistry registry = schemaRegistry;
        SchemaRegistry.Mode mode = schemaMode;
        if (registry == null || mode == SchemaRegistry.Mode.OFF || registry.isEmpty()) {
            return;
        }
        List<SchemaRegistry.Violation> violations = registry.validate(key, value, typeId);
        if (violations.isEmpty()) {
            lastSchemaViolations = Collections.emptyList();
            return;
        }
        if (mode == SchemaRegistry.Mode.STRICT) {
            throw new SchemaViolationException(key, violations);
        }
        lastSchemaViolations = Collections.unmodifiableList(new ArrayList<>(violations));
        logWarning("Schema (lenient) violation allowed for write: "
                + violations.get(0).getMessage());
    }

    // --------------------------------------------------------------- import/export

    /**
     * P3-5: 在读锁内生成一份导出快照。
     * <p>payload 直接取索引指向的原始 MsgPack 字节，因此导出-导入是字节级无损的；
     * 返回后不再持有锁，调用方可以慢慢写 JSON。
     */
    RegistryExporter.Snapshot snapshotForExport(final String prefix) {
        return readValue(() -> {
            checkClosed();
            String filter = prefix == null ? "" : prefix;
            List<String> names = indexTable().listNames();
            List<RegistryExporter.Entry> entries = new ArrayList<>(names.size());
            Set<String> included = new LinkedHashSet<>();
            for (String name : names) {
                if (!filter.isEmpty() && !name.startsWith(filter)) {
                    continue;
                }
                IndexTable.IndexEntry entry = indexTable().findByName(name);
                entries.add(new RegistryExporter.Entry(
                        name, entry.getTypeId(), fileBackend.getValueData(entry),
                        ttlManager.getRemaining(name)));
                included.add(name);
            }
            List<RelationManager.Relation> relations = new ArrayList<>();
            for (RelationManager.Relation relation : relationManager.getAllRelations()) {
                if (!filter.isEmpty()
                        && (!included.contains(relation.getSource())
                            || !included.contains(relation.getTarget()))) {
                    continue;
                }
                relations.add(relation);
            }
            return new RegistryExporter.Snapshot(
                    registryName, fileBackend.getLoadedVersion(),
                    System.currentTimeMillis(), entries, relations);
        });
    }

    /**
     * P3-5: 在单个写事务中应用导入计划；任何失败都会回滚条目、关系、TTL、版本号与 undo/redo 历史。
     * <p>与 {@link #set(String, Object)} 的两点区别（导入专用，不对外暴露）：
     * <ul>
     *   <li>允许写入 {@code NULL} 值条目（关系端点占位），这类条目不参与 Schema 校验；</li>
     *   <li>不检查 {@code isRefTarget}：导入文件可能包含 ref 目标的值，随后关系再统一重建。</li>
     * </ul>
     */
    RegistryImporter.Result applyImport(final List<RegistryImporter.Entry> entries,
                                        final List<RelationManager.Relation> relations,
                                        final RegistryImporter.Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("Import mode must not be null");
        }
        final RegistryImporter.Result[] result = new RegistryImporter.Result[1];
        writeOp(() -> {
            checkClosed();

            List<String> touched = new ArrayList<>(entries.size());
            Set<String> seen = new LinkedHashSet<>();
            for (RegistryImporter.Entry entry : entries) {
                validateKey(entry.key);
                if (seen.add(entry.key)) {
                    touched.add(entry.key);
                }
            }

            Map<String, SavedEntry> backup = new LinkedHashMap<>();
            for (String key : touched) {
                backup.put(key, captureEntry(key));
            }
            Map<String, Long> ttlBackup = ttlManager.snapshot();
            List<RelationManager.Relation> relationBackup = relationManager.getAllRelations();
            Map<String, Long> versionBackup = new HashMap<>(keyVersions);
            long counterBackup = versionCounter;
            int walCount = undoManager.snapshotUndoCount();
            List<WALBackend.WALEntry> redoBackup = undoManager.snapshotRedo();

            int inserted = 0;
            int updated = 0;
            int merged = 0;
            int skipped = 0;
            int ttlApplied = 0;
            int ttlCleared = 0;
            long now = System.currentTimeMillis();
            List<RedoLog.Record> redoRecords = new ArrayList<>(entries.size() + 2);

            boolean previous = applyingTransaction;
            applyingTransaction = true;
            try {
                for (RegistryImporter.Entry entry : entries) {
                    boolean exists;
                    int existingType = Serializer.NULL;
                    try {
                        existingType = indexTable().findByName(entry.key).getTypeId();
                        exists = true;
                    } catch (KeyNotFoundException e) {
                        exists = false;
                    }

                    if (exists && mode == RegistryImporter.Mode.SKIP) {
                        skipped++;
                        continue;
                    }

                    int writeType = entry.typeId;
                    byte[] writePayload = entry.payload;
                    Object writeValue = entry.value;

                    if (exists && mode == RegistryImporter.Mode.MERGE
                            && existingType == entry.typeId) {
                        Object mergedValue = mergeForImport(
                                entry.typeId, get(entry.key), entry.value);
                        if (mergedValue != null) {
                            writeValue = mergedValue;
                            writePayload = Serializer.serialize(mergedValue);
                            merged++;
                        }
                    }

                    if (writeType != Serializer.NULL) {
                        validateSchemaBeforeWrite(entry.key, writeValue, writeType);
                    }
                    writeImportedEntry(entry.key, writeType, writePayload, writeValue);
                    if (exists) {
                        updated++;
                    } else {
                        inserted++;
                    }

                    if (entry.ttlRemainingMs > 0) {
                        long expireAt = entry.ttlRemainingMs > Long.MAX_VALUE - now
                                ? Long.MAX_VALUE : now + entry.ttlRemainingMs;
                        ttlManager.put(entry.key, expireAt);
                        ttlApplied++;
                    } else if (ttlManager.remove(entry.key)) {
                        ttlCleared++;
                    }

                    redoRecords.add(RedoLog.Record.upsert(
                            entry.key, writeType, writePayload));
                }

                int relationsImported = 0;
                int relationsDropped = 0;
                for (RelationManager.Relation relation : relations) {
                    if (!entryExistsLocked(relation.getSource())
                            || !entryExistsLocked(relation.getTarget())) {
                        relationsDropped++;
                        continue;
                    }
                    try {
                        if (RelationManager.REL_MUTUAL.equals(relation.getRelType())) {
                            relationManager.addMutual(relation.getSource(), relation.getTarget());
                        } else if (RelationManager.REL_ONEWAY.equals(relation.getRelType())) {
                            relationManager.addOneway(relation.getSource(), relation.getTarget());
                        } else {
                            relationManager.addRef(relation.getSource(), relation.getTarget());
                        }
                        relationsImported++;
                    } catch (RelationConflictException e) {
                        relationsDropped++;
                    }
                }

                applyingTransaction = previous;

                Map<String, Long> ttlSnapshot = ttlManager.snapshot();
                fileBackend.setTtlMetadata(ttlSnapshot);
                redoRecords.add(RedoLog.Record.relations(
                        RelationCodec.encode(relationManager.getAllRelations())));
                redoRecords.add(RedoLog.Record.ttlMetadata(
                        TtlManager.encode(ttlSnapshot)));
                appendRedoBatch(redoRecords);
                afterDataMutation();

                result[0] = new RegistryImporter.Result(
                        inserted, updated, merged, skipped,
                        ttlApplied, ttlCleared, relationsImported, relationsDropped);
            } catch (RuntimeException | Error e) {
                for (Map.Entry<String, SavedEntry> saved : backup.entrySet()) {
                    restoreEntry(saved.getKey(), saved.getValue());
                }
                relationManager.replaceAll(relationBackup);
                ttlManager.replaceAll(ttlBackup);
                fileBackend.setTtlMetadata(ttlBackup);
                keyVersions.clear();
                keyVersions.putAll(versionBackup);
                versionCounter = counterBackup;
                undoManager.restoreUndoState(walCount, redoBackup);
                applyingTransaction = previous;
                throw e;
            }
        });
        return result[0];
    }

    /** 导入专用写入：不做 isRefTarget / null 检查，payload 直接使用文件原始字节。 */
    private void writeImportedEntry(String key, int typeId, byte[] payload, Object value) {
        undoManager.newTxId();
        IndexTable.IndexEntry existing;
        try {
            existing = indexTable().findByName(key);
        } catch (KeyNotFoundException e) {
            existing = null;
        }

        Object oldValue = null;
        if (existing != null) {
            byte[] oldData = fileBackend.getValueData(existing);
            undoManager.recordSet(existing.getId(), key, existing.getTypeId(), oldData);
            fileBackend.updateEntryData(key, typeId, payload);
            oldValue = deserializeQuietly(existing.getTypeId(), oldData);
        } else {
            long id = fileBackend.addEntry(key, typeId, payload);
            undoManager.recordAdd(id, key);
        }

        if (value != null) {
            memtable.put(key, value);
        } else {
            memtable.remove(key);
        }
        bumpVersionLocked(key);
        emitEvent(RegistryEvent.Type.SET, key, oldValue, value);
    }

    private boolean entryExistsLocked(String key) {
        try {
            indexTable().findByName(key);
            return true;
        } catch (KeyNotFoundException e) {
            return false;
        }
    }

    /** MERGE 语义；类型不匹配或不可合并时返回 {@code null}（调用方回退为覆盖）。 */
    private static Object mergeForImport(int typeId, Object existing, Object imported) {
        if (existing == null || imported == null) {
            return null;
        }
        switch (typeId) {
            case Serializer.LIST: {
                if (!(existing instanceof List) || !(imported instanceof List)) {
                    return null;
                }
                List<Object> merged = new ArrayList<>((List<?>) existing);
                merged.addAll((List<?>) imported);
                return merged;
            }
            case Serializer.TUPLE: {
                if (!(existing instanceof RegistryTuple) || !(imported instanceof RegistryTuple)) {
                    return null;
                }
                List<Object> merged = new ArrayList<>(((RegistryTuple) existing).asList());
                merged.addAll(((RegistryTuple) imported).asList());
                return RegistryTuple.of(merged);
            }
            case Serializer.MULTI: {
                if (!(existing instanceof RegistryMulti) || !(imported instanceof RegistryMulti)) {
                    return null;
                }
                List<Object> merged = new ArrayList<>(((RegistryMulti) existing).asList());
                merged.addAll(((RegistryMulti) imported).asList());
                return RegistryMulti.of(merged);
            }
            case Serializer.SET: {
                if (!(existing instanceof Set) || !(imported instanceof Set)) {
                    return null;
                }
                Set<Object> merged = new LinkedHashSet<>((Set<?>) existing);
                merged.addAll((Set<?>) imported);
                return merged;
            }
            case Serializer.DICT: {
                if (!(existing instanceof Map) || !(imported instanceof Map)) {
                    return null;
                }
                Map<Object, Object> merged = new LinkedHashMap<>((Map<?, ?>) existing);
                merged.putAll((Map<?, ?>) imported);
                return merged;
            }
            default:
                return null;
        }
    }

    /** Phase 3A: 删除 {@code *.legacy.bak} 备用副本（升级确认无误后可调用）。 */
    public void discardLegacyBackup() {
        String backupName = registryName + ".regbin" + LegacyFormatMigrator.LEGACY_BACKUP_SUFFIX;
        if (fileAccess.exists(backupName)) {
            fileAccess.delete(backupName);
        }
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

    /** 写入 key 的通用规则（set 与导入共用）。 */
    static void validateKey(String key) {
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
     * <p>Phase 3A 起关系只存在于文件末尾的关系段；V1/V2 的 {@code REF}/{@code ASSOC_*} 条目
     * 已在打开时由 {@link LegacyFormatMigrator} 转换完毕。
     * <p>加载时会自动清理悬空关系（source/target 已不存在）和冲突关系，并标记脏，
     * 使清理结果在下一次落盘时持久化。
     */
    private void rebuildRelations() {
        rebuildRelationsFromSegment();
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
