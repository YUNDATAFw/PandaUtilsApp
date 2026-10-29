package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.NothingToRedoException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class UndoManager {

    private final WALBackend wal;
    private int maxDepth;
    private boolean enabled;
    private final List<WALBackend.WALEntry> redoStack;
    private int currentTxId;

    public UndoManager(WALBackend wal, int maxDepth, boolean enabled) {
        this.wal = wal;
        this.maxDepth = maxDepth;
        this.enabled = enabled;
        this.redoStack = new ArrayList<>();
        this.currentTxId = 0;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxDepth() {
        return maxDepth;
    }

    public void setMaxDepth(int maxDepth) {
        this.maxDepth = maxDepth;
    }

    public int getUndoCount() {
        return wal.getEntryCount();
    }

    public int getRedoCount() {
        return redoStack.size();
    }

    public int newTxId() {
        currentTxId = wal.newTxId();
        return currentTxId;
    }

    public void recordSet(long targetId, String oldName, int oldType, byte[] oldValue) {
        record(WALBackend.OP_SET, targetId, oldName, oldType, oldValue);
    }

    public void recordDelete(long targetId, String oldName, int oldType, byte[] oldValue) {
        record(WALBackend.OP_DELETE, targetId, oldName, oldType, oldValue);
    }

    public void recordAdd(long targetId, String name) {
        record(WALBackend.OP_ADD, targetId, name, 0, null);
    }

    public void recordLink(long targetId, String oldName, int oldType, byte[] oldValue) {
        record(WALBackend.OP_LINK, targetId, oldName, oldType, oldValue);
    }

    public void recordAssociate(long targetId, String oldName, int oldType, byte[] oldValue) {
        record(WALBackend.OP_ASSOCIATE, targetId, oldName, oldType, oldValue);
    }

    public void recordDissociate(long targetId, String oldName, int oldType, byte[] oldValue) {
        record(WALBackend.OP_DISSOCIATE, targetId, oldName, oldType, oldValue);
    }

    private void record(int opType, long targetId, String oldName, int oldType, byte[] oldValue) {
        if (!enabled) {
            return;
        }
        // P2-6: 达到深度上限时轮转最旧记录，而不是让写入失败。
        // 旧实现抛 MaxUndoDepthExceededException，会让「只是正常写数据」在 1000 次后突然报错。
        if (maxDepth > 0 && wal.getEntryCount() >= maxDepth) {
            wal.dropOldest(wal.getEntryCount() - maxDepth + 1);
        }
        WALBackend.WALEntry entry = new WALBackend.WALEntry(
            System.currentTimeMillis(), currentTxId, opType, targetId,
            oldName, oldType, oldValue);
        wal.append(entry);
        redoStack.clear();
    }

    public WALBackend.WALEntry popUndo() throws cn.panda.utils.library.Registry.exceptions.NothingToUndoException {
        WALBackend.WALEntry entry = wal.popLast();
        redoStack.add(entry);
        return entry;
    }

    public WALBackend.WALEntry popRedo() throws NothingToRedoException {
        if (redoStack.isEmpty()) {
            throw new NothingToRedoException(
                "Nothing to redo",
                "redo",
                java.util.Map.of("undoCount", wal.getEntryCount(), "redoCount", 0));
        }
        return redoStack.remove(redoStack.size() - 1);
    }

    public void clearRedo() {
        redoStack.clear();
    }

    public void commit() {
        wal.clear();
        redoStack.clear();
    }

    /** P2-6: WAL 已达到条目上限，需要轮转。 */
    public boolean shouldCompactWal() {
        return enabled && wal.shouldCompact();
    }

    /**
     * P2-6: 裁剪最旧的 undo 记录并立即落盘，避免 WAL 文件长期停在容量上限。
     * <p>裁剪会让最旧的历史不可撤销；redo 栈也会失效，因此一并清空。
     */
    public void compactWal() {
        wal.compact();
        redoStack.clear();
        saveWal();
    }

    /** P2-3: 事务提交失败时用于恢复 undo/redo 状态。 */
    public int snapshotUndoCount() {
        return wal.getEntryCount();
    }

    /** P2-3: 事务提交失败时用于恢复 undo/redo 状态。 */
    public List<WALBackend.WALEntry> snapshotRedo() {
        return new ArrayList<>(redoStack);
    }

    /** P2-3: 事务提交失败时用于恢复 undo/redo 状态。 */
    public void restoreUndoState(int walCount, List<WALBackend.WALEntry> redoSnapshot) {
        wal.truncateTo(walCount);
        redoStack.clear();
        if (redoSnapshot != null) {
            redoStack.addAll(redoSnapshot);
        }
    }

    public void saveWal() {
        try {
            wal.save();
        } catch (java.io.IOException e) {
            throw new RuntimeException("Failed to save WAL: " + e.getMessage(), e);
        }
    }

    public void loadWal() {
        try {
            wal.load();
        } catch (java.io.IOException e) {
            throw new RuntimeException("Failed to load WAL: " + e.getMessage(), e);
        }
    }

    public List<Map<String, Object>> getUndoHistory(int n) {
        List<WALBackend.WALEntry> entries = wal.getEntries();
        int size = entries.size();
        int start = Math.max(0, size - n);
        List<Map<String, Object>> history = new ArrayList<>();
        for (int i = start; i < size; i++) {
            WALBackend.WALEntry e = entries.get(i);
            Map<String, Object> map = new HashMap<>();
            map.put("txId", e.getTxId());
            map.put("opType", e.getOpType());
            map.put("targetId", e.getTargetId());
            map.put("oldName", e.getOldName());
            map.put("timestamp", e.getTimestamp());
            history.add(map);
        }
        return history;
    }
}
