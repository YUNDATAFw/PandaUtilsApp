package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.json.JsonCodec
import cn.panda.utils.library.HttpUtils.json.NullPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * H2-4 验收：JsonCodec 编解码。
 *
 * 覆盖：基本类型、数组、List/Set、Map、嵌套 POJO、继承链、合成字段过滤、null 策略。
 */
class JsonCodecTest {

    // ---------- 基本类型 ----------
    @Test
    fun encodePrimitiveTypes() {
        assertEquals("42", JsonCodec.DEFAULT.encode(42))
        assertEquals("3.14", JsonCodec.DEFAULT.encode(3.14))
        assertEquals("true", JsonCodec.DEFAULT.encode(true))
        assertEquals("\"hello\"", JsonCodec.DEFAULT.encode("hello"))
        assertEquals("null", JsonCodec.DEFAULT.encode(null))
    }

    // ---------- 数组 ----------
    @Test
    fun encodeIntArray() {
        val json = JsonCodec.DEFAULT.encode(intArrayOf(1, 2, 3))
        assertEquals("[1,2,3]", json)
    }

    @Test
    fun encodeStringArray() {
        val json = JsonCodec.DEFAULT.encode(arrayOf("a", "b", "c"))
        assertEquals("[\"a\",\"b\",\"c\"]", json)
    }

    // ---------- 集合 ----------
    @Test
    fun encodeList() {
        val json = JsonCodec.DEFAULT.encode(listOf(1, 2, 3))
        assertEquals("[1,2,3]", json)
    }

    @Test
    fun encodeSet() {
        val json = JsonCodec.DEFAULT.encode(setOf("x", "y"))
        assertEquals("[\"x\",\"y\"]", json)
    }

    @Test
    fun encodeNestedList() {
        val json = JsonCodec.DEFAULT.encode(listOf(listOf(1, 2), listOf(3)))
        assertEquals("[[1,2],[3]]", json)
    }

    // ---------- Map ----------
    @Test
    fun encodeMap() {
        val json = JsonCodec.DEFAULT.encode(mapOf("a" to 1, "b" to 2))
        val obj = JSONObject(json)
        assertEquals(1, obj.getInt("a"))
        assertEquals(2, obj.getInt("b"))
    }

    @Test
    fun encodeMapWithNullSkip() {
        val codec = JsonCodec.create(NullPolicy.NULL_SKIP)
        val json = codec.encode(mapOf("a" to 1, "b" to null))
        assertEquals("{\"a\":1}", json)
    }

    @Test
    fun encodeMapWithNullWrite() {
        val codec = JsonCodec.create(NullPolicy.NULL_WRITE)
        val json = codec.encode(mapOf("a" to 1, "b" to null))
        assertEquals("{\"a\":1,\"b\":null}", json)
    }

    // ---------- POJO ----------
    data class User(val name: String = "", val age: Int = 0, val email: String? = null)

    @Test
    fun encodeDataClass() {
        val user = User("Alice", 30, "alice@example.com")
        val json = JsonCodec.DEFAULT.encode(user)
        val obj = JSONObject(json)
        assertEquals("Alice", obj.getString("name"))
        assertEquals(30, obj.getInt("age"))
        assertEquals("alice@example.com", obj.getString("email"))
    }

    @Test
    fun encodeDataClassWithNullSkip() {
        val user = User("Bob", 25, null)
        val json = JsonCodec.DEFAULT.encode(user) // 默认 NULL_SKIP
        assertEquals("{\"name\":\"Bob\",\"age\":25}", json)
    }

    @Test
    fun encodeDataClassWithNullWrite() {
        val codec = JsonCodec.create(NullPolicy.NULL_WRITE)
        val user = User("Bob", 25, null)
        val json = codec.encode(user)
        assertEquals("{\"name\":\"Bob\",\"age\":25,\"email\":null}", json)
    }

    // ---------- 嵌套 POJO ----------
    data class Address(val city: String = "", val zip: String = "")
    data class Person(val name: String = "", val address: Address = Address("", ""))

    @Test
    fun encodeNestedPojo() {
        val person = Person("Carol", Address("Beijing", "100000"))
        val json = JsonCodec.DEFAULT.encode(person)
        val obj = JSONObject(json)
        assertEquals("Carol", obj.getString("name"))
        val addr = obj.getJSONObject("address")
        assertEquals("Beijing", addr.getString("city"))
        assertEquals("100000", addr.getString("zip"))
    }

    // ---------- 继承链 ----------
    open class Base(val id: Long)
    class Derived(id: Long, val label: String) : Base(id)

    @Test
    fun encodeInheritance() {
        val d = Derived(42L, "foo")
        val json = JsonCodec.DEFAULT.encode(d)
        val obj = JSONObject(json)
        assertEquals(42, obj.getLong("id"))
        assertEquals("foo", obj.getString("label"))
    }

    // ---------- 合成字段过滤 ----------
    data class WithCompanion(
        val realField: String,
        val another: Int
    ) {
        companion object {
            const val CONST = "const"
        }
    }

    @Test
    fun skipSyntheticFields() {
        val obj = WithCompanion("real", 123)
        val json = JsonCodec.DEFAULT.encode(obj)
        val j = JSONObject(json)
        assertEquals("real", j.getString("realField"))
        assertEquals(123, j.getInt("another"))
        assertTrue("不应包含 companion object 字段", !j.has("CONST"))
        assertTrue("不应包含 \$stable 等合成字段", !j.has("\$stable"))
    }

    // ---------- 解码 ----------
    @Test
    fun decodeSimplePojo() {
        val json = "{\"name\":\"Dave\",\"age\":40}"
        val user = JsonCodec.DEFAULT.decode(json, User::class.java)
        assertEquals("Dave", user.name)
        assertEquals(40, user.age)
    }

    @Test
    fun decodeWithDefaultNull() {
        val json = "{\"name\":\"Eve\",\"age\":22}" // email 缺失
        val user = JsonCodec.DEFAULT.decode(json, User::class.java)
        assertEquals("Eve", user.name)
        assertEquals(22, user.age)
        assertNull(user.email)
    }

    @Test
    fun decodeNestedPojo() {
        val json = "{\"name\":\"Frank\",\"address\":{\"city\":\"Shanghai\",\"zip\":\"200000\"}}"
        val person = JsonCodec.DEFAULT.decode(json, Person::class.java)
        assertEquals("Frank", person.name)
        assertEquals("Shanghai", person.address.city)
        assertEquals("200000", person.address.zip)
    }

    @Test
    fun decodeArray() {
        val json = "[1,2,3]"
        val arr = JsonCodec.DEFAULT.decode(json, IntArray::class.java)
        assertEquals(3, arr.size)
        assertEquals(2, arr[1])
    }
}