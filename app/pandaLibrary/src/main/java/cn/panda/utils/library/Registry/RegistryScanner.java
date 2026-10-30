package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.InvalidTypeError;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;

public class RegistryScanner {

    public static String getClassName(Class<?> clazz) {
        RegistryConfig annotation = clazz.getAnnotation(RegistryConfig.class);
        if (annotation != null && !annotation.value().isEmpty()) {
            return annotation.value();
        }
        return clazz.getSimpleName();
    }

    public static Map<String, Object> scan(Class<?> clazz) {
        Map<String, Object> fields = new LinkedHashMap<>();
        try {
            Object instance = clazz.getDeclaredConstructor().newInstance();
            for (Field field : clazz.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())) {
                    field.setAccessible(true);
                    fields.put(field.getName(), field.get(instance));
                }
            }
        } catch (Exception e) {
            // skip
        }
        return fields;
    }

    public static Map<String, Integer> scanTypes(Class<?> clazz) {
        Map<String, Integer> types = new LinkedHashMap<>();
        for (Field field : clazz.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || Modifier.isFinal(field.getModifiers())) {
                continue;
            }
            try {
                // P3-1: 之前把 Class 传给 getTypeId(Object)，字段类型全部落到 NULL。
                // 这里改用 getTypeId(Class)；单个字段不支持时只跳过该字段，
                // 不能让一个字段把整张类型表清空（旧实现的 try/catch 在外层）。
                types.put(field.getName(), Serializer.getTypeId(field.getType()));
            } catch (InvalidTypeError ignored) {
                // 无法持久化的字段不进入类型表
            }
        }
        return types;
    }

    public static Object createInstance(Class<?> clazz) {
        try {
            Object instance = clazz.getDeclaredConstructor().newInstance();
            Map<String, Object> defaults = scan(clazz);
            for (Map.Entry<String, Object> entry : defaults.entrySet()) {
                for (Field field : clazz.getDeclaredFields()) {
                    if (field.getName().equals(entry.getKey())) {
                        field.setAccessible(true);
                        field.set(instance, entry.getValue());
                        break;
                    }
                }
            }
            return instance;
        } catch (Exception e) {
            return null;
        }
    }
}
