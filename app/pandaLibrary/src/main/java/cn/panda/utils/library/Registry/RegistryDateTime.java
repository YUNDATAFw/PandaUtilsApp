package cn.panda.utils.library.Registry;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * {@link Serializer#DATETIME} 的值类型：同时保存 epoch 毫秒与 ISO-8601 字符串。
 *
 * <p>为什么不用 {@code java.time}：本模块 {@code minSdk=24} 且未启用 core library desugaring，
 * 直接依赖 {@code java.time.*} 会在 API 24/25 上崩溃（决策 D12）。因此这里用
 * {@link SimpleDateFormat} 表达 ISO-8601，并以 epoch 毫秒作为真正的语义值。
 *
 * <p>磁盘编码是 MsgPack map：{@code {"epochMillis": <long>, "iso8601": "<string>"}}。
 * 顶层条目靠索引里的 typeId 还原成本类型；嵌套在 List/Map 里的值没有类型标签，
 * 读回时仍是 map（需要嵌套强类型时请自行封装）。
 */
public final class RegistryDateTime {

    static final String FIELD_EPOCH_MILLIS = "epochMillis";
    static final String FIELD_ISO8601 = "iso8601";

    private static final String ISO_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'";
    private static final String[] PARSE_PATTERNS = {
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss"
    };

    private final long epochMillis;
    private final String iso8601;

    private RegistryDateTime(long epochMillis, String iso8601) {
        this.epochMillis = epochMillis;
        this.iso8601 = iso8601;
    }

    /** 用 epoch 毫秒构造，ISO 字符串按 UTC 规范化生成。 */
    public static RegistryDateTime ofEpochMillis(long epochMillis) {
        return new RegistryDateTime(epochMillis, formatIso(epochMillis));
    }

    /** 用 ISO-8601 字符串构造；支持带毫秒/不带毫秒、带时区偏移/不带时区。 */
    public static RegistryDateTime ofIso8601(String iso8601) {
        if (iso8601 == null || iso8601.trim().isEmpty()) {
            throw new IllegalArgumentException("ISO-8601 string must not be empty");
        }
        String text = iso8601.trim();
        return new RegistryDateTime(parseIso(text), text);
    }

    /** 当前时间。 */
    public static RegistryDateTime now() {
        return ofEpochMillis(System.currentTimeMillis());
    }

    public long getEpochMillis() {
        return epochMillis;
    }

    public String getIso8601() {
        return iso8601;
    }

    /** 磁盘表示：MsgPack map。 */
    Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>(4);
        map.put(FIELD_EPOCH_MILLIS, epochMillis);
        map.put(FIELD_ISO8601, iso8601);
        return map;
    }

    /** 从磁盘表示还原；兼容 Number（只有 epoch）与 String（只有 ISO）。 */
    static RegistryDateTime fromRaw(Object raw) {
        if (raw instanceof RegistryDateTime) {
            return (RegistryDateTime) raw;
        }
        if (raw instanceof Number) {
            return ofEpochMillis(((Number) raw).longValue());
        }
        if (raw instanceof String) {
            return ofIso8601((String) raw);
        }
        if (raw instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) raw;
            Object epoch = map.get(FIELD_EPOCH_MILLIS);
            Object iso = map.get(FIELD_ISO8601);
            if (epoch instanceof Number) {
                long millis = ((Number) epoch).longValue();
                return new RegistryDateTime(millis,
                        iso instanceof String ? (String) iso : formatIso(millis));
            }
            if (iso instanceof String) {
                return ofIso8601((String) iso);
            }
        }
        throw new IllegalArgumentException(
                "Cannot decode DATETIME from " + (raw == null ? "null" : raw.getClass().getName()));
    }

    static String formatIso(long epochMillis) {
        SimpleDateFormat format = new SimpleDateFormat(ISO_PATTERN, Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(epochMillis));
    }

    private static long parseIso(String text) {
        for (String pattern : PARSE_PATTERNS) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
            format.setLenient(false);
            if (pattern.indexOf('X') < 0) {
                // 无时区偏移的模式按 UTC 解释，避免依赖设备时区（字面量 'Z' 同样按 UTC）
                format.setTimeZone(TimeZone.getTimeZone("UTC"));
            }
            ParsePosition position = new ParsePosition(0);
            Date parsed = format.parse(text, position);
            if (parsed != null && position.getIndex() == text.length()) {
                return parsed.getTime();
            }
        }
        throw new IllegalArgumentException("Unsupported ISO-8601 datetime: " + text);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RegistryDateTime)) return false;
        return epochMillis == ((RegistryDateTime) o).epochMillis;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(epochMillis);
    }

    @Override
    public String toString() {
        return iso8601;
    }
}
