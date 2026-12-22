package cn.panda.utils.library.BluetoothUtils.scan

import java.util.UUID

/** 扫描过滤条件；按 serviceData / manufacturerData 匹配同 App 设备。 */
data class ScanFilter @JvmOverloads constructor(
    val serviceUuid: UUID? = null,
    /** 应用标识，写入广播 manufacturerData 前 2 字节以便快速过滤。 */
    val appId: Int? = null,
    val minRssi: Int = -100
)
