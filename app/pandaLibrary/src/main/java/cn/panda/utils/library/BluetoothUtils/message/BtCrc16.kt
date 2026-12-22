package cn.panda.utils.library.BluetoothUtils.message

/** CRC-16/CCITT-FALSE（多项式 0x1021，初值 0xFFFF），用于单帧完整性校验。 */
object BtCrc16 {

    private val TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var crc = i shl 8
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
            table[i] = crc
        }
    }

    @JvmStatic
    fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        val end = offset + length
        for (i in offset until end) {
            crc = ((crc shl 8) and 0xFFFF) xor TABLE[((crc ushr 8) xor (data[i].toInt() and 0xFF)) and 0xFF]
        }
        return crc and 0xFFFF
    }
}
