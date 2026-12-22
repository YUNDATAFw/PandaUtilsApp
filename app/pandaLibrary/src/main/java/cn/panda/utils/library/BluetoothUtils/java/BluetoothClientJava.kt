package cn.panda.utils.library.BluetoothUtils.java

import android.content.Context
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.message.SendTicket
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.payload.BtBody

/**
 * Java 调用方门面：提供无默认参数的静态工厂，避免 Kotlin 默认参数在 Java 侧不可见。
 *
 * ```java
 * BluetoothClient bt = BluetoothClientJava.withConfig(
 *     BtConfig.builder(context).requestMtu(517).build());
 * BtLink link = bt.awaitLink(10000).getOrThrow();
 * SendTicket ticket = BluetoothClientJava.sendText(link, "hello");
 * ```
 */
object BluetoothClientJava {

    @JvmStatic
    fun create(context: Context): BluetoothClient = BluetoothClient.create(context.applicationContext)

    @JvmStatic
    fun withConfig(config: BtConfig): BluetoothClient = BluetoothClient(config)

    @JvmStatic
    fun sendBytes(link: BtLink, bytes: ByteArray): SendTicket = link.send(bytes)

    @JvmStatic
    fun sendText(link: BtLink, text: String): SendTicket = link.sendString(text)

    @JvmStatic
    @JvmOverloads
    fun requestText(
        link: BtLink,
        text: String,
        timeoutMs: Long = 3_000L
    ): BtResult<BtMessage> = link.request(BtBody.text(text), timeoutMs = timeoutMs)
}
