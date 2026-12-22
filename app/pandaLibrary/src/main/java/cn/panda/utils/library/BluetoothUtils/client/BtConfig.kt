package cn.panda.utils.library.BluetoothUtils.client

import android.content.Context
import cn.panda.utils.library.BluetoothUtils.interceptor.BtInterceptor
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.DeviceIdPolicy
import cn.panda.utils.library.BluetoothUtils.model.GattProfile
import cn.panda.utils.library.BluetoothUtils.model.RetryPolicy
import cn.panda.utils.library.BluetoothUtils.payload.BtCodecRegistry
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode
import java.util.UUID

/** 蓝牙组件不可变配置快照，由 [BtConfig.Builder] 构建。 */
class BtConfig internal constructor(
    val context: Context?,
    val profile: GattProfile,
    val requestMtu: Int,
    val ackTimeoutMs: Long,
    val maxRetries: Int,
    val autoReconnect: Boolean,
    val requireBonding: Boolean,
    val maxMessageBytes: Int,
    val maxHeaderBytes: Int,
    val maxTransferBytes: Long,
    val compressMode: CompressMode,
    val compressThreshold: Int,
    val deviceIdPolicy: DeviceIdPolicy,
    val deviceId: String,
    val deviceNickname: String,
    val appVersion: String,
    val authMode: AuthMode,
    val authSecret: String?,
    val defaultHeaders: Map<String, List<String>>,
    val interceptors: List<BtInterceptor>,
    val retryPolicy: RetryPolicy,
    val codecRegistry: BtCodecRegistry
) {

    class Builder @JvmOverloads constructor(context: Context? = null) {
        private val context: Context? = context
        private var profile: GattProfile = GattProfile(DEFAULT_SERVICE_UUID, DEFAULT_WRITE_UUID, DEFAULT_NOTIFY_UUID, DEFAULT_DEVICE_INFO_UUID)
        private var requestMtu: Int = 517
        private var ackTimeoutMs: Long = 3_000L
        private var maxRetries: Int = 2
        private var autoReconnect: Boolean = true
        private var requireBonding: Boolean = false
        private var maxMessageBytes: Int = 64 * 1024
        private var maxHeaderBytes: Int = 256
        private var maxTransferBytes: Long = 64L * 1024 * 1024
        private var compressMode: CompressMode = CompressMode.AUTO
        private var compressThreshold: Int = 64
        private var deviceIdPolicy: DeviceIdPolicy = DeviceIdPolicy.EPHEMERAL
        private var explicitDeviceId: String? = null
        private var deviceNickname: String = ""
        private var appVersion: String = ""
        private var authMode: AuthMode = AuthMode.NONE
        private var authSecret: String? = null
        private val defaultHeaders = LinkedHashMap<String, List<String>>()
        private val interceptors = ArrayList<BtInterceptor>()
        private var retryPolicy: RetryPolicy = RetryPolicy(maxRetries = 2)
        private var codecRegistry: BtCodecRegistry = BtCodecRegistry.createDefault()

        fun profile(profile: GattProfile) = apply { this.profile = profile }
        fun serviceUuid(uuid: UUID) = apply { this.profile = this.profile.copy(serviceUuid = uuid) }
        fun writeCharacteristic(uuid: UUID) = apply { this.profile = this.profile.copy(writeCharacteristic = uuid) }
        fun notifyCharacteristic(uuid: UUID) = apply { this.profile = this.profile.copy(notifyCharacteristic = uuid) }
        fun deviceInfoCharacteristic(uuid: UUID?) = apply { this.profile = this.profile.copy(deviceInfoCharacteristic = uuid) }

        fun requestMtu(mtu: Int) = apply { this.requestMtu = mtu.coerceIn(23, 517) }
        fun ackTimeoutMs(timeoutMs: Long) = apply { this.ackTimeoutMs = timeoutMs.coerceAtLeast(100L) }
        fun maxRetries(count: Int) = apply {
            this.maxRetries = count.coerceAtLeast(0)
            this.retryPolicy = this.retryPolicy.copy(maxRetries = this.maxRetries)
        }
        fun autoReconnect(enabled: Boolean) = apply { this.autoReconnect = enabled }
        fun requireBonding(required: Boolean) = apply { this.requireBonding = required }
        fun maxMessageBytes(bytes: Int) = apply { this.maxMessageBytes = bytes.coerceAtLeast(BtFrameMinSize) }
        fun maxHeaderBytes(bytes: Int) = apply { this.maxHeaderBytes = bytes.coerceAtLeast(1) }
        fun maxTransferBytes(bytes: Long) = apply { this.maxTransferBytes = bytes.coerceAtLeast(1L) }

        fun compressMode(mode: CompressMode) = apply { this.compressMode = mode }
        fun compressThreshold(bytes: Int) = apply { this.compressThreshold = bytes.coerceAtLeast(1) }

        fun deviceIdPolicy(policy: DeviceIdPolicy) = apply { this.deviceIdPolicy = policy }
        fun explicitDeviceId(id: String) = apply {
            this.explicitDeviceId = id
            this.deviceIdPolicy = DeviceIdPolicy.EXPLICIT
        }
        fun deviceNickname(name: String) = apply { this.deviceNickname = name }
        fun appVersion(version: String) = apply { this.appVersion = version }
        fun authMode(mode: AuthMode) = apply { this.authMode = mode }

        /** PIN / PSK 共享秘密；[AuthMode.PIN] 与 [AuthMode.PRE_SHARED_KEY] 必填。 */
        fun authSecret(secret: String?) = apply { this.authSecret = secret }

        /** 设置默认 Header，同名覆盖、其余追加；大小写不敏感。 */
        fun defaultHeader(name: String, value: String) = apply {
            defaultHeaders[name] = listOf(value)
        }

        fun defaultHeader(name: String, values: List<String>) = apply {
            defaultHeaders[name] = values.toList()
        }

        fun defaultHeaders(headers: Map<String, List<String>>) = apply {
            for ((key, value) in headers) defaultHeaders[key] = value.toList()
        }

        fun addInterceptor(interceptor: BtInterceptor) = apply { interceptors.add(interceptor) }
        fun retryPolicy(policy: RetryPolicy) = apply { this.retryPolicy = policy }
        fun codecRegistry(registry: BtCodecRegistry) = apply { this.codecRegistry = registry }

        fun build(): BtConfig {
            val id = when (deviceIdPolicy) {
                DeviceIdPolicy.EPHEMERAL -> UUID.randomUUID().toString()
                DeviceIdPolicy.PERSISTENT -> resolvePersistentId()
                DeviceIdPolicy.EXPLICIT -> explicitDeviceId?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("explicitDeviceId is required for EXPLICIT policy")
            }
            return BtConfig(
                context = context,
                profile = profile,
                requestMtu = requestMtu,
                ackTimeoutMs = ackTimeoutMs,
                maxRetries = maxRetries,
                autoReconnect = autoReconnect,
                requireBonding = requireBonding,
                maxMessageBytes = maxMessageBytes,
                maxHeaderBytes = maxHeaderBytes,
                maxTransferBytes = maxTransferBytes,
                compressMode = compressMode,
                compressThreshold = compressThreshold,
                deviceIdPolicy = deviceIdPolicy,
                deviceId = id,
                deviceNickname = deviceNickname,
                appVersion = appVersion,
                authMode = authMode,
                authSecret = authSecret,
                defaultHeaders = defaultHeaders.toMap(),
                interceptors = interceptors.toList(),
                retryPolicy = retryPolicy.copy(maxRetries = maxRetries),
                codecRegistry = codecRegistry
            )
        }

        private fun resolvePersistentId(): String {
            val ctx = context ?: throw IllegalArgumentException("Context is required for PERSISTENT deviceIdPolicy")
            val prefs = ctx.getSharedPreferences("panda_bluetooth_identity", Context.MODE_PRIVATE)
            val existing = prefs.getString("deviceId", null)
            if (!existing.isNullOrBlank()) return existing
            val generated = UUID.randomUUID().toString()
            prefs.edit().putString("deviceId", generated).apply()
            return generated
        }
    }

    companion object {
        val DEFAULT_SERVICE_UUID: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val DEFAULT_WRITE_UUID: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val DEFAULT_NOTIFY_UUID: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val DEFAULT_DEVICE_INFO_UUID: UUID = UUID.fromString("6e400004-b5a3-f393-e0a9-e50e24dcca9e")
        private const val BtFrameMinSize = 15

        @JvmStatic
        fun builder(context: Context? = null): Builder = Builder(context)
    }
}

/** Kotlin DSL：`BtConfig { requestMtu(517); defaultHeader("appName", "Demo") }`。 */
inline fun btConfig(block: BtConfig.Builder.() -> Unit): BtConfig =
    BtConfig.Builder().apply(block).build()
