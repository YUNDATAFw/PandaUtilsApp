package cn.panda.utils.library.BluetoothUtils.model

/** 单条链路运行时参数，由 BtConfig 生成并在建连时传入传输层。 */
data class LinkOptions(
    val requestMtu: Int = 517,
    val ackTimeoutMs: Long = 3_000L,
    val maxRetries: Int = 2,
    val autoReconnect: Boolean = true,
    val requireBonding: Boolean = false,
    val maxMessageBytes: Int = 64 * 1024,
    val maxHeaderBytes: Int = 256,
    val maxTransferBytes: Long = 64L * 1024 * 1024
)
