package cn.panda.utils.library.BluetoothUtils.permission

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult

/**
 * 蓝牙权限与系统开关判定（库只报告，不弹权限框）。
 *
 * - API 31+：BLUETOOTH_SCAN / BLUETOOTH_CONNECT / BLUETOOTH_ADVERTISE
 * - API 24–30：BLUETOOTH / BLUETOOTH_ADMIN + ACCESS_FINE_LOCATION
 */
object BtPermissions {

    @JvmStatic
    fun required(context: Context): List<String> = requiredForApi(Build.VERSION.SDK_INT)

    @JvmStatic
    fun requiredForApi(apiLevel: Int): List<String> = if (apiLevel >= 31) {
        listOf(
            android.Manifest.permission.BLUETOOTH_SCAN,
            android.Manifest.permission.BLUETOOTH_CONNECT,
            android.Manifest.permission.BLUETOOTH_ADVERTISE
        )
    } else {
        listOf(
            android.Manifest.permission.BLUETOOTH,
            android.Manifest.permission.BLUETOOTH_ADMIN,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        )
    }

    @JvmStatic
    fun missing(context: Context): List<String> = required(context).filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    @JvmStatic
    fun adapter(context: Context): BluetoothAdapter? {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter ?: BluetoothAdapter.getDefaultAdapter()
    }

    @JvmStatic
    fun isBluetoothEnabled(context: Context): Boolean =
        adapter(context)?.isEnabled == true

    /** 统一前置检查：Unsupported / BluetoothDisabled / PermissionDenied / OK。 */
    @JvmStatic
    fun check(context: Context): BtResult<Unit> {
        val bluetooth = adapter(context)
            ?: return BtResult.failure(BtError.Unsupported(message = "Bluetooth adapter is unavailable"))
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return BtResult.failure(BtError.Unsupported(message = "Device does not support Bluetooth LE"))
        }
        if (!bluetooth.isEnabled) {
            return BtResult.failure(BtError.BluetoothDisabled())
        }
        val missing = missing(context)
        if (missing.isNotEmpty()) {
            return BtResult.failure(
                BtError.PermissionDenied(
                    message = "Missing Bluetooth permissions: ${missing.joinToString()}",
                    missingPermissions = missing
                )
            )
        }
        return BtResult.success(Unit)
    }
}
