package cn.panda.utils.library.BluetoothUtils.model

/** 身份认证与会话加密模式；身份 ≠ 认证，默认明文。 */
enum class AuthMode {
    /** 默认：无认证，明文传输。 */
    NONE,

    /** A 屏显 6 位 PIN，B 输入，派生会话密钥做 HELLO/CHALLENGE HMAC。 */
    PIN,

    /** 双方已登录账号共享 PSK / 公钥校验。 */
    PRE_SHARED_KEY,

    /** 系统蓝牙配对（手机↔手机多为 Just Works，MITM 防护弱）。 */
    BONDING
}
