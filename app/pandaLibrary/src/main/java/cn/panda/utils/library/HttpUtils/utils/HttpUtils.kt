package cn.panda.utils.library.HttpUtils.utils

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

object HttpUtils {

    fun formatFileSize(bytes: Long): String = when {
        bytes < 0 -> "Unknown"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.2f KB".format(bytes / 1024.0)
        bytes < 1024 * 1024 * 1024 -> "%.2f MB".format(bytes / (1024.0 * 1024))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    }

    fun getFileNameFromUrl(url: String): String {
        val clean = url.substringBefore("?").substringBefore("#")
        val path = clean.substringAfter("://").substringAfter("/")
        return path.substringAfterLast("/").ifBlank { "download" }
    }

    fun guessMimeType(fileName: String): MediaType {
        val ext = fileName.substringAfterLast('.', "").lowercase()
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
