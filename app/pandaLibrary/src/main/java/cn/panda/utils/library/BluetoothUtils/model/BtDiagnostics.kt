package cn.panda.utils.library.BluetoothUtils.model

/** 运行时诊断快照，便于定位连接失败与队列积压。 */
data class BtDiagnostics(
    val state: LinkState = LinkState.Idle,
    val deviceId: String = "",
    val peerDeviceId: String? = null,
    val currentMtu: Int = 23,
    val queueDepth: Int = 0,
    val activeTransfers: Int = 0,
    val failureCount: Int = 0,
    val lastError: BtError? = null
)
