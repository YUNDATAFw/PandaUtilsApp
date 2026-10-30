package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3 P3-3: 变更监听/订阅。
 *
 * <p>覆盖：事件字段完整性、锁外回调、前缀过滤、批量合并、事务 txId、
 * 回调异常隔离、undo/redo、retype 与关系事件。
 */
public class ChangeListenerTest {

    private static final String NAME = "events";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-events").toFile();
        access = new LocalFileAccess(dir);
    }

    @After
    public void tearDown() {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    private RegistrySettings settings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false);
    }

    private Registry open() {
        return new Registry(NAME, access, settings());
    }

    private Registry openWithUndo() {
        return new Registry(NAME, access, RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(true));
    }

    /** 记录事件的测试监听器。 */
    private static final class Recorder implements ChangeListener {
        final List<RegistryEvent> events = new ArrayList<>();
        final List<List<RegistryEvent>> batches = new ArrayList<>();
        final AtomicInteger callbacks = new AtomicInteger();

        @Override
        public void onChange(RegistryEvent event) {
            events.add(event);
            callbacks.incrementAndGet();
        }

        @Override
        public void onBatch(List<RegistryEvent> batch) {
            batches.add(new ArrayList<>(batch));
            ChangeListener.super.onBatch(batch);
        }

        void clear() {
            events.clear();
            batches.clear();
            callbacks.set(0);
        }
    }

    // -------------------------------------------------------------- basic set

    @Test
    public void set_emits_event_with_old_and_new_value() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            registry.set("a", 1L);
            registry.set("a", 2L);

            assertEquals(2, recorder.events.size());

            RegistryEvent first = recorder.events.get(0);
            assertEquals(RegistryEvent.Type.SET, first.getType());
            assertEquals("a", first.getKey());
            assertNull(first.getOldValue());
            assertEquals(1, ((Number) first.getNewValue()).intValue());
            assertEquals(0, first.getTxId());
            assertTrue(first.getTimestamp() > 0L);

            RegistryEvent second = recorder.events.get(1);
            assertEquals(1, ((Number) second.getOldValue()).intValue());
            assertEquals(2, ((Number) second.getNewValue()).intValue());
            assertTrue("seq 必须单调递增", second.getSeq() > first.getSeq());
        } finally {
            registry.close();
        }
    }

    @Test
    public void single_set_is_delivered_as_one_event_batch() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            registry.set("a", 1L);
            assertEquals(1, recorder.batches.size());
            assertEquals(1, recorder.batches.get(0).size());
        } finally {
            registry.close();
        }
    }

    @Test
    public void delete_emits_old_value() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        try {
            registry.set("a", "x");
            registry.addChangeListener(recorder);
            registry.delete("a");

            assertEquals(1, recorder.events.size());
            RegistryEvent event = recorder.events.get(0);
            assertEquals(RegistryEvent.Type.DELETE, event.getType());
            assertEquals("a", event.getKey());
            assertEquals("x", event.getOldValue());
            assertNull(event.getNewValue());
        } finally {
            registry.close();
        }
    }

    @Test
    public void missing_delete_is_a_noop_and_emits_nothing() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            registry.delete("missing");
            assertTrue(recorder.events.isEmpty());
        } finally {
            registry.close();
        }
    }

    // ------------------------------------------------------------- lock safety

    @Test
    public void listener_runs_without_holding_the_write_lock() {
        Registry registry = open();
        final List<String> calls = new ArrayList<>();
        final boolean[] reentered = {false};

        registry.addChangeListener(event -> {
            // 若回调仍在写锁内，这里对另一个 key 的写会死锁或抛异常
            calls.add(registry.getString("a"));
            if (!reentered[0]) {
                reentered[0] = true;
                registry.set("b", "from-listener");
            }
        });

        try {
            registry.set("a", "x");
            assertEquals("x", calls.get(0));
            assertEquals("from-listener", registry.get("b"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void listener_exception_is_isolated() {
        Registry registry = open();
        final List<String> seen = new ArrayList<>();

        registry.addChangeListener(event -> {
            throw new IllegalStateException("boom");
        });
        registry.addChangeListener(event -> seen.add(event.getKey()));

        try {
            registry.set("a", 1L); // 不能因为第一个监听器抛异常而失败
            assertEquals("1", String.valueOf(((Number) registry.get("a")).intValue()));
            assertEquals(1, seen.size());
            assertEquals("a", seen.get(0));
        } finally {
            registry.close();
        }
    }

    // -------------------------------------------------------- prefix filtering

    @Test
    public void prefix_filter_only_delivers_matching_keys() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener("user.", recorder);
        try {
            registry.set("user.name", "panda");
            registry.set("app.name", "other");
            registry.set("user.age", 3L);

            assertEquals(2, recorder.events.size());
            assertEquals("user.name", recorder.events.get(0).getKey());
            assertEquals("user.age", recorder.events.get(1).getKey());
        } finally {
            registry.close();
        }
    }

    @Test
    public void removing_listener_stops_delivery() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            registry.set("a", 1L);
            assertEquals(1, registry.getChangeListenerCount());
            assertTrue(registry.removeChangeListener(recorder));
            assertFalse(registry.removeChangeListener(recorder));

            registry.set("a", 2L);
            assertEquals(1, recorder.events.size());
        } finally {
            registry.close();
        }
    }

    @Test
    public void close_clears_listener_registrations() {
        Registry registry = open();
        registry.addChangeListener(event -> { });
        registry.close();
        assertEquals(0, registry.getChangeListenerCount());
    }

    // ------------------------------------------------------------ transactions

    @Test
    public void transaction_emits_one_batch_with_shared_txid() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            registry.set("c", 3L);
            recorder.clear();

            Transaction tx = registry.beginTransaction();
            tx.set("a", 1L);
            tx.set("b", 2L);
            tx.delete("c");
            tx.commit();

            assertEquals("整个事务只投递一次 onBatch", 1, recorder.batches.size());
            assertEquals(3, recorder.events.size());
            for (RegistryEvent event : recorder.events) {
                assertEquals(tx.getTxId(), event.getTxId());
                assertTrue(event.getTxId() > 0);
            }
            assertEquals(RegistryEvent.Type.DELETE, recorder.events.get(2).getType());
        } finally {
            registry.close();
        }
    }

    @Test
    public void failed_transaction_emits_nothing() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            Transaction tx = registry.beginTransaction();
            tx.set("a", 1L);
            tx.set("bad", new Object());
            try {
                tx.commit();
                fail("Expected InvalidTypeError");
            } catch (cn.panda.utils.library.Registry.exceptions.InvalidTypeError expected) {
                // expected
            }

            assertTrue("回滚的事务不应投递事件", recorder.events.isEmpty());
            assertFalse(registry.exists("a"));
        } finally {
            registry.close();
        }
    }

    // ---------------------------------------------------------------- retype

    @Test
    public void retype_emits_set_event() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        try {
            registry.set("a", "text");
            registry.addChangeListener(recorder);
            registry.retype("a", Serializer.LIST);

            assertEquals(1, recorder.events.size());
            RegistryEvent event = recorder.events.get(0);
            assertEquals(RegistryEvent.Type.SET, event.getType());
            assertEquals("text", event.getOldValue());
            assertTrue(event.getNewValue() instanceof List);
        } finally {
            registry.close();
        }
    }

    @Test
    public void retype_to_null_default_emits_delete_event() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        try {
            registry.set("a", "text");
            registry.addChangeListener(recorder);
            registry.retype("a", Serializer.LIST, null);

            assertEquals(1, recorder.events.size());
            assertEquals(RegistryEvent.Type.DELETE, recorder.events.get(0).getType());
            assertFalse(registry.exists("a"));
        } finally {
            registry.close();
        }
    }

    // --------------------------------------------------------------- relations

    @Test
    public void relation_changes_emit_link_and_unlink() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        try {
            registry.set("a", 1L);
            registry.set("b", 2L);
            registry.addChangeListener(recorder);

            registry.link("a", "b");
            RegistryEvent link = recorder.events.get(0);
            assertEquals(RegistryEvent.Type.LINK, link.getType());
            assertEquals("a", link.getKey());
            assertEquals("b", link.getNewValue());

            recorder.clear();
            registry.dissociateRef("a", "b");
            RegistryEvent unlink = recorder.events.get(0);
            assertEquals(RegistryEvent.Type.UNLINK, unlink.getType());
            assertEquals("a", unlink.getKey());
            assertEquals("b", unlink.getNewValue());
        } finally {
            registry.close();
        }
    }

    // --------------------------------------------------------------- undo/redo

    @Test
    public void undo_and_redo_emit_data_events() {
        Registry registry = openWithUndo();
        Recorder recorder = new Recorder();
        try {
            registry.set("a", 1L);
            registry.set("a", 2L);
            registry.addChangeListener(recorder);

            registry.undo();
            assertEquals(1, recorder.events.size());
            RegistryEvent undoEvent = recorder.events.get(0);
            assertEquals(RegistryEvent.Type.SET, undoEvent.getType());
            assertEquals(2, ((Number) undoEvent.getOldValue()).intValue());
            assertEquals(1, ((Number) undoEvent.getNewValue()).intValue());

            recorder.clear();
            registry.redo();
            assertEquals(1, recorder.events.size());
            RegistryEvent redoEvent = recorder.events.get(0);
            assertEquals(1, ((Number) redoEvent.getOldValue()).intValue());
            assertEquals(2, ((Number) redoEvent.getNewValue()).intValue());
        } finally {
            registry.close();
        }
    }

    @Test
    public void create_does_not_emit_internal_class_bookkeeping_events() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        registry.addChangeListener(recorder);
        try {
            registry.create("Foo");
            assertTrue("create() 的临时 key 不应产生事件", recorder.events.isEmpty());
        } finally {
            registry.close();
        }
    }

    @Test
    public void listener_registrations_are_independent() {
        Registry registry = open();
        Recorder first = new Recorder();
        Recorder second = new Recorder();
        try {
            registry.addChangeListener(first);
            registry.addChangeListener("user.", second);
            registry.set("app.x", 1L);

            assertEquals(1, first.events.size());
            assertTrue(second.events.isEmpty());
        } finally {
            registry.close();
        }
    }
}
