package cn.panda.utils.library.Registry;

/**
 * {@link Serializer#TIMESTAMP} 的值类型：int64 epoch 毫秒。
 *
 * <p>与 {@link RegistryDateTime} 的区别是只保留时间点本身，不存储可读字符串；
 * 磁盘编码就是一个 MsgPack int64，体积更小。
 */
public final class RegistryTimestamp {

    private final long epochMillis;

    private RegistryTimestamp(long epochMillis) {
        this.epochMillis = epochMillis;
    }

    public static RegistryTimestamp of(long epochMillis) {
        return new RegistryTimestamp(epochMillis);
    }

    public static RegistryTimestamp now() {
        return new RegistryTimestamp(System.currentTimeMillis());
    }

    public long getEpochMillis() {
        return epochMillis;
    }

    /** 转成带 ISO 字符串的 DATETIME 表示（仅用于展示/导出）。 */
    public RegistryDateTime toDateTime() {
        return RegistryDateTime.ofEpochMillis(epochMillis);
    }

    static RegistryTimestamp fromRaw(Object raw) {
        if (raw instanceof RegistryTimestamp) {
            return (RegistryTimestamp) raw;
        }
        if (raw instanceof Number) {
            return of(((Number) raw).longValue());
        }
        throw new IllegalArgumentException(
                "Cannot decode TIMESTAMP from " + (raw == null ? "null" : raw.getClass().getName()));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RegistryTimestamp)) return false;
        return epochMillis == ((RegistryTimestamp) o).epochMillis;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(epochMillis);
    }

    @Override
    public String toString() {
        return "RegistryTimestamp{" + epochMillis + "}";
    }
}
