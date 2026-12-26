package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner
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
}
