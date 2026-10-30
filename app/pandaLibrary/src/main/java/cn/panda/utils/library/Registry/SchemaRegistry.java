package cn.panda.utils.library.Registry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P3-2: 可选的 Schema 校验（决策 D9：默认 {@link Mode#OFF}）。
 *
 * <p>规则来自 {@link Schema} 注解，也可以理解为「一组 key 前缀 → 字段规则」。
 * 只支持 PLAN 要求的四项约束：类型、必填、枚举、数值区间。
 *
 * <p>三种模式：
 * <ul>
 * <li>{@link Mode#OFF}：完全不校验，升级后的默认行为；</li>
 * <li>{@link Mode#LENIENT}：写入照常成功，违规记录在
 *     {@code Registry#getLastSchemaViolations()}；</li>
 * <li>{@link Mode#STRICT}：写入前抛 {@code SchemaViolationException}，数据不落盘。</li>
 * </ul>
 *
 * <p>实例是线程安全的：注册用 copy-on-write 替换快照，校验路径无锁读取。
 */
public final class SchemaRegistry {

    /** 校验模式（D9：默认 OFF）。 */
    public enum Mode {
        OFF,
        LENIENT,
        STRICT
    }

    /** 单条违规。{@code message} 始终包含 key、期望值与实际值，便于直接打日志。 */
    public static final class Violation {

        private final String key;
        private final String field;
        private final String rule;
        private final String expected;
        private final String actual;

        Violation(String key, String field, String rule, String expected, String actual) {
            this.key = key;
            this.field = field;
            this.rule = rule;
            this.expected = expected;
            this.actual = actual;
        }

        public String getKey() {
            return key;
        }

        public String getField() {
            return field;
        }

        /** {@code type} / {@code required} / {@code allowed} / {@code range}。 */
        public String getRule() {
            return rule;
        }

        public String getExpected() {
            return expected;
        }

        public String getActual() {
            return actual;
        }

        public String getMessage() {
            return "key '" + key + "' violates " + rule
                    + " rule: expected " + expected + ", actual " + actual;
        }

        @Override
        public String toString() {
            return getMessage();
        }
    }

    /** 一个前缀下的全部字段规则。 */
    private static final class Rules {
        final String prefix;
        final Map<String, Schema.Field> fields;

        Rules(String prefix, Map<String, Schema.Field> fields) {
            this.prefix = prefix;
            this.fields = fields;
        }
    }

    /** copy-on-write：注册时整体替换，校验时无锁读取。 */
    private volatile Map<String, Rules> schemas = Collections.emptyMap();

    /**
     * 注册一个带 {@link Schema} 注解的描述类。
     *
     * @return this，便于链式调用
     * @throws IllegalArgumentException 类上没有 {@link Schema} 注解
     */
    public synchronized SchemaRegistry register(Class<?> schemaClass) {
        if (schemaClass == null) {
            throw new IllegalArgumentException("Schema class must not be null");
        }
        Schema annotation = schemaClass.getAnnotation(Schema.class);
        if (annotation == null) {
            throw new IllegalArgumentException(
                    "Class " + schemaClass.getName() + " is not annotated with @Schema");
        }

        String prefix = annotation.value();
        if (prefix == null || prefix.isEmpty()) {
            prefix = schemaClass.getSimpleName() + ".";
        } else if ("*".equals(prefix)) {
            prefix = "";
        }

        Map<String, Schema.Field> fields = new LinkedHashMap<>();
        Rules existing = schemas.get(prefix);
        if (existing != null) {
            // 同一个前缀允许多个描述类叠加，后注册的字段覆盖同名规则
            fields.putAll(existing.fields);
        }
        for (java.lang.reflect.Field field : schemaClass.getDeclaredFields()) {
            Schema.Field rule = field.getAnnotation(Schema.Field.class);
            if (rule == null) {
                continue;
            }
            String name = rule.name().isEmpty() ? field.getName() : rule.name();
            fields.put(name, rule);
        }

        Map<String, Rules> copy = new LinkedHashMap<>(schemas);
        copy.put(prefix, new Rules(prefix, Collections.unmodifiableMap(fields)));
        schemas = Collections.unmodifiableMap(copy);
        return this;
    }

    public int size() {
        return schemas.size();
    }

    public boolean isEmpty() {
        return schemas.isEmpty();
    }

    /** 该 key 是否命中任何前缀（不代表字段已声明规则）。 */
    public boolean hasRulesFor(String key) {
        return findRules(key) != null;
    }

    /**
     * 校验单个写入值。只检查该 key 对应字段的规则；未声明的字段一律放行，
     * 避免给历史数据或扩展字段制造「一写就报错」的升级陷阱。
     */
    public List<Violation> validate(String key, Object value, int typeId) {
        if (key == null) {
            return Collections.emptyList();
        }
        Rules rules = findRules(key);
        if (rules == null) {
            return Collections.emptyList();
        }
        String field = key.substring(rules.prefix.length());
        Schema.Field rule = rules.fields.get(field);
        if (rule == null) {
            return Collections.emptyList();
        }

        List<Violation> violations = new ArrayList<>(2);
        checkField(violations, key, field, rule, value, typeId);
        return violations;
    }

    /**
     * 全量校验（用于 {@code Registry#checkSchema()} 这类自检）：
     * 既检查已有 key 的规则，也报告缺失的 {@link Schema.Field#required()} 字段。
     *
     * @param entries key → 当前值快照
     */
    public List<Violation> validateAll(Map<String, ?> entries) {
        if (entries == null || schemas.isEmpty()) {
            return Collections.emptyList();
        }

        List<Violation> violations = new ArrayList<>();
        for (Rules rules : schemas.values()) {
            for (Map.Entry<String, Schema.Field> entry : rules.fields.entrySet()) {
                String field = entry.getKey();
                String key = rules.prefix + field;
                Schema.Field rule = entry.getValue();

                if (!entries.containsKey(key)) {
                    if (rule.required()) {
                        violations.add(new Violation(key, field, "required", "present", "missing"));
                    }
                    continue;
                }

                Object value = entries.get(key);
                int typeId;
                try {
                    typeId = Serializer.getTypeId(value);
                } catch (RuntimeException e) {
                    violations.add(new Violation(key, field, "type", "supported value",
                            value == null ? "null" : value.getClass().getName()));
                    continue;
                }
                checkField(violations, key, field, rule, value, typeId);
            }
        }
        return violations;
    }

    private void checkField(List<Violation> out, String key, String field,
                            Schema.Field rule, Object value, int typeId) {
        if (rule.type() != Schema.ANY_TYPE && rule.type() != typeId) {
            out.add(new Violation(key, field, "type",
                    Serializer.getTypeName(rule.type()), Serializer.getTypeName(typeId)));
        }

        if (rule.allowed().length > 0) {
            String actual = String.valueOf(value);
            boolean match = false;
            for (String allowed : rule.allowed()) {
                if (allowed.equals(actual)) {
                    match = true;
                    break;
                }
            }
            if (!match) {
                out.add(new Violation(key, field, "allowed",
                        Arrays.toString(rule.allowed()), "'" + actual + "'"));
            }
        }

        boolean hasMin = rule.min() != Double.NEGATIVE_INFINITY;
        boolean hasMax = rule.max() != Double.POSITIVE_INFINITY;
        if (hasMin || hasMax) {
            String expected = rangeText(rule);
            if (!(value instanceof Number)) {
                out.add(new Violation(key, field, "range", expected,
                        value == null ? "null" : value.getClass().getSimpleName()));
            } else {
                double number = ((Number) value).doubleValue();
                if ((hasMin && number < rule.min()) || (hasMax && number > rule.max())) {
                    out.add(new Violation(key, field, "range", expected, String.valueOf(number)));
                }
            }
        }
    }

    private static String rangeText(Schema.Field rule) {
        boolean hasMin = rule.min() != Double.NEGATIVE_INFINITY;
        boolean hasMax = rule.max() != Double.POSITIVE_INFINITY;
        if (hasMin && hasMax) {
            return "[" + trimNumber(rule.min()) + ", " + trimNumber(rule.max()) + "]";
        }
        if (hasMin) {
            return ">= " + trimNumber(rule.min());
        }
        return "<= " + trimNumber(rule.max());
    }

    private static String trimNumber(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    /** 最长前缀优先，允许更具体的 schema 覆盖通用规则。 */
    private Rules findRules(String key) {
        Rules best = null;
        for (Rules rules : schemas.values()) {
            if (key.startsWith(rules.prefix)
                    && (best == null || rules.prefix.length() > best.prefix.length())) {
                best = rules;
            }
        }
        return best;
    }
}
