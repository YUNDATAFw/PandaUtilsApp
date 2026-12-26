package cn.panda.utils.library.BluetoothUtils.scan

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Build
import android.os.Handler
import android.os.Looper
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

/**
 * BLE 扫描器（Nordic 不负责扫描，此处基于 Android 原生 [android.bluetooth.le.BluetoothLeScanner]）。
 *
 * 权限与系统开关由 [BtPermissions.check] 统一判定；短扫描窗口，避免后台耗电。
 */
class BtScanner internal constructor(
    private val config: BtConfig,
    private val filter: ScanFilter = ScanFilter()
) {

    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private val seen = ConcurrentHashMap<String, BtDevice>()
    private val rawCounter = AtomicInteger(0)
    private val rawSignatures = ConcurrentHashMap<String, AtomicInteger>()

    /** 原始扫描回调计数（未过滤），用于定位「系统未回调」还是「过滤丢弃」。 */
    val rawScanCount: Int get() = rawCounter.get()

    /** 前若干种广播包特征及出现次数（不含 MAC），便于联调排障。 */
    val rawScanSummary: String
        get() = rawSignatures.entries.take(6).joinToString("; ") { "${it.key}x${it.value.get()}" }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            recordRaw(result)
            val device = parse(result) ?: return
            if (device.rssi < filter.minRssi) return
            seen[device.address] = device
            try {
                onFound?.invoke(device)
                onPeerDiscovered?.invoke(device)
            } catch (t: Throwable) {
                BtLog.warn("扫描回调抛异常（已隔离）", t)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            started.set(false)
            BtLog.warn("BLE 扫描失败: errorCode=$errorCode")
            try {
                onError?.invoke(BtError.ScanFailed("BLE scan failed: $errorCode", gattStatus = errorCode))
            } catch (t: Throwable) {
                BtLog.warn("扫描错误回调抛异常（已隔离）", t)
            }
        }
    }

    private var onFound: ((BtDevice) -> Unit)? = null
    private var onError: ((BtError) -> Unit)? = null

    /** 由 BluetoothClient 注入，实现发现即按仲裁发起连接。 */
    internal var onPeerDiscovered: ((BtDevice) -> Unit)? = null

    val discoveredDevices: List<BtDevice> get() = seen.values.toList()

    fun start(
        onFound: (BtDevice) -> Unit,
        onError: (BtError) -> Unit = {}
    ): BtResult<Unit> {
        if (closed.get()) return BtResult.failure(BtError.Closed())
        val check = BtPermissions.check(
            config.context ?: return BtResult.failure(BtError.Unsupported(message = "Context is required"))
        )
        if (check.isFailure) return check
        if (!started.compareAndSet(false, true)) return BtResult.success(Unit)

        this.onFound = onFound
        this.onError = onError
        return try {
            val leScanner = BtPermissions.adapter(config.context!!)?.bluetoothLeScanner
                ?: return BtResult.failure<Unit>(BtError.Unsupported(message = "BluetoothLeScanner unavailable")).also {
                    started.set(false)
                }
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            leScanner.startScan(emptyList(), settings, callback)
            BtResult.success(Unit)
        } catch (t: Throwable) {
            started.set(false)
            BtResult.failure(BtError.ScanFailed(message = "Start BLE scan failed: ${t.message}", cause = t))
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        stopScanSafely()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        stop()
        onFound = null
        onError = null
        seen.clear()
    }

    private fun stopScanSafely() {
        val ctx = config.context ?: return
        try {
            BtPermissions.adapter(ctx)?.bluetoothLeScanner?.stopScan(callback)
        } catch (t: Throwable) {
            BtLog.warn("停止 BLE 扫描失败（已忽略）", t)
        }
    }

    private fun recordRaw(result: ScanResult) {
        rawCounter.incrementAndGet()
        if (rawSignatures.size >= 12) return
        val record = result.scanRecord
        val uuids = record?.serviceUuids?.take(3)?.joinToString("+") { it.uuid.toString().take(8) } ?: "-"
        val sparse = record?.manufacturerSpecificData
        val mfg = if (sparse == null || sparse.size() == 0) {
            "-"
        } else {
            (0 until minOf(sparse.size(), 3)).joinToString("+") {
                "0x%04X:%dB".format(sparse.keyAt(it), sparse.valueAt(it).size)
            }
        }
        val signature = "uuid=[$uuids],mfg=[$mfg]"
        rawSignatures.computeIfAbsent(signature) { AtomicInteger(0) }.incrementAndGet()
    }

    private fun parse(result: ScanResult): BtDevice? {
        val scanRecord = result.scanRecord ?: return null
        val serviceUuids = scanRecord.serviceUuids?.map { it.uuid }
        val serviceData = filter.serviceUuid?.let { scanRecord.getServiceData(android.os.ParcelUuid(it)) }
        if (!matchesService(serviceUuids, serviceData, filter.serviceUuid)) return null
        var manufacturer = scanRecord.getManufacturerSpecificData(BleGattServerManager.MANUFACTURER_ID)
            ?.takeIf { it.size >= 2 && (((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF)) == filter.appId }
        // 兼容旧版广播格式：manufacturerId=0x5041、载荷仅 3B shortId（无 appId 前缀）。
        if (manufacturer == null && filter.appId == BleGattServerManager.DEFAULT_APP_ID) {
            val legacy = scanRecord.getManufacturerSpecificData(BleGattServerManager.DEFAULT_APP_ID)
            if (legacy != null && legacy.size == BleGattServerManager.SHORT_ID_BYTES) {
                manufacturer = byteArrayOf(
                    (BleGattServerManager.DEFAULT_APP_ID ushr 8).toByte(),
                    BleGattServerManager.DEFAULT_APP_ID.toByte()
                ) + legacy
            }
        }
        if (filter.appId != null && manufacturer == null) return null
        // manufacturerData = [appId:2][shortDeviceId:3]；shortId 为「自称」，仅用于仲裁。
        val shortId = if (manufacturer != null && manufacturer.size >= 2 + BleGattServerManager.SHORT_ID_BYTES) {
            manufacturer.copyOfRange(2, 2 + BleGattServerManager.SHORT_ID_BYTES)
                .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        } else {
            serviceData?.let { String(it, Charsets.UTF_8) }
        }
        val device = result.device
        val name = try {
            if (Build.VERSION.SDK_INT >= 31) device.name else @Suppress("DEPRECATION") device.name
        } catch (_: SecurityException) {
            null
        }
        return BtDevice(
            address = device.address,
            name = name,
            rssi = result.rssi,
            shortDeviceId = shortId,
            seenAtMs = System.currentTimeMillis()
        )
    }

    companion object {
        /**
         * 广播匹配：广播包里的 128-bit Service UUID（serviceUuids）与可选的 serviceData 均可命中。
         * 本组件广播只带 Service UUID + manufacturerData，不带 serviceData，
         * 因此不能仅以 getServiceData 为过滤条件。
         */
        internal fun matchesService(
            advertisedUuids: List<UUID>?,
            serviceData: ByteArray?,
            expected: UUID?
        ): Boolean {
            if (expected == null) return true
            if (advertisedUuids?.any { it == expected } == true) return true
            return serviceData != null
        }
    }
}
