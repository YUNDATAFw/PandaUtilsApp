package cn.panda.utils.library.BluetoothUtils.model

/** 蓝牙操作所处阶段，用于错误归类与日志排查。 */
enum class BtStage {
    PERMISSION,
    SCAN,
    CONNECT,
    INIT,
    AUTH,
    SEND,
    RECEIVE,
    TRANSFER,
    CLOSE
}
