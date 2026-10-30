package cn.panda.utils.library.Registry;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * {@link Serializer#TUPLE} 的值类型：定长、有序、允许异构元素。
 *
 * <p>与 {@link java.util.List} 的区别只在语义：TUPLE 表示「位置有意义」的固定结构
 * （例如坐标、复合主键），磁盘编码为 MsgPack array。
 */
public final class RegistryTuple implements Iterable<Object> {

    private final List<Object> values;

    private RegistryTuple(Collection<?> values) {
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    public static RegistryTuple of(Object... values) {
        if (values == null) {
            return new RegistryTuple(Collections.emptyList());
        }
        return new RegistryTuple(Arrays.asList(values));
    }

    public static RegistryTuple of(Collection<?> values) {
        return new RegistryTuple(values == null ? Collections.<Object>emptyList() : values);
    }

    public int size() {
        return values.size();
    }

    public Object get(int index) {
        return values.get(index);
    }

    /** 只读视图。 */
    public List<Object> asList() {
        return values;
    }

    @Override
    public Iterator<Object> iterator() {
        return values.iterator();
    }

    static RegistryTuple fromRaw(Object raw) {
        if (raw instanceof RegistryTuple) {
            return (RegistryTuple) raw;
        }
        if (raw instanceof List) {
            return new RegistryTuple((List<?>) raw);
        }
        if (raw != null && raw.getClass().isArray()) {
            int length = Array.getLength(raw);
            List<Object> list = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                list.add(Array.get(raw, i));
            }
            return new RegistryTuple(list);
        }
        throw new IllegalArgumentException(
                "Cannot decode TUPLE from " + (raw == null ? "null" : raw.getClass().getName()));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RegistryTuple)) return false;
        return values.equals(((RegistryTuple) o).values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "RegistryTuple" + values;
    }
}
