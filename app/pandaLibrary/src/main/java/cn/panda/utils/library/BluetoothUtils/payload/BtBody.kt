package cn.panda.utils.library.BluetoothUtils.payload

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset

/**
 * 待发送的载荷信封（对齐 OkHttp RequestBody）。
 *
 * - [BytesBody] 为一次性内存载荷，支持压缩与普通分帧；
 * - [StreamBody] 为可重复打开的流载荷，供 Step 6 的窗口文件传输使用，不整体载入内存。
 */
sealed interface BtBody {
    val contentType: BtContentType
    val byteSize: Long
    val isStreaming: Boolean
    val isCompressible: Boolean get() = contentType.compressible

    /** 内存载荷转字节；流载荷调用会抛 [UnsupportedOperationException]。 */
    fun toBytes(): ByteArray

    /** 打开输入流；流载荷每次调用返回新流以支持重传。 */
    fun openStream(): InputStream

    class BytesBody(
        override val contentType: BtContentType,
        private val data: ByteArray
    ) : BtBody {
        override val byteSize: Long = data.size.toLong()
        override val isStreaming: Boolean = false
        override fun toBytes(): ByteArray = data.copyOf()
        override fun openStream(): InputStream = ByteArrayInputStream(data)
    }

    class StreamBody(
        override val contentType: BtContentType,
        override val byteSize: Long,
        private val streamFactory: () -> InputStream
    ) : BtBody {
        override val isStreaming: Boolean = true
        override val isCompressible: Boolean = false
        override fun toBytes(): ByteArray =
            throw UnsupportedOperationException("Stream body must be sent via BtTransfer")
        override fun openStream(): InputStream = streamFactory()
    }

    companion object {
        @JvmStatic
        @JvmOverloads
        fun raw(bytes: ByteArray, contentType: BtContentType = BtContentType.RAW): BtBody =
            BytesBody(contentType, bytes.copyOf())

        @JvmStatic
        @JvmOverloads
        fun text(text: String, charset: Charset = Charsets.UTF_8): BtBody =
            BytesBody(BtContentType.TEXT, text.toByteArray(charset))

        @JvmStatic
        fun json(json: String): BtBody =
            BytesBody(BtContentType.JSON, json.toByteArray(Charsets.UTF_8))

        @JvmStatic
        fun <T> of(value: T, codec: BtCodec<T>): BtBody =
            BytesBody(codec.contentType, codec.serialize(value))

        @JvmStatic
        fun msgpack(map: Map<String, Any?>): BtBody =
            of(map, BtCodec.msgpackMap())

        @JvmStatic
        @JvmOverloads
        fun file(file: File, progress: ProgressListener? = null): BtBody {
            if (!file.isFile) {
                throw BtError.TransferFailed("File does not exist: ${file.path}")
            }
            return StreamBody(BtContentType.FILE_CHUNK, file.length()) {
                readFile(file, progress)
            }
        }

        @JvmStatic
        @JvmOverloads
        fun fromStream(
            streamFactory: () -> InputStream,
            totalBytes: Long,
            contentType: BtContentType = BtContentType.FILE_CHUNK
        ): BtBody = StreamBody(contentType, totalBytes, streamFactory)

        private fun readFile(file: File, progress: ProgressListener?): InputStream {
            return try {
                val bytes = ByteArray(file.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                FileInputStream(file).use { input ->
                    var offset = 0
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (offset + read > bytes.size) {
                            throw BtError.TransferFailed("File grew while reading: ${file.path}")
                        }
                        System.arraycopy(buffer, 0, bytes, offset, read)
                        offset += read
                        progress?.onProgress(offset.toLong(), bytes.size.toLong(), offset == bytes.size)
                    }
                }
                ByteArrayInputStream(bytes)
            } catch (e: IOException) {
                throw BtError.TransferFailed("Read file failed: ${e.message}", e)
            }
        }
    }
}
