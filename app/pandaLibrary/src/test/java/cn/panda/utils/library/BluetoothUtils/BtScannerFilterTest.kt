package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner
import cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BtScannerFilterTest {

    private val serviceUuid = BtConfig.DEFAULT_SERVICE_UUID

    @Test
    fun matchesAdvertisedServiceUuidWithoutServiceData() {
        assertTrue(
            BtScanner.matchesService(listOf(serviceUuid), null, serviceUuid)
        )
    }

    @Test
    fun matchesServiceDataFallback() {
        assertTrue(BtScanner.matchesService(null, byteArrayOf(1, 2, 3), serviceUuid))
    }

    @Test
    fun rejectsUnrelatedServiceAndNullFilter() {
        assertFalse(BtScanner.matchesService(listOf(UUID.randomUUID()), null, serviceUuid))
        assertFalse(BtScanner.matchesService(null, null, serviceUuid))
        assertTrue(BtScanner.matchesService(null, null, null))
    }

    @Test
    fun advertisePayloadCarriesAppIdAndShortId() {
        val deviceId = UUID.randomUUID().toString()
        val data = BleGattServerManager.advertiseManufacturerData(deviceId)
        assertEquals(5, data.size)
        assertArrayEquals(
            byteArrayOf(
                (BleGattServerManager.DEFAULT_APP_ID ushr 8).toByte(),
                BleGattServerManager.DEFAULT_APP_ID.toByte()
            ) + BleGattServerManager.shortIdBytes(deviceId),
            data
        )
    }

    @Test
    fun configBuildsDefaults() {
        val defaults = BtConfig.builder().build()
        assertEquals(517, defaults.requestMtu)
        assertTrue(defaults.defaultHeaders.isEmpty())
    }
}
