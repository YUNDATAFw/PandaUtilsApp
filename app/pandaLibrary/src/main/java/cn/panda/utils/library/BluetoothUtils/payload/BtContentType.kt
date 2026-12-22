package cn.panda.utils.library.BluetoothUtils.payload

/** 载荷内容类型，映射到帧 Header 中的紧凑整数码 `ct`。 */
enum class BtContentType(val code: Int, val mime: String, val compressible: Boolean) {
    RAW(0, "application/octet-stream", false),
    TEXT(1, "text/plain; charset=utf-8", true),
    JSON(2, "application/json; charset=utf-8", true),
    MSGPACK(3, "application/x-msgpack", true),
    PROTOBUF(4, "application/x-protobuf", false),
    FILE_CHUNK(5, "application/x-bt-file-chunk", false),
    BATCH(6, "application/x-bt-batch", true);

    companion object {
        @JvmStatic
        fun fromCode(code: Int): BtContentType =
            entries.firstOrNull { it.code == code } ?: RAW
    }
}
