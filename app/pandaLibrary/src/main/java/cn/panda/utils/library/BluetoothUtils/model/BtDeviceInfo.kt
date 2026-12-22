package cn.panda.utils.library.BluetoothUtils.model

/**
 * 对端设备信息，建连后从 Device Info Characteristic 读取。
 *
 * 注意：这是设备「自称」的信息，可信身份需经 PIN / PRE_SHARED_KEY 握手验证。
 */
data class BtDeviceInfo(
    val deviceId: String,
    val nickname: String = "",
    val appVersion: String = "",
    val protocolVersion: Int = 1,
    val capabilities: Int = 0,
    val publicKey: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BtDeviceInfo) return false
        return deviceId == other.deviceId &&
            nickname == other.nickname &&
            appVersion == other.appVersion &&
            protocolVersion == other.protocolVersion &&
            capabilities == other.capabilities &&
            (publicKey?.contentEquals(other.publicKey) ?: (other.publicKey == null))
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + nickname.hashCode()
        result = 31 * result + appVersion.hashCode()
        result = 31 * result + protocolVersion
        result = 31 * result + capabilities
        result = 31 * result + (publicKey?.contentHashCode() ?: 0)
        return result
    }
}
