package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.TransactionNotActiveException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * P2-3: 真事务。
 * <p>事务内的 {@link #set}/{@link #delete}/{@link #add} 只做缓冲，不会立刻修改 Registry；
 * {@link #commit()} 时由 {@code Registry} 在写锁内做冲突检测并一次性应用，失败会完整回滚。
 * <p>{@link #rollback()} / {@link #close()} 直接丢弃缓冲区——不再像旧实现那样用「反向删除」撤销，
 * 因为旧实现会把事务开始前就存在的 key 也一并删掉。
 */
public class Transaction implements AutoCloseable {

    public interface TransactionCallback {
        /**
         * 旧版即时回调。P2-3 之后写入改为缓冲，这些回调不再被调用，仅为二进制/源码兼容保留。
         */
        void onSet(String key, Object value, int txId);

        void onDelete(String key, int txId);

        void onAdd(String className, String name, Object value, int txId);

        /** 提交：由 Registry 在写锁内完成冲突检测 + 原子应用。 */
        default void onCommit(Transaction tx) {
            throw new UnsupportedOperationException("Transaction callback does not support commit");
        }

        /** 事务结束（提交/回滚/关闭）时通知管理器清理活动事务。 */
        default void onFinished(Transaction tx) {
        }
    }

    public static final int OP_SET = 0;
    public static final int OP_DELETE = 1;
    public static final int OP_ADD = 2;

    /** 一条待提交操作。 */
    public static final class Op {
        private final int type;
        private final String key;
        private final Object value;

        Op(int type, String key, Object value) {
            this.type = type;
            this.key = key;
            this.value = value;
        }

        public int getType() {
            return type;
        }

        public String getKey() {
            return key;
        }

        public Object getValue() {
            return value;
        }
    }

    private final int txId;
    private final long beginVersion;
    private final TransactionCallback callback;
    private final List<Op> operations;
    private final Set<String> touchedKeys;
    private boolean active;

    public Transaction(int txId, TransactionCallback callback) {
        this(txId, 0L, callback);
    }

    public Transaction(int txId, long beginVersion, TransactionCallback callback) {
        this.txId = txId;
        this.beginVersion = beginVersion;
        this.callback = callback;
        this.operations = new ArrayList<>();
        this.touchedKeys = new LinkedHashSet<>();
        this.active = true;
    }

    public int getTxId() {
        return txId;
    }

    /** 事务开始时 Registry 的全局版本号。 */
    public long getBeginVersion() {
        return beginVersion;
    }

    public boolean isActive() {
        return active;
    }

    public List<Op> getOperations() {
        return Collections.unmodifiableList(operations);
    }

    public Set<String> getTouchedKeys() {
        return Collections.unmodifiableSet(touchedKeys);
    }

    public void set(String key, Object value) {
        ensureActive();
        touchedKeys.add(key);
        operations.add(new Op(OP_SET, key, value));
    }

    public void delete(String key) {
        ensureActive();
        touchedKeys.add(key);
        operations.add(new Op(OP_DELETE, key, null));
    }

    public void add(String className, String name, Object value) {
        ensureActive();
        String key = className + "." + name;
        touchedKeys.add(key);
        operations.add(new Op(OP_ADD, key, value));
    }

    public void commit() {
        ensureActive();
        try {
            callback.onCommit(this);
        } finally {
            active = false;
            callback.onFinished(this);
        }
    }

    public void rollback() {
        ensureActive();
        operations.clear();
        touchedKeys.clear();
        active = false;
        callback.onFinished(this);
    }

    @Override
    public void close() {
        if (active) {
            rollback();
        }
    }

    private void ensureActive() {
        if (!active) {
            throw new TransactionNotActiveException(
                "Transaction " + txId + " is no longer active",
                "tx_" + txId,
                java.util.Map.of("txId", txId));
        }
    }
}
