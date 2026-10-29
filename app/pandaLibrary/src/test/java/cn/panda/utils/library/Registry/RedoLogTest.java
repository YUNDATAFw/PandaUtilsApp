package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** P2-1: redo log 的追加、回放、尾部截断、checkpoint 清理与去重压缩。 */
public class RedoLogTest {

    private static final String NAME = "redo.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-redo").toFile();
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

    /** 记录回放结果，后写覆盖先写。 */
    private static final class Recorder implements RedoLog.Applier {
        final Map<String, byte[]> values = new LinkedHashMap<>();
        byte[] relations;
        final List<String> events = new ArrayList<>();

        @Override
        public void upsert(String key, int typeId, byte[] data) {
            values.put(key, data);
            events.add("upsert:" + key);
        }

        @Override
        public void delete(String key) {
            values.remove(key);
            events.add("delete:" + key);
        }

        @Override
        public void relations(byte[] encoded) {
            relations = encoded;
            events.add("relations");
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void append_and_replay_roundtrip() throws Exception {
        RedoLog log = RedoLog.open(NAME, access);
        log.appendUpsert("a", Serializer.STRING, bytes("1"));
        log.appendUpsert("b", Serializer.STRING, bytes("2"));
        log.appendDelete("a");

        RedoLog reopened = RedoLog.open(NAME, access);
        assertEquals(3, reopened.size());
        assertEquals(3, reopened.getLastSeq());

        Recorder recorder = new Recorder();
        reopened.apply(recorder);
        assertFalse(recorder.values.containsKey("a"));
        assertArrayEquals(bytes("2"), recorder.values.get("b"));
    }

    @Test
    public void truncated_tail_is_dropped_but_earlier_records_survive() throws Exception {
        RedoLog log = RedoLog.open(NAME, access);
        log.appendUpsert("a", Serializer.STRING, bytes("1"));
        long lengthAfterFirst = access.length(NAME + ".redo");
        log.appendUpsert("b", Serializer.STRING, bytes("2"));

        // 模拟掉电：把最后一条记录从中间截断
        // 注意：openWrite 会先截断文件，必须先读出完整内容再打开写入流
        byte[] full = Files.readAllBytes(new File(dir, NAME + ".redo").toPath());
        try (OutputStream os = access.openWrite(NAME + ".redo")) {
            os.write(full, 0, (int) lengthAfterFirst + 5);
        }

        RedoLog reopened = RedoLog.open(NAME, access);
        assertEquals(1, reopened.size());
        Recorder recorder = new Recorder();
        reopened.apply(recorder);
        assertArrayEquals(bytes("1"), recorder.values.get("a"));
        assertFalse(recorder.values.containsKey("b"));

        // 追加新记录后仍然可以正常回放
        reopened.appendUpsert("c", Serializer.STRING, bytes("3"));
        RedoLog again = RedoLog.open(NAME, access);
        Recorder recorder2 = new Recorder();
        again.apply(recorder2);
        assertTrue(recorder2.values.containsKey("c"));
    }

    @Test
    public void clear_up_to_removes_checkpointed_records_only() throws Exception {
        RedoLog log = RedoLog.open(NAME, access);
        log.appendUpsert("a", Serializer.STRING, bytes("1")); // seq 1
        log.appendUpsert("b", Serializer.STRING, bytes("2")); // seq 2
        log.appendDelete("a");                                 // seq 3

        log.clearUpTo(2);
        assertEquals(1, log.size());
        assertEquals(2, log.getAppliedSeq());

        RedoLog reopened = RedoLog.open(NAME, access);
        assertEquals(1, reopened.size());
        Recorder recorder = new Recorder();
        reopened.apply(recorder);
        assertFalse(recorder.values.containsKey("a"));
        assertFalse(recorder.values.containsKey("b"));
        assertTrue(recorder.events.contains("delete:a"));

        reopened.clearUpTo(reopened.getLastSeq());
        assertTrue(reopened.isEmpty());
        assertTrue(RedoLog.open(NAME, access).isEmpty());
    }

    @Test
    public void compact_keeps_last_write_per_key() throws Exception {
        RedoLog log = RedoLog.open(NAME, access);
        log.appendUpsert("a", Serializer.STRING, bytes("1"));
        log.appendUpsert("b", Serializer.STRING, bytes("1"));
        log.appendUpsert("a", Serializer.STRING, bytes("2"));
        log.appendDelete("b");

        log.compact();
        assertEquals(2, log.size());

        RedoLog reopened = RedoLog.open(NAME, access);
        Recorder recorder = new Recorder();
        reopened.apply(recorder);
        assertArrayEquals(bytes("2"), recorder.values.get("a"));
        assertFalse(recorder.values.containsKey("b"));
    }

    @Test
    public void transaction_batch_is_atomic_on_truncation() throws Exception {
        RedoLog log = RedoLog.open(NAME, access);
        log.appendUpsert("stable", Serializer.STRING, bytes("ok"));
        long beforeBatch = access.length(NAME + ".redo");

        List<RedoLog.Record> batch = new ArrayList<>();
        batch.add(RedoLog.Record.upsert("x", Serializer.STRING, bytes("1")));
        batch.add(RedoLog.Record.upsert("y", Serializer.STRING, bytes("2")));
        log.appendBatch(batch);

        // 截断事务批中间：整批都不应生效
        byte[] full = Files.readAllBytes(new File(dir, NAME + ".redo").toPath());
        try (OutputStream os = access.openWrite(NAME + ".redo")) {
            os.write(full, 0, (int) beforeBatch + 10);
        }

        RedoLog reopened = RedoLog.open(NAME, access);
        Recorder recorder = new Recorder();
        reopened.apply(recorder);
        assertArrayEquals(bytes("ok"), recorder.values.get("stable"));
        assertFalse(recorder.values.containsKey("x"));
        assertFalse(recorder.values.containsKey("y"));
    }

    @Test
    public void compact_flattens_transaction_batches() throws Exception {
        RedoLog log = RedoLog.open(NAME, access);
        List<RedoLog.Record> batch = new ArrayList<>();
        batch.add(RedoLog.Record.upsert("a", Serializer.STRING, bytes("1")));
        batch.add(RedoLog.Record.upsert("b", Serializer.STRING, bytes("1")));
        log.appendBatch(batch);
        log.appendUpsert("a", Serializer.STRING, bytes("2"));

        log.compact();
        assertEquals(2, log.size());

        Recorder recorder = new Recorder();
        RedoLog.open(NAME, access).apply(recorder);
        assertArrayEquals(bytes("2"), recorder.values.get("a"));
        assertArrayEquals(bytes("1"), recorder.values.get("b"));
    }
}
