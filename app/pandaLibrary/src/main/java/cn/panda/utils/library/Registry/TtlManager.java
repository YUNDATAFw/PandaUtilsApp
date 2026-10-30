package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * P3-4: TTL 过期清理。
 *
 * <p>设计要点：
 * <ul>
 *   <li>元数据（key → 过期 epoch millis）持久化在 V4 文件末尾的扩展段，见
 *       {@link FileBackend#VERSION_V4}；V3 文件没有 TTL 时空扩展段不写。</li>
 *   <li>后台用「最小堆 + 单线程调度」：只在最早一条到期时唤醒，避免轮询。</li>
 *   <li>过期清理通过 {@link ExpiryHandler} 回到 {@link Registry}，走正常
 *       {@code delete()}（级联关系、redo、变更事件全部生效），不直接改索引。</li>
 *   <li>堆里可能残留被覆盖的旧到期时间；弹出时会与当前 map 比较，过期项自动跳过。</li>
 * </ul>
 *
 * <p>本类不使用 {@code java.time}（模块 minSdk=24 且未开启 desugaring，见 D12），
 * 全部使用 epoch millis。
 */
public final class TtlManager {

    /** 后台清理回调；在调度线程上执行，实现方需要自行加锁。 */
    public interface ExpiryHandler {
        void onTtlExpired();
    }

    /** V4 扩展段的格式版本。 */
    private static final int META_VERSION = 1;
    private static final int MAX_ENTRIES = 1_000_000;

    /**
     * 所有 Registry 共享一条守护线程：TTL 清理只是「到点触发」，实际删除仍在各实例的写锁内完成。
     */
    private static final ScheduledExecutorService SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "Registry-TTL");
                t.setDaemon(true);
                return t;
            });

    private static final Comparator<Entry> EARLIEST_FIRST =
            (a, b) -> {
                int byTime = Long.compare(a.expireAt, b.expireAt);
                return byTime != 0 ? byTime : a.key.compareTo(b.key);
            };

    private final ExpiryHandler handler;
    private final LongSupplier clock;
    private final Object lock = new Object();
    private final Map<String, Long> expiries = new HashMap<>();
    private final PriorityQueue<Entry> heap = new PriorityQueue<>(EARLIEST_FIRST);

    private ScheduledFuture<?> future;
    private boolean started;
    private boolean closed;

    public TtlManager(ExpiryHandler handler, Map<String, Long> initial) {
        this(handler, initial, System::currentTimeMillis);
    }

    /** 单测可注入时钟；不影响调度（未 start 时只支持手动 pollExpired）。 */
    TtlManager(ExpiryHandler handler, Map<String, Long> initial, LongSupplier clock) {
        if (handler == null) {
            throw new IllegalArgumentException("ExpiryHandler must not be null");
        }
        this.handler = handler;
        this.clock = clock != null ? clock : System::currentTimeMillis;
        replaceAll(initial);
    }

    /** 启动后台调度；重复调用无副作用。 */
    void start() {
        synchronized (lock) {
            if (closed || started) {
                return;
            }
            started = true;
        }
        scheduleNext();
    }

    /** 停止后台调度；已排队的一次性任务会被取消。 */
    void close() {
        ScheduledFuture<?> pending;
        synchronized (lock) {
            closed = true;
            pending = future;
            future = null;
        }
        if (pending != null) {
            pending.cancel(false);
        }
    }

    /** 设置（或覆盖）某个 key 的过期时间（epoch millis）。 */
    void put(String key, long expireAt) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            Long previous = expiries.put(key, expireAt);
            if (previous != null && previous == expireAt) {
                return;
            }
            heap.add(new Entry(key, expireAt));
            // 频繁覆盖同一 key 会让堆膨胀；仅在明显失衡时重建。
            if (heap.size() > expiries.size() * 4 + 64) {
                rebuildHeapLocked();
            }
        }
        scheduleNext();
    }

    /** @return 是否真的存在 TTL。 */
    boolean remove(String key) {
        synchronized (lock) {
            return expiries.remove(key) != null;
        }
    }

    /** 当前剩余毫秒；无 TTL 返回 -1，已到期返回 0。 */
    long getRemaining(String key) {
        synchronized (lock) {
            Long expireAt = expiries.get(key);
            if (expireAt == null) {
                return -1L;
            }
            long remaining = expireAt - clock.getAsLong();
            return remaining > 0 ? remaining : 0L;
        }
    }

    /** 绝对过期时间；无 TTL 返回 -1。 */
    long getExpireAt(String key) {
        synchronized (lock) {
            Long expireAt = expiries.get(key);
            return expireAt != null ? expireAt : -1L;
        }
    }

    boolean contains(String key) {
        synchronized (lock) {
            return expiries.containsKey(key);
        }
    }

    int size() {
        synchronized (lock) {
            return expiries.size();
        }
    }

    /** 不可变快照，用于持久化。 */
    Map<String, Long> snapshot() {
        synchronized (lock) {
            return Collections.unmodifiableMap(new TreeMap<>(expiries));
        }
    }

    /** 用持久化/redo 中的完整元数据替换当前状态。 */
    void replaceAll(Map<String, Long> metadata) {
        synchronized (lock) {
            expiries.clear();
            heap.clear();
            if (metadata != null) {
                for (Map.Entry<String, Long> entry : metadata.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        expiries.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            rebuildHeapLocked();
        }
    }

    /**
     * 取出现在已经到期、且仍是「当前有效 TTL」的 key，并从元数据中移除。
     * <p>调用方随后负责真正删除数据。
     */
    List<String> pollExpired(long now) {
        List<String> expired = new ArrayList<>();
        synchronized (lock) {
            while (true) {
                Entry head = heap.peek();
                if (head == null || head.expireAt > now) {
                    break;
                }
                heap.poll();
                Long current = expiries.get(head.key);
                if (current != null && current == head.expireAt) {
                    expiries.remove(head.key);
                    expired.add(head.key);
                }
            }
        }
        return expired;
    }

    private void scheduleNext() {
        synchronized (lock) {
            if (!started || closed) {
                return;
            }
            Entry head = peekValidLocked();
            if (head == null) {
                if (future != null) {
                    future.cancel(false);
                    future = null;
                }
                return;
            }
            long delay = Math.max(0L, head.expireAt - clock.getAsLong());
            if (future != null) {
                future.cancel(false);
            }
            try {
                future = SCHEDULER.schedule(this::onDeadline, delay, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                future = null;
            }
        }
    }

    private void onDeadline() {
        synchronized (lock) {
            future = null;
            if (closed) {
                return;
            }
        }
        try {
            handler.onTtlExpired();
        } catch (Throwable t) {
            logError("TTL cleanup failed: " + t.getMessage(), t);
        }
        scheduleNext();
    }

    /** 丢弃堆顶已失效（被覆盖/已移除）的条目。 */
    private Entry peekValidLocked() {
        while (true) {
            Entry head = heap.peek();
            if (head == null) {
                return null;
            }
            Long current = expiries.get(head.key);
            if (current != null && current == head.expireAt) {
                return head;
            }
            heap.poll();
        }
    }

    private void rebuildHeapLocked() {
        heap.clear();
        for (Map.Entry<String, Long> entry : expiries.entrySet()) {
            heap.add(new Entry(entry.getKey(), entry.getValue()));
        }
    }

    private static void logError(String message, Throwable t) {
        try {
            android.util.Log.e("Registry", message, t);
        } catch (RuntimeException ignored) {
            // unit test stub
        }
    }

    private static final class Entry {
        final String key;
        final long expireAt;

        Entry(String key, long expireAt) {
            this.key = key;
            this.expireAt = expireAt;
        }
    }

    // ------------------------------------------------------------------ codec

    /**
     * 编码 V4 扩展段：{@code version(4) count(4) { nameLen(4) name(utf8) expireAt(8) }*}。
     * <p>空 map 返回空数组（文件里 metaLength=0）。
     */
    static byte[] encode(Map<String, Long> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return new byte[0];
        }
        Map<String, Long> sorted = new TreeMap<>();
        for (Map.Entry<String, Long> entry : metadata.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                sorted.put(entry.getKey(), entry.getValue());
            }
        }
        if (sorted.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many TTL entries: " + sorted.size());
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeInt(out, META_VERSION);
        writeInt(out, sorted.size());
        for (Map.Entry<String, Long> entry : sorted.entrySet()) {
            byte[] name = entry.getKey().getBytes(StandardCharsets.UTF_8);
            writeInt(out, name.length);
            out.write(name, 0, name.length);
            long expireAt = entry.getValue();
            out.write((int) (expireAt >>> 56) & 0xFF);
            out.write((int) (expireAt >>> 48) & 0xFF);
            out.write((int) (expireAt >>> 40) & 0xFF);
            out.write((int) (expireAt >>> 32) & 0xFF);
            out.write((int) (expireAt >>> 24) & 0xFF);
            out.write((int) (expireAt >>> 16) & 0xFF);
            out.write((int) (expireAt >>> 8) & 0xFF);
            out.write((int) expireAt & 0xFF);
        }
        return out.toByteArray();
    }

    /** 解码 V4 扩展段；结构异常抛 {@link FileCorruptedException} 以触发主文件回退逻辑。 */
    static Map<String, Long> decode(byte[] data, String sourceName) {
        Map<String, Long> result = new HashMap<>();
        if (data == null || data.length == 0) {
            return result;
        }
        if (data.length < 8) {
            throw corrupt(sourceName, "metadata section too short: " + data.length);
        }
        ByteBuffer buf = ByteBuffer.wrap(data);
        int version = buf.getInt();
        if (version != META_VERSION) {
            throw corrupt(sourceName, "unsupported metadata version: " + version);
        }
        int count = buf.getInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw corrupt(sourceName, "invalid metadata entry count: " + count);
        }
        for (int i = 0; i < count; i++) {
            if (buf.remaining() < 4) {
                throw corrupt(sourceName, "truncated metadata entry name length at " + i);
            }
            int nameLen = buf.getInt();
            if (nameLen < 0 || nameLen > buf.remaining() - 8) {
                throw corrupt(sourceName, "invalid metadata entry name length at " + i + ": " + nameLen);
            }
            byte[] nameBytes = new byte[nameLen];
            buf.get(nameBytes);
            long expireAt = buf.getLong();
            result.put(new String(nameBytes, StandardCharsets.UTF_8), expireAt);
        }
        if (buf.hasRemaining()) {
            throw corrupt(sourceName, "trailing bytes in metadata section: " + buf.remaining());
        }
        return result;
    }

    private static FileCorruptedException corrupt(String sourceName, String detail) {
        return new FileCorruptedException(
                "Corrupt TTL metadata in " + sourceName + ": " + detail,
                sourceName, "valid metadata", detail, "load");
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }
}
