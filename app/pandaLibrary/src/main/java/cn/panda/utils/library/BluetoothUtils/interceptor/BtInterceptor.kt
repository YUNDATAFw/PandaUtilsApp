package cn.panda.utils.library.BluetoothUtils.interceptor

import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.model.LinkState

/**
 * 可插拔拦截器链（对齐 OkHttp Interceptor），用于 P3 的 PIN/PSK 认证与 AES-GCM 加密。
 *
 * - [onSend] / [onReceive] 可改写 payload、添加 Header 或置位 flags；
 * - 认证失败应抛出 [cn.panda.utils.library.BluetoothUtils.model.BtError.AuthFailed]；
 * - 协议/解密失败应抛出 [cn.panda.utils.library.BluetoothUtils.model.BtError.Protocol]；
 * - 拦截器抛出的异常由 [BtLink] 捕获并转成对应 BtError，绝不冒泡到 Binder 线程。
 */
interface BtInterceptor {

    fun onSend(context: Context): ByteArray = context.payload

    fun onReceive(context: Context): ByteArray = context.payload

    fun onStateChanged(state: LinkState) {}

    class Context(
        val direction: Direction,
        val stage: BtStage,
        val msgId: Int,
        val payload: ByteArray,
        val headers: MutableMap<String, List<String>>,
        var flags: Int,
        val peerDeviceId: String?
    ) {
        enum class Direction { SEND, RECEIVE }
    }

    companion object {
        /** Java 友好工厂。 */
        @JvmStatic
        @JvmOverloads
        fun create(
            onSend: (Context) -> ByteArray = { it.payload },
            onReceive: (Context) -> ByteArray = { it.payload }
        ): BtInterceptor = object : BtInterceptor {
            override fun onSend(context: Context): ByteArray = onSend(context)
            override fun onReceive(context: Context): ByteArray = onReceive(context)
        }
    }
}
