package cn.panda.utils.library.BluetoothUtils.payload

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.HttpUtils.json.JsonCodec
import cn.panda.utils.library.Registry.MsgPackCodec
import java.io.IOException
import java.nio.charset.Charset

/** 自定义对象 <-> 字节 编解码器。 */
interface BtCodec<T> {
    val contentType: BtContentType

    fun serialize(value: T): ByteArray

    fun deserialize(bytes: ByteArray): T

    object BYTES : BtCodec<ByteArray> {
        override val contentType: BtContentType = BtContentType.RAW
        override fun serialize(value: ByteArray): ByteArray = value.copyOf()
        override fun deserialize(bytes: ByteArray): ByteArray = bytes.copyOf()
    }

    class StringCodec(private val charset: Charset = Charsets.UTF_8) : BtCodec<String> {
        override val contentType: BtContentType = BtContentType.TEXT
        override fun serialize(value: String): ByteArray = value.toByteArray(charset)
        override fun deserialize(bytes: ByteArray): String = String(bytes, charset)
    }

    class JsonObjectCodec<T>(
        private val clazz: Class<T>,
        private val codec: JsonCodec = JsonCodec.DEFAULT
    ) : BtCodec<T> {
        override val contentType: BtContentType = BtContentType.JSON
        override fun serialize(value: T): ByteArray = codec.encode(value).toByteArray(Charsets.UTF_8)
        override fun deserialize(bytes: ByteArray): T =
            codec.decode(String(bytes, Charsets.UTF_8), clazz)
    }

    object MsgPackMapCodec : BtCodec<Map<String, Any?>> {
        override val contentType: BtContentType = BtContentType.MSGPACK
        override fun serialize(value: Map<String, Any?>): ByteArray = try {
            MsgPackCodec.pack(value)
        } catch (e: IOException) {
            throw BtError.Protocol(BtStage.RECEIVE, "MsgPack encode failed: ${e.message}", e)
        }

        @Suppress("UNCHECKED_CAST")
        override fun deserialize(bytes: ByteArray): Map<String, Any?> = try {
            val unpacked = MsgPackCodec.unpack(bytes)
            if (unpacked is Map<*, *>) {
                unpacked.entries.associate { it.key.toString() to it.value }
            } else {
                throw BtError.Protocol(BtStage.RECEIVE, "MsgPack payload is not a map")
            }
        } catch (e: IOException) {
            throw BtError.Protocol(BtStage.RECEIVE, "MsgPack decode failed: ${e.message}", e)
        }
    }

    companion object {
        @JvmStatic
        fun bytes(): BtCodec<ByteArray> = BYTES

        @JvmStatic
        @JvmOverloads
        fun string(charset: Charset = Charsets.UTF_8): BtCodec<String> = StringCodec(charset)

        @JvmStatic
        @JvmOverloads
        fun <T> json(clazz: Class<T>, codec: JsonCodec = JsonCodec.DEFAULT): BtCodec<T> =
            JsonObjectCodec(clazz, codec)

        @JvmStatic
        fun msgpackMap(): BtCodec<Map<String, Any?>> = MsgPackMapCodec
    }
}
