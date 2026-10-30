package cn.panda.utils.library.Registry;

/**
 * P3-3: 一次已提交变更的不可变描述。
 *
 * <p>字段与 PLAN 对齐：{@code type / key / oldValue / newValue / seq / txId / timestamp}。
 *
 * <ul>
 * <li>{@link #getSeq()} 在单个 Registry 实例内单调递增，可用于检测事件缺口；</li>
 * <li>{@link #getTxId()} 为 0 表示普通写入，非 0 表示来自事务提交（同一事务的事件 txId 相同）；</li>
 * <li>{@link #getTimestamp()} 是事件创建时的 epoch 毫秒（模块内不使用 {@code java.time}，见 D12）。</li>
 * </ul>
 *
 * <p>事件在写锁内创建、在锁外投递，因此监听器里可以安全地回调 Registry 的读写 API。
 */
public final class RegistryEvent {

    /** 变更类型。关系事件里 {@code key} 是 source，{@code newValue} 是 target。 */
    public enum Type {
        /** 新建或覆盖一个数据 key。 */
        SET,
        /** 删除一个数据 key。 */
        DELETE,
        /** 新增 REF 关系（source → target）。 */
        LINK,
        /** 新增 ONEWAY 关联（source → target）。 */
        ASSOCIATE,
        /** 新增双向关联（key ↔ newValue）。 */
        MUTUAL,
        /** 移除一条或多条关系；{@code newValue} 为 {@code null} 表示不限定 target。 */
        UNLINK
    }

    private final Type type;
    private final String key;
    private final Object oldValue;
    private final Object newValue;
    private final long seq;
    private final int txId;
    private final long timestamp;

    RegistryEvent(Type type, String key, Object oldValue, Object newValue,
                  long seq, int txId, long timestamp) {
        this.type = type;
        this.key = key;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.seq = seq;
        this.txId = txId;
        this.timestamp = timestamp;
    }

    public Type getType() {
        return type;
    }

    public String getKey() {
        return key;
    }

    public Object getOldValue() {
        return oldValue;
    }

    public Object getNewValue() {
        return newValue;
    }

    public long getSeq() {
        return seq;
    }

    public int getTxId() {
        return txId;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public boolean isDataChange() {
        return type == Type.SET || type == Type.DELETE;
    }

    @Override
    public String toString() {
        return "RegistryEvent{" + type
                + ", key='" + key + '\''
                + ", seq=" + seq
                + ", txId=" + txId
                + ", oldValue=" + brief(oldValue)
                + ", newValue=" + brief(newValue)
                + '}';
    }

    private static String brief(Object value) {
        if (value == null) {
            return "null";
        }
        String text = String.valueOf(value);
        return text.length() <= 64 ? text : text.substring(0, 61) + "...";
    }
}
