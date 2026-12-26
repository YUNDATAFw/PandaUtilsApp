package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.model.BtError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** BtResultWaiter 的一次终态 / 超时 / 中断语义。 */
class BtResultWaiterTest {

    @Test
    fun interruptedAwaitReturnsCanceledAndRestoresInterruptFlag() {
        val waiter = BtResultWaiter<Unit>()
        val started = CountDownLatch(1)
        val resultRef = AtomicReference<String>()
        val interruptFlagRef = AtomicReference<Boolean>()
        val thread = Thread {
            started.countDown()
            val result = waiter.awaitResult(5_000L)
            resultRef.set(result.error?.javaClass?.simpleName)
            interruptFlagRef.set(Thread.currentThread().isInterrupted)
        }.apply { isDaemon = true }
        thread.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        Thread.sleep(30L)
        thread.interrupt()
        thread.join(2_000L)
        assertFalse(thread.isAlive)
        assertEquals("Canceled", resultRef.get())
        assertEquals(java.lang.Boolean.TRUE, interruptFlagRef.get())
        assertEquals(BtError.Code.CANCELED, waiter.awaitResult(100L).code)
    }

    @Test
    fun firstResultWinsAndLateCompletionIsIgnored() {
        val waiter = BtResultWaiter<String>()
        waiter.complete(cn.panda.utils.library.BluetoothUtils.model.BtResult.success("first"))
        waiter.complete(cn.panda.utils.library.BluetoothUtils.model.BtResult.failure(BtError.Closed()))
        val result = waiter.awaitResult(100L)
        assertTrue(result.isSuccess)
        assertEquals("first", result.data)
    }
}
