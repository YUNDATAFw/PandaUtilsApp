package cn.panda.utils.library.Registry;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * {@link Serializer#MULTI} 的值类型：有序多值，<b>允许重复</b>（决策 D8）。
 *
 * <p>与 {@link java.util.List} 的区别只在语义：MULTI 表示「同一个 key 下的多条值」，
 * 例如标签、别名、历史记录。磁盘编码为 MsgPack array，因此顺序与重复都会保留。
 */
public final class RegistryMulti implements Iterable<Object> {

    private final List<Object> values;

    private RegistryMulti(Collection<?> values) {
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    public static RegistryMulti of(Object... values) {
        if (values == null) {
            return new RegistryMulti(Collections.emptyList());
        }
        return new RegistryMulti(Arrays.asList(values));
    }

    public static RegistryMulti of(Collection<?> values) {
        return new RegistryMulti(values == null ? Collections.<Object>emptyList() : values);
    }

    public int size() {
        return values.size();
    }

    public Object get(int index) {
        return values.get(index);
    }

    /** 只读视图；重复元素按原顺序保留。 */
    public List<Object> asList() {
        return values;
    }

    @Override
    public Iterator<Object> iterator() {
        return values.iterator();
    }

    static RegistryMulti fromRaw(Object raw) {
        if (raw instanceof RegistryMulti) {
            return (RegistryMulti) raw;
        }
        if (raw instanceof List) {
            return new RegistryMulti((List<?>) raw);
        }
        if (raw != null && raw.getClass().isArray()) {
            int length = Array.getLength(raw);
            List<Object> list = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                list.add(Array.get(raw, i));
            }
            return new RegistryMulti(list);
        }
        throw new IllegalArgumentException(
                "Cannot decode MULTI from " + (raw == null ? "null" : raw.getClass().getName()));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RegistryMulti)) return false;
        return values.equals(((RegistryMulti) o).values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "RegistryMulti" + values;
    }
}
