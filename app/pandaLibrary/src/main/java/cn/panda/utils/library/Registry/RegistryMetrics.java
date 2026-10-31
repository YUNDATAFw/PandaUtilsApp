package cn.panda.utils.library.Registry;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * P3-6: 进程内运行指标（零第三方依赖）。
 *
 * <p>采集内容：
 * <ul>
 *   <li>读/写次数、缓存命中/回源/未找到次数与命中率；</li>
 *   <li>读/写耗时 P50 / P99 / 最大值，用固定桶直方图计算（桶边界见
 *       {@link #BUCKET_BOUNDS_MICROS}，最后一个桶为溢出桶）；</li>
 *   <li>compact 次数、总耗时、单次最大/最近耗时；</li>
 *   <li>主文件 / redo / WAL 大小、key 数、undo/redo 深度、存储版本。</li>
 * </ul>
 *
 * <p><b>线程安全</b>：所有计数用原子变量累加，读取 {@link #snapshot()} 无锁；
 * 快照与采集并发时各字段之间可能存在微小的时间差，但每个字段自身单调递增。
 *
 * <p><b>开销</b>：热路径只有一次 {@code System.nanoTime()} + 一两次原子自增，
 * 不分配对象；直方图只在 {@code snapshot()} 时遍历。
 *
 * <p>与 Micrometer 的桥接见 {@link RegistryMetricsMicrometer}（编译期可选依赖）。
 */
public final class RegistryMetrics {

    /**
     * 直方图桶上界（微秒）。最后一个桶之后还有一个「溢出桶」，
     * 统计所有大于最后一个上界的样本。
     */
    static final long[] BUCKET_BOUNDS_MICROS = {
            50, 100, 250, 500,
            1_000, 2_500, 5_000, 10_000,
            25_000, 50_000, 100_000, 250_000,
            500_000, 1_000_000, 2_500_000, 5_000_000, 10_000_000
    };

    /** 溢出桶的哨兵值：{@code snapshot()} 中 P50/P99 返回它表示「大于 10s」。 */
    public static final long OVERFLOW_MICROS = -1L;

    private static final int BUCKET_COUNT = BUCKET_BOUNDS_MICROS.length + 1;

    private final AtomicLong readCount = new AtomicLong();
    private final AtomicLong memtableHitCount = new AtomicLong();
    private final AtomicLong diskReadCount = new AtomicLong();
    private final AtomicLong notFoundCount = new AtomicLong();
    private final AtomicLong writeCount = new AtomicLong();

    private final AtomicLongArray readBuckets = new AtomicLongArray(BUCKET_COUNT);
    private final AtomicLongArray writeBuckets = new AtomicLongArray(BUCKET_COUNT);
    private final AtomicLong readMaxMicros = new AtomicLong();
    private final AtomicLong writeMaxMicros = new AtomicLong();

    private final AtomicLong compactCount = new AtomicLong();
    private final AtomicLong compactTotalNanos = new AtomicLong();
    private final AtomicLong compactMaxNanos = new AtomicLong();
    private final AtomicLong compactLastNanos = new AtomicLong();

    // ------------------------------------------------------------- recording API

    void recordRead(long durationNanos) {
        readCount.incrementAndGet();
        recordLatency(readBuckets, readMaxMicros, durationNanos);
    }

    void recordMemtableHit() {
        memtableHitCount.incrementAndGet();
    }

    void recordDiskRead() {
        diskReadCount.incrementAndGet();
    }

    void recordNotFound() {
        notFoundCount.incrementAndGet();
    }

    void recordWrite(long durationNanos) {
        writeCount.incrementAndGet();
        recordLatency(writeBuckets, writeMaxMicros, durationNanos);
    }

    void recordCompact(long durationNanos) {
        compactCount.incrementAndGet();
        compactTotalNanos.addAndGet(durationNanos);
        compactLastNanos.set(durationNanos);
        compactMaxNanos.accumulateAndGet(durationNanos, Math::max);
    }

    private static void recordLatency(AtomicLongArray buckets, AtomicLong maxMicros, long nanos) {
        long micros = nanos <= 0 ? 1L : (nanos + 999L) / 1_000L;
        int index = BUCKET_BOUNDS_MICROS.length;
        for (int i = 0; i < BUCKET_BOUNDS_MICROS.length; i++) {
            if (micros <= BUCKET_BOUNDS_MICROS[i]) {
                index = i;
                break;
            }
        }
        buckets.incrementAndGet(index);
        maxMicros.accumulateAndGet(micros, Math::max);
    }

    // -------------------------------------------------------------------- reset

    /** 清零所有计数与直方图；不影响 Registry 中的真实数据。 */
    public void reset() {
        readCount.set(0);
        memtableHitCount.set(0);
        diskReadCount.set(0);
        notFoundCount.set(0);
        writeCount.set(0);
        readMaxMicros.set(0);
        writeMaxMicros.set(0);
        for (int i = 0; i < BUCKET_COUNT; i++) {
            readBuckets.set(i, 0);
            writeBuckets.set(i, 0);
        }
        compactCount.set(0);
        compactTotalNanos.set(0);
        compactMaxNanos.set(0);
        compactLastNanos.set(0);
    }

    // ----------------------------------------------------------------- snapshot

    /**
     * 只含计数器/耗时的快照；文件大小等「外部 gauge」字段为 {@code -1}。
     * <p>普通调用方应使用 {@link Registry#getMetrics()}，它会补齐 gauge。
     */
    public Snapshot snapshot() {
        return snapshot(-1L, -1L, -1L, -1, -1, -1, -1);
    }

    /**
     * 生成一份不可变快照。
     *
     * @param fileSizeBytes   主文件字节数，未知传 {@code -1}
     * @param redoLogSizeBytes redo 文件字节数，未知传 {@code -1}
     * @param walSizeBytes    WAL 文件字节数，未知传 {@code -1}
     * @param keyCount        当前 key 数，未知传 {@code -1}
     * @param undoCount       undo 深度，未知传 {@code -1}
     * @param redoCount       redo 深度，未知传 {@code -1}
     * @param storageVersion  当前存储版本，未知传 {@code -1}
     */
    public Snapshot snapshot(long fileSizeBytes, long redoLogSizeBytes, long walSizeBytes,
                             int keyCount, int undoCount, int redoCount, int storageVersion) {
        long reads = readCount.get();
        long hits = memtableHitCount.get();
        long disk = diskReadCount.get();
        long notFound = notFoundCount.get();
        long readMax = readMaxMicros.get();
        long writeMax = writeMaxMicros.get();
        return new Snapshot(
                reads, hits, disk, notFound,
                capPercentile(percentile(readBuckets, reads, 50d), readMax),
                capPercentile(percentile(readBuckets, reads, 99d), readMax),
                readMax,
                writeCount.get(),
                capPercentile(percentile(writeBuckets, writeCount.get(), 50d), writeMax),
                capPercentile(percentile(writeBuckets, writeCount.get(), 99d), writeMax),
                writeMax,
                compactCount.get(),
                compactTotalNanos.get() / 1_000_000L,
                compactMaxNanos.get() / 1_000_000L,
                compactLastNanos.get() / 1_000_000L,
                fileSizeBytes, redoLogSizeBytes, walSizeBytes,
                keyCount, undoCount, redoCount, storageVersion);
    }

    /**
     * 直方图返回的是桶上界，可能大于实际观测到的最大值（例如最大值 60µs 落在 100µs 桶）。
     * 这里用精确最大值封顶，保证 {@code P50/P99 <= max} 恒成立。
     */
    private static long capPercentile(long percentileMicros, long maxMicros) {
        if (percentileMicros == OVERFLOW_MICROS) {
            return OVERFLOW_MICROS;
        }
        return maxMicros > 0 ? Math.min(percentileMicros, maxMicros) : percentileMicros;
    }

    private static long percentile(AtomicLongArray buckets, long total, double percentile) {
        if (total <= 0) {
            return 0L;
        }
        long rank = Math.max(1L, (long) Math.ceil(total * percentile / 100d));
        long cumulative = 0L;
        for (int i = 0; i < BUCKET_BOUNDS_MICROS.length; i++) {
            cumulative += buckets.get(i);
            if (cumulative >= rank) {
                return BUCKET_BOUNDS_MICROS[i];
            }
        }
        return OVERFLOW_MICROS;
    }

    /** P3-6: 不可变指标快照。所有耗时单位均为微秒（compact 的 total/max/last 为毫秒）。 */
    public static final class Snapshot {
        private final long readCount;
        private final long memtableHitCount;
        private final long diskReadCount;
        private final long notFoundCount;
        private final long readLatencyP50Micros;
        private final long readLatencyP99Micros;
        private final long readLatencyMaxMicros;
        private final long writeCount;
        private final long writeLatencyP50Micros;
        private final long writeLatencyP99Micros;
        private final long writeLatencyMaxMicros;
        private final long compactCount;
        private final long compactTotalMillis;
        private final long compactMaxMillis;
        private final long compactLastMillis;
        private final long fileSizeBytes;
        private final long redoLogSizeBytes;
        private final long walSizeBytes;
        private final int keyCount;
        private final int undoCount;
        private final int redoCount;
        private final int storageVersion;

        Snapshot(long readCount, long memtableHitCount, long diskReadCount, long notFoundCount,
                 long readLatencyP50Micros, long readLatencyP99Micros, long readLatencyMaxMicros,
                 long writeCount,
                 long writeLatencyP50Micros, long writeLatencyP99Micros, long writeLatencyMaxMicros,
                 long compactCount, long compactTotalMillis, long compactMaxMillis,
                 long compactLastMillis,
                 long fileSizeBytes, long redoLogSizeBytes, long walSizeBytes,
                 int keyCount, int undoCount, int redoCount, int storageVersion) {
            this.readCount = readCount;
            this.memtableHitCount = memtableHitCount;
            this.diskReadCount = diskReadCount;
            this.notFoundCount = notFoundCount;
            this.readLatencyP50Micros = readLatencyP50Micros;
            this.readLatencyP99Micros = readLatencyP99Micros;
            this.readLatencyMaxMicros = readLatencyMaxMicros;
            this.writeCount = writeCount;
            this.writeLatencyP50Micros = writeLatencyP50Micros;
            this.writeLatencyP99Micros = writeLatencyP99Micros;
            this.writeLatencyMaxMicros = writeLatencyMaxMicros;
            this.compactCount = compactCount;
            this.compactTotalMillis = compactTotalMillis;
            this.compactMaxMillis = compactMaxMillis;
            this.compactLastMillis = compactLastMillis;
            this.fileSizeBytes = fileSizeBytes;
            this.redoLogSizeBytes = redoLogSizeBytes;
            this.walSizeBytes = walSizeBytes;
            this.keyCount = keyCount;
            this.undoCount = undoCount;
            this.redoCount = redoCount;
            this.storageVersion = storageVersion;
        }

        /** 读操作总次数（{@code get}/{@code list}/{@code exists} 等读锁入口）。 */
        public long getReadCount() {
            return readCount;
        }

        /** {@code get()} 命中内存表的次数。 */
        public long getMemtableHitCount() {
            return memtableHitCount;
        }

        /** {@code get()} 回源到主文件读取的次数。 */
        public long getDiskReadCount() {
            return diskReadCount;
        }

        /** {@code get()} 找不到 key 的次数（不计入命中率分母）。 */
        public long getNotFoundCount() {
            return notFoundCount;
        }

        /**
         * 缓存命中率：[0,1]，{@code memtableHit / (memtableHit + diskRead)}；
         * 没有有效查询时返回 {@code 0}。
         */
        public double getHitRate() {
            long total = memtableHitCount + diskReadCount;
            return total == 0 ? 0d : (double) memtableHitCount / total;
        }

        /** 成功的顶层写操作次数（set/delete/事务提交/导入/compact 等各算一次）。 */
        public long getWriteCount() {
            return writeCount;
        }

        /** 读耗时 P50；{@link #OVERFLOW_MICROS} 表示超过最大桶（>10s）。 */
        public long getReadLatencyP50Micros() {
            return readLatencyP50Micros;
        }

        /** 读耗时 P99；{@link #OVERFLOW_MICROS} 表示超过最大桶（>10s）。 */
        public long getReadLatencyP99Micros() {
            return readLatencyP99Micros;
        }

        /** 读耗时精确最大值（微秒）。 */
        public long getReadLatencyMaxMicros() {
            return readLatencyMaxMicros;
        }

        /** 写耗时 P50；{@link #OVERFLOW_MICROS} 表示超过最大桶（>10s）。 */
        public long getWriteLatencyP50Micros() {
            return writeLatencyP50Micros;
        }

        /** 写耗时 P99；{@link #OVERFLOW_MICROS} 表示超过最大桶（>10s）。 */
        public long getWriteLatencyP99Micros() {
            return writeLatencyP99Micros;
        }

        /** 写耗时精确最大值（微秒）。 */
        public long getWriteLatencyMaxMicros() {
            return writeLatencyMaxMicros;
        }

        /** 已完成的 compact 次数（同步 + 后台）。 */
        public long getCompactCount() {
            return compactCount;
        }

        /** compact 累计耗时（毫秒）。 */
        public long getCompactTotalMillis() {
            return compactTotalMillis;
        }

        /** 单次 compact 最大耗时（毫秒）。 */
        public long getCompactMaxMillis() {
            return compactMaxMillis;
        }

        /** 最近一次 compact 耗时（毫秒）。 */
        public long getCompactLastMillis() {
            return compactLastMillis;
        }

        /** 主文件字节数；未知时为 {@code -1}。 */
        public long getFileSizeBytes() {
            return fileSizeBytes;
        }

        /** redo 文件字节数；未知时为 {@code -1}。 */
        public long getRedoLogSizeBytes() {
            return redoLogSizeBytes;
        }

        /** WAL 文件字节数；未知时为 {@code -1}。 */
        public long getWalSizeBytes() {
            return walSizeBytes;
        }

        /** 当前 key 数；未知时为 {@code -1}。 */
        public int getKeyCount() {
            return keyCount;
        }

        /** undo 深度；未知时为 {@code -1}。 */
        public int getUndoCount() {
            return undoCount;
        }

        /** redo 深度；未知时为 {@code -1}。 */
        public int getRedoCount() {
            return redoCount;
        }

        /** 当前存储布局版本（V3/V4）；未知时为 {@code -1}。 */
        public int getStorageVersion() {
            return storageVersion;
        }

        @Override
        public String toString() {
            return "RegistryMetrics{reads=" + readCount
                    + ", hits=" + memtableHitCount
                    + ", diskReads=" + diskReadCount
                    + ", notFound=" + notFoundCount
                    + ", hitRate=" + String.format(java.util.Locale.US, "%.3f", getHitRate())
                    + ", writes=" + writeCount
                    + ", readP50us=" + readLatencyP50Micros
                    + ", readP99us=" + readLatencyP99Micros
                    + ", writeP50us=" + writeLatencyP50Micros
                    + ", writeP99us=" + writeLatencyP99Micros
                    + ", compacts=" + compactCount
                    + ", compactTotalMs=" + compactTotalMillis
                    + ", fileBytes=" + fileSizeBytes
                    + ", redoBytes=" + redoLogSizeBytes
                    + ", walBytes=" + walSizeBytes
                    + ", keys=" + keyCount
                    + ", undo=" + undoCount
                    + ", redo=" + redoCount
                    + ", storageVersion=" + storageVersion + '}';
        }
    }
}
