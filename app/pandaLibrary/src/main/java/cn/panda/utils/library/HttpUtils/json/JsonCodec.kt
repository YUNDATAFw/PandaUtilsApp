package cn.panda.utils.library.HttpUtils.json

import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.util.*

/**
 * JSON 编解码器（H2-4）。
 *
 * 设计目标：
 * 1. 零依赖：内部仅用 org.json（Android 自带 / JVM 测试已引入），不引入 Gson/Jackson/Kotlinx Serialization。
 * 2. 语义完整：数组、集合、嵌套 POJO、Map、继承链、null 策略、合成字段过滤。
 * 3. 性能可接受：反射结果缓存（Class -> Field[]），避免重复 getDeclaredFields。
 * 4. 线程安全：内部缓存用 ConcurrentHashMap，无状态实例可共享。
 *
 * 用法：
 * val json = JsonCodec.encode(user)           // 默认 NULL_SKIP
 * val json = JsonCodec.encode(user, NullPolicy.NULL_WRITE)
 * val user = JsonCodec.decode(json, User::class.java)
 */
class JsonCodec private constructor(
    private val nullPolicy: NullPolicy = NullPolicy.NULL_SKIP
) {

    /** 获取默认实例（NULL_SKIP）。 */
    companion object {
        @JvmStatic
        val DEFAULT = JsonCodec()

        @JvmStatic
        fun create(nullPolicy: NullPolicy = NullPolicy.NULL_SKIP) = JsonCodec(nullPolicy)
    }

    /** 将任意对象编码为 JSON 字符串。 */
    fun encode(obj: Any?): String {
        if (obj == null) return "null"
        return when {
            obj is String -> JSONObject.quote(obj)
            obj is Number || obj is Boolean -> obj.toString()
            obj is Map<*, *> -> encodeMap(obj).toString()
            obj is Collection<*> -> encodeCollection(obj).toString()
            obj.javaClass.isArray -> encodeArray(obj).toString()
            else -> encodeBean(obj).toString()
        }
    }

    /** 将 JSON 字符串解码为指定类型（支持 JSON 对象、数组、基本类型）。 */
    @Suppress("UNCHECKED_CAST")
    fun <T> decode(json: String, clazz: Class<T>): T {
        val trimmed = json.trim()
        return when {
            trimmed.startsWith("{") -> {
                val jsonObj = JSONObject(json)
                decodeBean(jsonObj, clazz)
            }
            trimmed.startsWith("[") -> {
                val jsonArr = JSONArray(json)
                convertArray(jsonArr, clazz.componentType ?: clazz) as T
            }
            else -> {
                // 基本类型 / String
                val jsonObj = JSONObject("{\"value\":" + json + "}")
                jsonObj.get("value") as T
            }
        }
    }

    // ==================== 编码 ====================

    private fun encodeBean(obj: Any): JSONObject {
        val json = JSONObject()
        val fields = getSerializableFields(obj.javaClass)
        for (field in fields) {
            field.isAccessible = true
            val value = field.get(obj)
            if (value == null) {
                when (nullPolicy) {
                    NullPolicy.NULL_SKIP -> continue
                    NullPolicy.NULL_WRITE -> json.put(field.name, JSONObject.NULL)
                    NullPolicy.NULL_THROW -> throw IllegalArgumentException("Field ${field.name} is null")
                }
            } else {
                json.put(field.name, toJsonValue(value))
            }
        }
        return json
    }

    private fun encodeMap(map: Map<*, *>): JSONObject {
        val json = JSONObject()
        for ((k, v) in map) {
            if (v == null) {
                when (nullPolicy) {
                    NullPolicy.NULL_SKIP -> continue
                    NullPolicy.NULL_WRITE -> json.put(k.toString(), JSONObject.NULL)
                    NullPolicy.NULL_THROW -> throw IllegalArgumentException("Map value for key '$k' is null")
                }
            } else {
                json.put(k.toString(), toJsonValue(v))
            }
        }
        return json
    }

    private fun encodeCollection(coll: Collection<*>): JSONArray {
        val arr = JSONArray()
        for (v in coll) {
            if (v == null) {
                when (nullPolicy) {
                    NullPolicy.NULL_SKIP -> continue
                    NullPolicy.NULL_WRITE -> arr.put(JSONObject.NULL)
                    NullPolicy.NULL_THROW -> throw IllegalArgumentException("Collection contains null")
                }
            } else {
                arr.put(toJsonValue(v))
            }
        }
        return arr
    }

    private fun encodeArray(array: Any): JSONArray {
        val length = java.lang.reflect.Array.getLength(array)
        val arr = JSONArray()
        for (i in 0 until length) {
            val v = java.lang.reflect.Array.get(array, i)
            if (v == null) {
                when (nullPolicy) {
                    NullPolicy.NULL_SKIP -> continue
                    NullPolicy.NULL_WRITE -> arr.put(JSONObject.NULL)
                    NullPolicy.NULL_THROW -> throw IllegalArgumentException("Array contains null")
                }
            } else {
                arr.put(toJsonValue(v))
            }
        }
        return arr
    }

    private fun toJsonValue(value: Any): Any = when {
        value is String -> value
        value is Number -> value
        value is Boolean -> value
        value is Map<*, *> -> encodeMap(value)
        value is Collection<*> -> encodeCollection(value)
        value is Array<*> -> encodeArray(value)
        else -> encodeBean(value)
    }

    // ==================== 解码 ====================

    @Suppress("UNCHECKED_CAST", "DEPRECATION")
    private fun <T> decodeBean(json: JSONObject, clazz: Class<T>): T {
        val constructor = clazz.getDeclaredConstructor().apply { isAccessible = true }
        val instance = constructor.newInstance()
        val fields = getSerializableFields(clazz)
        for (field in fields) {
            field.isAccessible = true
            val name = field.name
            if (json.has(name) && !json.isNull(name)) {
                val value = convertJsonValue(json.get(name), field.type, field.genericType)
                field.set(instance, value)
            }
        }
        return instance
    }

    private fun convertJsonValue(jsonValue: Any?, targetType: Class<*>, genericType: java.lang.reflect.Type?): Any? {
        return when {
            targetType == String::class.java -> jsonValue.toString()
            targetType.isPrimitive || Number::class.java.isAssignableFrom(targetType) -> convertNumber(jsonValue, targetType)
            targetType == Boolean::class.java || targetType == Boolean::class.javaPrimitiveType -> jsonValue
            targetType.isArray -> convertArray(jsonValue, targetType.componentType!!)
            Collection::class.java.isAssignableFrom(targetType) -> convertCollection(jsonValue, genericType)
            Map::class.java.isAssignableFrom(targetType) -> convertMap(jsonValue, genericType)
            else -> {
                // 嵌套 POJO
                if (jsonValue is JSONObject) {
                    decodeBean(jsonValue, targetType)
                } else {
                    jsonValue
                }
            }
        }
    }

    private fun convertNumber(jsonValue: Any?, targetType: Class<*>): Any? {
        val num = jsonValue as? Number ?: return null
        return when {
            targetType == Int::class.java || targetType == Int::class.javaPrimitiveType -> num.toInt()
            targetType == Long::class.java || targetType == Long::class.javaPrimitiveType -> num.toLong()
            targetType == Double::class.java || targetType == Double::class.javaPrimitiveType -> num.toDouble()
            targetType == Float::class.java || targetType == Float::class.javaPrimitiveType -> num.toFloat()
            targetType == Short::class.java || targetType == Short::class.javaPrimitiveType -> num.toShort()
            targetType == Byte::class.java || targetType == Byte::class.javaPrimitiveType -> num.toByte()
            else -> num
        }
    }

    private fun convertArray(jsonValue: Any?, componentType: Class<*>): Any {
        val list: List<*> = if (jsonValue is JSONArray) {
            jsonArrayToList(jsonValue)
        } else if (jsonValue is Collection<*>) {
            jsonValue.toList()
        } else {
            throw IllegalArgumentException("Expected array/collection for ${componentType}")
        }
        // 为基本类型创建正确的原始数组类型
        val arr: Any = if (componentType.isPrimitive) {
            java.lang.reflect.Array.newInstance(componentType, list.size)
        } else {
            arrayOfNulls<Any?>(list.size)
        }
        for (i in list.indices) {
            java.lang.reflect.Array.set(arr, i, convertJsonValue(list[i], componentType, null))
        }
        return arr
    }

    private fun convertCollection(jsonValue: Any?, genericType: java.lang.reflect.Type?): Collection<*> {
        val list: List<*> = if (jsonValue is JSONArray) {
            jsonArrayToList(jsonValue)
        } else if (jsonValue is Collection<*>) {
            jsonValue.toList()
        } else {
            throw IllegalArgumentException("Expected collection")
        }
        val elementType = (genericType as? ParameterizedType)?.actualTypeArguments?.firstOrNull() as? Class<*> ?: Any::class.java
        val result = mutableListOf<Any?>()
        for (v in list) {
            val converted = convertJsonValue(v, elementType, null)
            if (converted != null) result.add(converted)
        }
        return result
    }

    private fun convertMap(jsonValue: Any?, genericType: java.lang.reflect.Type?): Map<*, *> {
        val jsonObj = if (jsonValue is JSONObject) jsonValue else throw IllegalArgumentException("Expected object for Map")
        val keyType = (genericType as? ParameterizedType)?.actualTypeArguments?.get(0) as? Class<*> ?: String::class.java
        val valueType = (genericType as? ParameterizedType)?.actualTypeArguments?.get(1) as? Class<*> ?: Any::class.java
        val result = mutableMapOf<Any, Any?>()
        val iterator = jsonObj.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            val k = if (keyType == String::class.java) key else convertJsonValue(key, keyType, null)
            val v = convertJsonValue(jsonObj.get(key), valueType, null)
            if (k != null) result[k] = v
        }
        return result
    }

    // ==================== 反射缓存 ====================

    /** 返回可序列化的字段（非 static、非 transient、非合成、非 Kotlin 合成）。 */
    private fun getSerializableFields(clazz: Class<*>): List<Field> {
        return FIELD_CACHE.getOrPut(clazz) {
            val fields = mutableListOf<Field>()
            var current: Class<*>? = clazz
            while (current != null && current != Any::class.java) {
                for (f in current.declaredFields) {
                    if (isSerializableField(f)) {
                        fields.add(f)
                    }
                }
                current = current.superclass
            }
            fields
        }
    }

    private fun isSerializableField(f: Field): Boolean {
        val mods = f.modifiers
        if (Modifier.isStatic(mods) || Modifier.isTransient(mods) || f.isSynthetic) return false
        // Kotlin 合成字段：$stable、$serializer、$$delegate 等
        val name = f.name
        if (name.startsWith("$") || name.contains("$")) return false
        return true
    }

    /**
     * 将 JSONArray 转为 List<Any>（org.json 无 toList 扩展）。
     */
    private fun jsonArrayToList(array: JSONArray): List<Any> {
        val list = mutableListOf<Any>()
        for (i in 0 until array.length()) {
            list.add(array.get(i))
        }
        return list
    }

    private val FIELD_CACHE = java.util.concurrent.ConcurrentHashMap<Class<*>, List<Field>>()
}

/** null 处理策略。 */
enum class NullPolicy {
    /** 跳过 null 字段（默认，体积最小）。 */
    NULL_SKIP,
    /** 写入 null（显式 {"a":null}）。 */
    NULL_WRITE,
    /** 遇到 null 抛异常。 */
    NULL_THROW
}