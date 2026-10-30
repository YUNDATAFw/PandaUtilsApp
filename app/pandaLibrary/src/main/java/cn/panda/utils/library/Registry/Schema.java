package cn.panda.utils.library.Registry;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * P3-2: 可选的字段级约束声明（决策 D9：默认 {@code OFF}，行为与升级前完全一致）。
 *
 * <p>用法：把一个普通类当作「Schema 描述」，在字段上写规则，然后注册给
 * {@link SchemaRegistry}：
 *
 * <pre>{@code
 * @Schema("user.")
 * public class UserSchema {
 *     @Schema.Field(type = Serializer.INT, required = true, min = 0, max = 150)
 *     int age;
 *
 *     @Schema.Field(type = Serializer.STRING, allowed = {"admin", "user"})
 *     String role;
 * }
 *
 * RegistrySettings settings = RegistrySettings.defaults()
 *         .setSchemaMode(SchemaRegistry.Mode.STRICT)
 *         .setSchemaRegistry(new SchemaRegistry().register(UserSchema.class));
 * }</pre>
 *
 * <p>约束只影响写入路径：{@code set()} / {@code add()} / 事务提交 / {@code retype()}。
 * undo/redo、崩溃恢复与旧格式迁移不校验——历史数据必须能原样回放。
 *
 * <p>不引入 JSON Schema，只支持 PLAN 要求的四项：类型、必填、枚举、数值区间。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Schema {

    /**
     * key 前缀。空字符串表示使用「类名 + .」；{@code "*"} 表示匹配所有 key。
     * <p>匹配时取最长前缀，因此可以注册更具体的子前缀覆盖通用规则。
     */
    String value() default "";

    /** 字段规则。只有带本注解的字段才会被读取。 */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    @interface Field {

        /** key 里的字段名；为空时使用 Java 字段名。 */
        String name() default "";

        /** 期望的 {@link Serializer} 类型 ID；{@link #ANY_TYPE} 表示不限制。 */
        int type() default ANY_TYPE;

        /** {@link SchemaRegistry#checkAll} 是否要求该字段存在。 */
        boolean required() default false;

        /** 枚举约束；非空时值必须等于其中一个字符串。 */
        String[] allowed() default {};

        /** 数值下限（含）；默认不限制。 */
        double min() default Double.NEGATIVE_INFINITY;

        /** 数值上限（含）；默认不限制。 */
        double max() default Double.POSITIVE_INFINITY;
    }

    /** {@link Field#type()} 的「不限制」取值。 */
    int ANY_TYPE = -1;
}
