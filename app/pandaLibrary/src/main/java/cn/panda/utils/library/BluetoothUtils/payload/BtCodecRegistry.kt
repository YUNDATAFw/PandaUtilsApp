package cn.panda.utils.library.BluetoothUtils.payload

import java.util.concurrent.ConcurrentHashMap

/** 内容编解码器注册表，可按 contentType 扩展自定义序列化。 */
class BtCodecRegistry private constructor() {

    private val codecs = ConcurrentHashMap<Int, BtCodec<*>>()

    fun register(codec: BtCodec<*>) {
        codecs[codec.contentType.code] = codec
    }

    fun resolve(contentType: BtContentType): BtCodec<*>? = codecs[contentType.code]

    fun unregister(contentType: BtContentType) {
        codecs.remove(contentType.code)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> decode(contentType: BtContentType, bytes: ByteArray): T? {
        val codec = resolve(contentType) ?: return null
        return (codec as BtCodec<T>).deserialize(bytes)
    }

    companion object {
        @JvmStatic
        fun createDefault(): BtCodecRegistry = BtCodecRegistry().apply {
            register(BtCodec.BYTES)
            register(BtCodec.StringCodec())
            register(BtCodec.MsgPackMapCodec)
        }

        @JvmStatic
        val DEFAULT: BtCodecRegistry = createDefault()
    }
}
