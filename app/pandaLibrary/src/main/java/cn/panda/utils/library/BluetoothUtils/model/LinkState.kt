package cn.panda.utils.library.BluetoothUtils.model

/**
 * 链路状态机。
 *
 * 关键约束：必须完成 Discover → MTU → CCCD 订阅（认证模式下再加 Authenticated）
 * 才进入 [Ready]；[Failed] 与 [Closed] 为终态，只派发一次。
 */
sealed class LinkState(val name: String) {
    data object Idle : LinkState("Idle")
    data object Advertising : LinkState("Advertising")
    data object Scanning : LinkState("Scanning")
    data object Connecting : LinkState("Connecting")
    data object Initializing : LinkState("Initializing")
    data object Authenticating : LinkState("Authenticating")
    data object Ready : LinkState("Ready")

    /** 断线后处于退避重连中。 */
    data class Disconnected(val backoffMs: Long = 0L, val cause: BtError? = null) :
        LinkState("Disconnected")

    data class Failed(val error: BtError) : LinkState("Failed")

    data object Closed : LinkState("Closed")

    val isReady: Boolean get() = this is Ready
    val isTerminal: Boolean get() = this is Failed || this is Closed

    override fun toString(): String = when (this) {
        is Disconnected -> "Disconnected(backoffMs=$backoffMs, cause=$cause)"
        is Failed -> "Failed(error=$error)"
        else -> name
    }

    companion object {
        @JvmStatic
        fun failed(error: BtError): Failed = Failed(error)

        /** 只比较状态类型，不比较 Disconnected/Failed 的载荷。 */
        @JvmStatic
        fun sameKind(a: LinkState, b: LinkState): Boolean = a::class == b::class
    }
}
