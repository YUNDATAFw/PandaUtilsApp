package cn.panda.utils.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Base64 编解码工具类
 *
 * 封装了 Android 平台下常用的 Base64 操作，包括字符串、字节数组、文件及图片的处理。
 * 使用 [Base64Mode] 枚举来统一管理编码模式。
 *
 */
object Base64Utils {

    /**
     * Base64 编码模式枚举
     *
     * 用于封装 [Base64] 的标志位，提供类型安全的配置。
     */
    enum class Base64Mode(val value: Int) {
        /**
         * 默认模式：可能会在每 76 个字符处插入换行符。
         */
        DEFAULT(Base64.DEFAULT),

        /**
         * 无换行模式：输出紧凑的字符串，**推荐用于网络传输和 JSON 交互**。
         */
        NO_WRAP(Base64.NO_WRAP),

        /**
         * URL 安全模式：将 '+' 替换为 '-'，'/' 替换为 '_'。
         */
        URL_SAFE(Base64.URL_SAFE),

        /**
         * 无填充模式：省略末尾的 '=' 填充字符。
         */
        NO_PADDING(Base64.NO_PADDING);
    }

    /**
     * 将字符串转换为 Base64 编码
     *
     * @param input 原始字符串
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     * @return Base64 编码后的字符串，如果输入为 null 则返回 null
     */
    @JvmOverloads
    fun stringToBase64(input: String?, mode: Base64Mode = Base64Mode.NO_WRAP): String? {
        if (input == null) return null
        val bytes = input.toByteArray(Charsets.UTF_8)
        return Base64.encodeToString(bytes, mode.value)
    }

    /**
     * 将 Base64 编码解码为字符串
     *
     * @param input Base64 编码字符串
     * @param mode 编码模式，必须与编码时使用的模式一致，默认为 [Base64Mode.NO_WRAP]
     * @return 解码后的原始字符串，如果输入为 null 则返回 null
     */
    @JvmOverloads
    fun base64ToString(input: String?, mode: Base64Mode = Base64Mode.NO_WRAP): String? {
        if (input == null) return null
        val bytes = Base64.decode(input, mode.value)
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * 将字节数组转换为 Base64 编码
     *
     * @param data 原始字节数组
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     * @return Base64 编码后的字符串
     */
    @JvmOverloads
    fun byteToBase64(data: ByteArray, mode: Base64Mode = Base64Mode.NO_WRAP): String {
        return Base64.encodeToString(data, mode.value)
    }

    /**
     * 将 Base64 编码解码为字节数组
     *
     * @param input Base64 编码字符串
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     * @return 解码后的字节数组
     */
    @JvmOverloads
    fun base64ToByte(input: String, mode: Base64Mode = Base64Mode.NO_WRAP): ByteArray {
        return Base64.decode(input, mode.value)
    }

    /**
     * 将 Bitmap 图片转换为 Base64 编码
     *
     * @param bitmap 图片对象
     * @param quality 压缩质量 (0-100)，100 表示无损
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     * @return Base64 编码后的字符串
     */
    @JvmOverloads
    fun bitmapToBase64(bitmap: Bitmap?, quality: Int = 100, mode: Base64Mode = Base64Mode.NO_WRAP): String {
        if (bitmap == null) return ""
        
        var bos: ByteArrayOutputStream? = null
        return try {
            bos = ByteArrayOutputStream()
            // 压缩图片为 JPEG 格式
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)
            val bitmapBytes = bos.toByteArray()
            Base64.encodeToString(bitmapBytes, mode.value)
        } finally {
            bos?.close()
        }
    }

    /**
     * 将 Base64 编码解码为 Bitmap 图片
     *
     * @param input Base64 编码字符串
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     * @return 解码后的 Bitmap 对象，如果解码失败则返回 null
     */
    @JvmOverloads
    fun base64ToBitmap(input: String?, mode: Base64Mode = Base64Mode.NO_WRAP): Bitmap? {
        if (input.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(input, mode.value)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * 将文件转换为 Base64 编码
     *
     * @param file 文件对象
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     * @return Base64 编码后的字符串
     */
    @JvmOverloads
    fun fileToBase64(file: File, mode: Base64Mode = Base64Mode.NO_WRAP): String {
        var inputFile: FileInputStream? = null
        return try {
            inputFile = FileInputStream(file)
            val buffer = ByteArray(file.length().toInt())
            inputFile.read(buffer)
            Base64.encodeToString(buffer, mode.value)
        } finally {
            inputFile?.close()
        }
    }

    /**
     * 将 Base64 编码解码并保存为文件
     *
     * @param input Base64 编码字符串
     * @param targetFile 目标文件对象
     * @param mode 编码模式，默认为 [Base64Mode.NO_WRAP]
     */
    @JvmOverloads
    fun base64ToFile(input: String, targetFile: File, mode: Base64Mode = Base64Mode.NO_WRAP) {
        var fos: FileOutputStream? = null
        try {
            val decodeBytes = Base64.decode(input, mode.value)
            fos = FileOutputStream(targetFile)
            fos.write(decodeBytes)
            fos.flush()
        } catch (e: IOException) {
            e.printStackTrace()
        } finally {
            fos?.close()
        }
    }
}
