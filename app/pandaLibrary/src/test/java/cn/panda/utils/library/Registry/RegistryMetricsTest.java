package cn.panda.utils.library.Registry;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3 P3-6: 运行指标。
 *
 * <p>覆盖：读写计数、缓存命中率、P50/P99 直方图、compact 统计、文件大小 gauge、
 * 快照不可变性与 Micrometer 桥接。
 */
public class RegistryMetricsTest {

    private static final String NAME = "metrics-test";

    private File dir;
    private LocalFileAccess access;
    private final List<Registry> opened = new ArrayList<>();

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-metrics").toFile();
        access = new LocalFileAccess(dir);
    }

    @After
    public void tearDown() {
        for (Registry registry : opened) {
            try {
                registry.close();
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
        opened.clear();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    private Registry open() {
        Registry registry = new Registry(NAME, access, RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setTtlCleanupEnabled(false));
        opened.add(registry);
        registry.resetMetrics();
        return registry;
    }

    @Test
    public void reads_report_memtable_hits_disk_reads_and_misses() {
        Registry registry = open();
        registry.setString("k", "v");

        registry.get("k");          // memtable hit
        registry.get("k");          // memtable hit
        registry.get("missing");    // not found
        registry.compact();         // clears memtable
        registry.get("k");          // disk read

        RegistryMetrics.Snapshot snapshot = registry.getMetrics();
        assertEquals(2, snapshot.getMemtableHitCount());
        assertEquals(1, snapshot.getDiskReadCount());
        assertEquals(1, snapshot.getNotFoundCount());
        assertTrue(snapshot.getReadCount() >= 4);
        assertEquals(2d / 3d, snapshot.getHitRate(), 1e-9);
    }

    @Test
    public void writes_are_counted_once_per_top_level_operation() {
        Registry registry = open();

        registry.setString("a", "1");
        assertEquals(1, registry.getMetrics().getWriteCount());

        registry.setString("b", "2");
        registry.setString("a", "3");
        assertEquals(3, registry.getMetrics().getWriteCount());

        registry.delete("b");
        assertEquals(4, registry.getMetrics().getWriteCount());
    }

    @Test
    public void failed_write_is_not_counted() {
        Registry registry = open();
        try {
            registry.set("bad..key", "v");
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        assertEquals(0, registry.getMetrics().getWriteCount());
    }

    @Test
    public void latency_histogram_reports_monotonic_percentiles() {
        Registry registry = open();
        for (int i = 0; i < 50; i++) {
            registry.setString("k" + i, "value-" + i);
        }
        for (int i = 0; i < 50; i++) {
            registry.get("k" + i);
        }

        RegistryMetrics.Snapshot snapshot = registry.getMetrics();
        assertTrue(snapshot.getReadLatencyP50Micros() > 0);
        assertTrue(snapshot.getReadLatencyP99Micros() > 0);
        assertTrue(snapshot.getReadLatencyMaxMicros() > 0);
        assertTrue(snapshot.getWriteLatencyP50Micros() > 0);
        assertTrue(snapshot.getWriteLatencyP99Micros() > 0);
        assertTrue(snapshot.getWriteLatencyMaxMicros() > 0);
        if (snapshot.getReadLatencyP50Micros() != RegistryMetrics.OVERFLOW_MICROS
                && snapshot.getReadLatencyP99Micros() != RegistryMetrics.OVERFLOW_MICROS) {
            assertTrue(snapshot.getReadLatencyP50Micros()
                    <= snapshot.getReadLatencyP99Micros());
            assertTrue("P99 不应超过精确最大值",
                    snapshot.getReadLatencyP99Micros()
                            <= snapshot.getReadLatencyMaxMicros());
        }
        assertTrue(snapshot.getWriteLatencyMaxMicros()
                >= snapshot.getWriteLatencyP50Micros());
        assertTrue("写 P99 不应超过精确最大值",
                snapshot.getWriteLatencyP99Micros()
                        <= snapshot.getWriteLatencyMaxMicros());
    }

    @Test
    public void file_sizes_keys_and_version_are_reported() {
        Registry registry = open();
        registry.setString("k", "v");
        registry.save();

        RegistryMetrics.Snapshot snapshot = registry.getMetrics();
        assertEquals(1, snapshot.getKeyCount());
        assertTrue("主文件应已落盘: " + snapshot, snapshot.getFileSizeBytes() > 0);
        assertTrue(snapshot.getRedoLogSizeBytes() >= 0);
        assertTrue(snapshot.getWalSizeBytes() >= 0);
        assertTrue(snapshot.getStorageVersion() >= FileBackend.VERSION);
    }

    @Test
    public void compact_is_counted_with_duration() {
        Registry registry = open();
        for (int i = 0; i < 40; i++) {
            registry.setString("k" + i, "0123456789abcdef");
        }
        for (int i = 0; i < 40; i++) {
            registry.setString("k" + i, "x");
        }
        registry.compact();

        RegistryMetrics.Snapshot snapshot = registry.getMetrics();
        assertEquals(1, snapshot.getCompactCount());
        assertTrue(snapshot.getCompactTotalMillis() >= 0);
        assertTrue(snapshot.getCompactMaxMillis() >= snapshot.getCompactLastMillis());
    }

    @Test
    public void explicit_compact_counts_even_without_auto_compact() {
        Registry registry = new Registry(NAME, access, RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setTtlCleanupEnabled(false)
                .setAutoCompact(false));
        opened.add(registry);

        registry.setString("a", "1");
        registry.compact();
        assertEquals(1, registry.getMetrics().getCompactCount());
    }

    @Test
    public void snapshot_is_immutable() {
        Registry registry = open();
        registry.setString("a", "1");
        registry.get("a");

        RegistryMetrics.Snapshot first = registry.getMetrics();
        long writes = first.getWriteCount();
        long hits = first.getMemtableHitCount();

        registry.setString("b", "2");
        registry.get("b");

        assertEquals(writes, first.getWriteCount());
        assertEquals(hits, first.getMemtableHitCount());
        assertEquals(1, first.getKeyCount());
        assertEquals(2, registry.getMetrics().getKeyCount());
    }

    @Test
    public void reset_clears_counters_but_not_data() {
        Registry registry = open();
        registry.setString("a", "1");
        registry.get("a");
        assertTrue(registry.getMetrics().getWriteCount() > 0);

        registry.resetMetrics();
        RegistryMetrics.Snapshot snapshot = registry.getMetrics();
        assertEquals(0, snapshot.getReadCount());
        assertEquals(0, snapshot.getWriteCount());
        assertEquals(0, snapshot.getCompactCount());
        assertEquals("1", registry.getString("a"));
    }

    @Test
    public void polling_metrics_does_not_inflate_reads() {
        Registry registry = open();
        registry.setString("a", "1");
        long before = registry.getMetrics().getReadCount();
        for (int i = 0; i < 10; i++) {
            registry.getMetrics();
        }
        assertEquals(before, registry.getMetrics().getReadCount());
    }

    @Test
    public void micrometer_binding_exports_gauges() {
        Registry registry = open();
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        RegistryMetricsMicrometer.bind(meters, "test.registry", registry.getRegistryName(),
                registry::getMetrics);

        registry.setString("a", "1");
        registry.get("a");

        assertEquals(1d, meters.get("test.registry.keys").gauge().value(), 0d);
        assertEquals(1d, meters.get("test.registry.writes").gauge().value(), 0d);
        assertEquals(1d, meters.get("test.registry.reads.memtable.hit").gauge().value(), 0d);
        assertEquals(1d, meters.get("test.registry.reads.hit.rate").gauge().value(), 0d);
        assertNotNull(meters.get("test.registry.file.size").gauge());
        assertEquals(NAME, meters.get("test.registry.keys").gauge()
                .getId().getTag(RegistryMetricsMicrometer.TAG_REGISTRY));
        assertEquals(23, meters.getMeters().size());
    }
}
