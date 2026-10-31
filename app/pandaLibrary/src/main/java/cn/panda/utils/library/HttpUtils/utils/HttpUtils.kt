package cn.panda.utils.library.HttpUtils.utils

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Locale

object HttpUtils {

    /**
     * 格式化文件大小。
     *
     * 固定 `Locale.US`：避免在德语/法语等区域出现 `1,00 KB` 这类小数点，
     * 让日志、UI 文案与跨端对比保持一致。
     */
    fun formatFileSize(bytes: Long): String = when {
        bytes < 0 -> "Unknown"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.2f KB", bytes / 1024.0)
        bytes < 1024 * 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    }

    /**
     * 从 URL 提取下载文件名。
     *
     * 修正点：`https://example.com` / `https://example.com:8080` 这类**没有 path** 的 URL
     * 以前会把 host 当成文件名，现在统一返回 `"download"`。
     */
    fun getFileNameFromUrl(url: String): String {
        val clean = url.substringBefore("?").substringBefore("#")
        val hasScheme = clean.contains("://")
        val afterScheme = clean.substringAfter("://", clean)
        val slash = afterScheme.indexOf('/')
        if (slash < 0) {
            // 带 scheme 但没 path（https://example.com）→ host 不能当文件名；
            // 无 scheme 的裸文件名保持旧行为。
            return if (hasScheme) "download" else afterScheme.ifBlank { "download" }
        }
        val path = afterScheme.substring(slash + 1)
        return path.substringAfterLast('/', "").ifBlank { "download" }
    }

    fun guessMimeType(fileName: String): MediaType {
        // 固定 Locale.US：土耳其语等区域下 "I".lowercase() 会变成 "ı"，导致扩展名匹配失败
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "mp4" -> "video/mp4"
            "avi" -> "video/x-msvideo"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "txt" -> "text/plain"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js" -> "application/javascript"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz" -> "application/gzip"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "apk" -> "application/vnd.android.package-archive"
            "ttf" -> "font/ttf"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "csv" -> "text/csv"
            else -> "application/octet-stream"
        }.toMediaType()
    }

    fun createJsonBody(json: String): RequestBody =
        json.toRequestBody("application/json; charset=utf-8".toMediaType())

    fun createFormPart(name: String, value: String): MultipartBody.Part =
        MultipartBody.Part.createFormData(name, value)

    fun createFilePart(name: String, file: File, mediaType: MediaType? = null): MultipartBody.Part {
        val mt = mediaType ?: guessMimeType(file.name)
        val body = RequestBody.create(mt, file)
        return MultipartBody.Part.createFormData(name, file.name, body)
    }

    fun createFilePart(name: String, filename: String, file: File, mediaType: MediaType? = null): MultipartBody.Part {
        val mt = mediaType ?: guessMimeType(file.name)
        val body = RequestBody.create(mt, file)
        return MultipartBody.Part.createFormData(name, filename, body)
    }
}
