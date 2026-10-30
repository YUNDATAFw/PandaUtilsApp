package cn.panda.utils.library.Registry;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

/**
 * P3-6: 把 {@link RegistryMetrics} 暴露为 Micrometer gauge。
 *
 * <p>本文件只依赖 {@code compileOnly} 的 micrometer-core：模块自身不在运行时强依赖
 * Micrometer，用不到时不会加载这个类，也不会增加 APK 体积；需要监控的集成方自行
 * {@code implementation("io.micrometer:micrometer-core")} 后调用 {@link #bind}。
 *
 * <p>用法：
 * <pre>{@code
 * Registry registry = new Registry("app", fileAccess, settings);
 * RegistryMetricsMicrometer.bind(meterRegistry, "panda.registry", registry::getMetrics);
 * }</pre>
 *
 * <p>所有 gauge 共用同一个 {@code registry} tag（取值是 Registry 名字），同一个
 * {@link MeterRegistry} 可以同时绑定多个 Registry 实例。
 *
 * <p>桶直方图的 P50/P99 直接以 gauge 形式导出；{@link RegistryMetrics#OVERFLOW_MICROS}
 * 会原样导出为 {@code -1}，表示样本落在最后一个溢出桶。
 */
public final class RegistryMetricsMicrometer {

    public static final String TAG_REGISTRY = "registry";

    private RegistryMetricsMicrometer() {
    }

    /** 绑定到默认前缀 {@code panda.registry}。 */
    public static void bind(MeterRegistry meterRegistry, Registry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Registry must not be null");
        }
        bind(meterRegistry, "panda.registry", registry.getRegistryName(), registry::getMetrics);
    }

    /** 绑定到默认前缀 {@code panda.registry}，自定义 tag 里的 registry 名称。 */
    public static void bind(MeterRegistry meterRegistry, String registryTag, Registry registry) {
        bind(meterRegistry, "panda.registry", registryTag, registry::getMetrics);
    }

    /**
     * @param meterRegistry Micrometer 注册表
     * @param prefix        指标名前缀，例如 {@code panda.registry}
     * @param registryTag   {@code registry} tag 的值（通常是 Registry 名）
     * @param source        指标快照来源，一般传 {@code registry::getMetrics}
     */
    public static void bind(MeterRegistry meterRegistry, String prefix, String registryTag,
                            Supplier<RegistryMetrics.Snapshot> source) {
        if (meterRegistry == null) {
            throw new IllegalArgumentException("MeterRegistry must not be null");
        }
        if (prefix == null || prefix.isEmpty()) {
            throw new IllegalArgumentException("Metric prefix must not be empty");
        }
        if (source == null) {
            throw new IllegalArgumentException("Snapshot source must not be null");
        }
        String tag = registryTag == null ? "" : registryTag;

        gauge(meterRegistry, prefix + ".reads", "Registry read operations", tag, source,
                RegistryMetrics.Snapshot::getReadCount);
        gauge(meterRegistry, prefix + ".reads.memtable.hit", "Reads served from memtable", tag, source,
                RegistryMetrics.Snapshot::getMemtableHitCount);
        gauge(meterRegistry, prefix + ".reads.disk", "Reads served from disk", tag, source,
                RegistryMetrics.Snapshot::getDiskReadCount);
        gauge(meterRegistry, prefix + ".reads.not.found", "Reads for missing keys", tag, source,
                RegistryMetrics.Snapshot::getNotFoundCount);
        gauge(meterRegistry, prefix + ".reads.hit.rate", "Memtable cache hit rate [0,1]", tag, source,
                RegistryMetrics.Snapshot::getHitRate);
        gauge(meterRegistry, prefix + ".writes", "Successful top-level write operations", tag, source,
                RegistryMetrics.Snapshot::getWriteCount);

        gauge(meterRegistry, prefix + ".reads.latency.p50", "Read latency P50 (microseconds)", tag, source,
                RegistryMetrics.Snapshot::getReadLatencyP50Micros);
        gauge(meterRegistry, prefix + ".reads.latency.p99", "Read latency P99 (microseconds)", tag, source,
                RegistryMetrics.Snapshot::getReadLatencyP99Micros);
        gauge(meterRegistry, prefix + ".reads.latency.max", "Read latency max (microseconds)", tag, source,
                RegistryMetrics.Snapshot::getReadLatencyMaxMicros);
        gauge(meterRegistry, prefix + ".writes.latency.p50", "Write latency P50 (microseconds)", tag, source,
                RegistryMetrics.Snapshot::getWriteLatencyP50Micros);
        gauge(meterRegistry, prefix + ".writes.latency.p99", "Write latency P99 (microseconds)", tag, source,
                RegistryMetrics.Snapshot::getWriteLatencyP99Micros);
        gauge(meterRegistry, prefix + ".writes.latency.max", "Write latency max (microseconds)", tag, source,
                RegistryMetrics.Snapshot::getWriteLatencyMaxMicros);

        gauge(meterRegistry, prefix + ".compact.count", "Completed compactions", tag, source,
                RegistryMetrics.Snapshot::getCompactCount);
        gauge(meterRegistry, prefix + ".compact.total", "Total compaction time (milliseconds)", tag, source,
                RegistryMetrics.Snapshot::getCompactTotalMillis);
        gauge(meterRegistry, prefix + ".compact.max", "Max compaction time (milliseconds)", tag, source,
                RegistryMetrics.Snapshot::getCompactMaxMillis);
        gauge(meterRegistry, prefix + ".compact.last", "Last compaction time (milliseconds)", tag, source,
                RegistryMetrics.Snapshot::getCompactLastMillis);

        gauge(meterRegistry, prefix + ".file.size", "Main registry file size (bytes)", tag, source,
                RegistryMetrics.Snapshot::getFileSizeBytes);
        gauge(meterRegistry, prefix + ".redo.size", "Redo log size (bytes)", tag, source,
                RegistryMetrics.Snapshot::getRedoLogSizeBytes);
        gauge(meterRegistry, prefix + ".wal.size", "Undo WAL size (bytes)", tag, source,
                RegistryMetrics.Snapshot::getWalSizeBytes);

        gauge(meterRegistry, prefix + ".keys", "Number of keys", tag, source,
                RegistryMetrics.Snapshot::getKeyCount);
        gauge(meterRegistry, prefix + ".undo.depth", "Undo depth", tag, source,
                RegistryMetrics.Snapshot::getUndoCount);
        gauge(meterRegistry, prefix + ".redo.depth", "Redo depth", tag, source,
                RegistryMetrics.Snapshot::getRedoCount);
        gauge(meterRegistry, prefix + ".storage.version", "Storage layout version", tag, source,
                RegistryMetrics.Snapshot::getStorageVersion);
    }

    private static void gauge(MeterRegistry meterRegistry, String name, String description,
                              String registryTag, Supplier<RegistryMetrics.Snapshot> source,
                              ToDoubleFunction<RegistryMetrics.Snapshot> extractor) {
        Gauge.builder(name, source, snapshot -> extractor.applyAsDouble(snapshot.get()))
                .description(description)
                .tag(TAG_REGISTRY, registryTag)
                .register(meterRegistry);
    }
}
