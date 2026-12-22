package cn.panda.utils.library.BluetoothUtils.model

/** 单条 GATT 链路上的本地角色；对上层 BtLink 透明，仅供调试与日志。 */
enum class BtRole {
    /** 本端主动发起连接。 */
    CLIENT,

    /** 本端接受对端连接。 */
    SERVER
}
