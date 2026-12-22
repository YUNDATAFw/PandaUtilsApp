package cn.panda.utils.library.BluetoothUtils.model

import java.util.UUID

/** 两端一致的自定义 GATT 服务/特征值定义。 */
data class GattProfile(
    val serviceUuid: UUID,
    /** 对端写入、本端 Server 接收的特征值。 */
    val writeCharacteristic: UUID,
    /** 本端 Notify、对端订阅的特征值。 */
    val notifyCharacteristic: UUID,
    /** 可读的设备信息特征值；为 null 时跳过读取。 */
    val deviceInfoCharacteristic: UUID? = null,
    /** Client Characteristic Configuration Descriptor，标准 0x2902。 */
    val cccdUuid: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
) {
    companion object {
        @JvmStatic
        @JvmOverloads
        fun create(
            serviceUuid: UUID,
            writeCharacteristic: UUID,
            notifyCharacteristic: UUID,
            deviceInfoCharacteristic: UUID? = null
        ): GattProfile = GattProfile(serviceUuid, writeCharacteristic, notifyCharacteristic, deviceInfoCharacteristic)
    }
}
