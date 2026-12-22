package cn.panda.utils.library.BluetoothUtils.scan

/** 扫描发现的对端设备摘要（广播短 ID 为「自称」，不是可信身份）。 */
data class BtDevice(
    val address: String,
    val name: String? = null,
    val rssi: Int = 0,
    val shortDeviceId: String? = null,
    val protocolVersion: Int = 1,
    val capabilities: Int = 0,
    val seenAtMs: Long = System.currentTimeMillis()
)
