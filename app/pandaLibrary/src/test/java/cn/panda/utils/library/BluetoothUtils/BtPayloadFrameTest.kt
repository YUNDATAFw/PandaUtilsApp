package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.message.BtCrc16
import cn.panda.utils.library.BluetoothUtils.message.BtFrame
import cn.panda.utils.library.BluetoothUtils.message.MessageFramer
import cn.panda.utils.library.BluetoothUtils.message.ReassembleResult
import cn.panda.utils.library.BluetoothUtils.message.Reassembler
import cn.panda.utils.library.BluetoothUtils.message.SendTicket
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.payload.BtCodec
import cn.panda.utils.library.BluetoothUtils.payload.BtCodecRegistry
import cn.panda.utils.library.BluetoothUtils.payload.BtContentType
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderCodec
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderMeta
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode
import cn.panda.utils.library.BluetoothUtils.payload.CompressorAdapter
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Step 2 验收：载荷编解码、压缩、Header、CRC、分帧与重组、发送凭据。 */
class BtPayloadFrameTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    data class User(var name: String = "", var age: Int = 0)

    // ------------------------------------------------------------ 载荷与编解码

    @Test
    fun bodyFactoriesAndCodecsRoundTrip() {
        val raw = BtBody.raw(byteArrayOf(1, 2, 3))
        assertEquals(BtContentType.RAW, raw.contentType)
        assertArrayEquals(byteArrayOf(1, 2, 3), raw.toBytes())

        val text = BtBody.text("你好 BLE")
        assertEquals("你好 BLE", text.toBytes().toString(Charsets.UTF_8))

        val user = User("Panda", 7)
        val jsonBody = BtBody.of(user, BtCodec.json(User::class.java))
        assertEquals(BtContentType.JSON, jsonBody.contentType)
        assertEquals(user, BtCodec.json(User::class.java).deserialize(jsonBody.toBytes()))

        val pack = BtBody.msgpack(mapOf("cmd" to "hello", "count" to 3))
        assertEquals(BtContentType.MSGPACK, pack.contentType)
        assertEquals(mapOf("cmd" to "hello", "count" to 3), BtCodec.msgpackMap().deserialize(pack.toBytes()))
    }

    @Test
    fun codecRegistryResolvesAndDecodes() {
        val registry = BtCodecRegistry.createDefault()
        assertEquals("abc", registry.decode<String>(BtContentType.TEXT, "abc".toByteArray()))
        assertArrayEquals(byteArrayOf(9), registry.decode<ByteArray>(BtContentType.RAW, byteArrayOf(9)))
        assertNull(registry.resolve(BtContentType.PROTOBUF))
    }

    @Test
    fun streamBodyReadsFileWithProgress() {
        val file = tempDir.newFile("payload.bin")
        file.writeBytes(ByteArray(20_000) { (it % 251).toByte() })
        val progress = mutableListOf<Pair<Long, Boolean>>()
        val listener = ProgressListener.create { current, total, done -> progress.add(current to done) }
        val body = BtBody.file(file, listener)
        assertTrue(body.isStreaming)
        assertEquals(20_000L, body.byteSize)
        val bytes = body.openStream().use { it.readBytes() }
        assertEquals(20_000, bytes.size)
        assertTrue(progress.last().second)
        assertEquals(20_000L, progress.last().first)
    }

    @Test
    fun sendRequestBuilderMergesHeaders() {
        val request = BtSendRequest.builder()
            .body(BtBody.text("hi"))
            .header("X-Trace", "t-1")
            .type(4)
            .needAck(false)
            .compress(CompressMode.NONE)
            .build()
        val merged = request.mergedHeaders(
            mapOf("AppVersion" to listOf("1.0"), "x-trace" to listOf("old"))
        )
        assertEquals(listOf("1.0"), merged["AppVersion"])
        assertEquals(listOf("t-1"), merged["x-trace"])
        assertEquals(4, request.type)
        assertFalse(request.needAck)
    }

    // ------------------------------------------------------------ 压缩

    @Test
    fun compressorRoundTripAutoAndNone() {
        val text = "hello hello hello ".repeat(40).toByteArray()
        val encoded = CompressorAdapter.encode(text, CompressMode.AUTO, 64)
        assertTrue(encoded.compressed)
        assertEquals(text.size, encoded.originalLength)
        assertArrayEquals(text, CompressorAdapter.decode(encoded.bytes, true, 64 * 1024))

        val none = CompressorAdapter.encode(text, CompressMode.NONE)
        assertFalse(none.compressed)
        assertArrayEquals(text, CompressorAdapter.decode(none.bytes, false, text.size))
    }

    @Test
    fun compressorRejectsDecompressionBomb() {
        val text = "ABCDEFGH".repeat(32).toByteArray()
        val encoded = CompressorAdapter.encode(text, CompressMode.ALWAYS, 1)
        assertTrue(encoded.compressed)
        try {
            CompressorAdapter.decode(encoded.bytes, true, 16)
            fail("expected Protocol error")
        } catch (e: BtError.Protocol) {
            assertTrue(e.message!!.contains("Decompressed length"))
        }
    }

    // ------------------------------------------------------------ Header

    @Test
    fun headerCodecRoundTripAndMerge() {
        val meta = BtHeaderMeta(
            contentType = BtContentType.JSON.code,
            contentEncoding = 1,
            originalLength = 1234L,
            transferId = 7,
            offset = 100L,
            sha256 = "abc",
            replyTo = 9
        )
        val headers = mapOf("appVersion" to listOf("2.0"), "X-Multi" to listOf("a", "b"))
        val bytes = BtHeaderCodec.encode(headers, meta, 256)
        val decoded = BtHeaderCodec.decode(bytes)
        assertEquals(meta, decoded.meta)
        assertEquals(listOf("2.0"), decoded.headers["appVersion"])
        assertEquals(listOf("a", "b"), decoded.headers["X-Multi"])

        val merged = BtHeaderCodec.mergeHeaders(
            mapOf("AppVersion" to listOf("1.0"), "Device" to listOf("A")),
            mapOf("appversion" to listOf("2.0"), "Trace" to listOf("t1"))
        )
        assertEquals(listOf("2.0"), merged["AppVersion"])
        assertEquals(listOf("A"), merged["Device"])
        assertEquals(listOf("t1"), merged["Trace"])
    }

    @Test
    fun headerCodecRejectsOversize() {
        try {
            BtHeaderCodec.encode(mapOf("Big" to listOf("x".repeat(100))), maxHeaderBytes = 16)
            fail("expected Protocol error")
        } catch (e: BtError.Protocol) {
            assertEquals(BtStage.SEND, e.stage)
        }
    }

    // ------------------------------------------------------------ CRC 与帧

    @Test
    fun crc16MatchesStandardVector() {
        assertEquals(0x29B1, BtCrc16.compute("123456789".toByteArray()))
    }

    @Test
    fun frameEncodeDecodeRoundTrip() {
        val frame = BtFrame(
            type = BtFrame.Type.DATA,
            msgId = 42,
            seq = 0,
            total = 3,
            flags = BtFrame.Flags.NEED_ACK or BtFrame.Flags.COMPRESSED,
            headerBytes = BtHeaderCodec.encode(mapOf("app" to listOf("demo")), BtHeaderMeta(contentType = 2)),
            payload = "hello".toByteArray()
        )
        val decoded = BtFrame.decode(frame.toByteArray())
        assertEquals(frame, decoded)
    }

    @Test
    fun frameRejectsCorruptionAndBadVersion() {
        val frame = BtFrame(type = 0, msgId = 1, seq = 0, total = 1, flags = 0, payload = byteArrayOf(1, 2, 3))
        val bytes = frame.toByteArray()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        try {
            BtFrame.decode(bytes)
            fail("expected CRC error")
        } catch (e: BtError.Protocol) {
            assertTrue(e.message!!.contains("CRC"))
        }

        val badVersion = frame.toByteArray()
        badVersion[0] = 99
        try {
            BtFrame.decode(badVersion)
            fail("expected version error")
        } catch (e: BtError.Protocol) {
            assertTrue(e.message!!.contains("version"))
        }
    }

    // ------------------------------------------------------------ 分帧与重组

    @Test
    fun splitAndReassembleOverDefaultMtu() {
        val header = BtHeaderCodec.encode(
            mapOf("appVersion" to listOf("1.2.3")),
            BtHeaderMeta(contentType = BtContentType.JSON.code, originalLength = 150L)
        )
        val payload = ByteArray(150) { (it % 256).toByte() }
        // MTU 64 -> ATT 61B；32B Header 随首片发送，首片预算 61 - 15 - 32
        val frames = MessageFramer().split(
            msgId = 11,
            type = BtFrame.Type.DATA,
            flags = BtFrame.Flags.NEED_ACK,
            headerBytes = header,
            payload = payload,
            maxFrameBytes = MessageFramer.maxFrameBytesForMtu(64),
            maxMessageBytes = 64 * 1024
        )
        assertTrue(frames.size > 5)
        assertEquals(frames.size, frames.last().total)
        assertEquals(header.size, frames.first().headerBytes.size)
        assertTrue(frames.drop(1).all { it.headerBytes.isEmpty() })
        assertTrue(frames.all { it.toByteArray().size <= 61 })

        val reassembler = Reassembler()
        var result: ReassembleResult = ReassembleResult.Ignored("init")
        for (f in frames) {
            result = reassembler.feed(BtFrame.decode(f.toByteArray()))
        }
        assertTrue(result is ReassembleResult.Complete)
        val complete = (result as ReassembleResult.Complete).message
        assertEquals(11, complete.msgId)
        assertArrayEquals(payload, complete.payload)
        assertEquals("1.2.3", complete.header.headers["appVersion"]?.first())
        assertEquals(BtContentType.JSON.code, complete.header.meta.contentType)

        assertEquals(ReassembleResult.Duplicate(11), reassembler.feed(frames.first()))
    }

    @Test
    fun reassemblerHandlesOutOfOrderFragments() {
        val payload = ByteArray(90) { it.toByte() }
        val frames = MessageFramer().split(
            msgId = 22,
            payload = payload,
            maxFrameBytes = 40
        )
        val reassembler = Reassembler()
        val order = listOf(frames.size - 1, 0, frames.size / 2) + (1 until frames.size).filter {
            it != 0 && it != frames.size - 1 && it != frames.size / 2
        }
        var result: ReassembleResult = ReassembleResult.Ignored("init")
        for (index in order) {
            result = reassembler.feed(frames[index])
        }
        assertTrue(result is ReassembleResult.Complete)
        assertArrayEquals(payload, (result as ReassembleResult.Complete).message.payload)
    }

    @Test
    fun reassemblerRejectsOversizeAndInconsistentFrames() {
        val frames = MessageFramer().split(msgId = 33, payload = ByteArray(80), maxFrameBytes = 40)
        val strict = Reassembler(maxMessageBytes = 50)
        var strictResult: ReassembleResult = ReassembleResult.Ignored("init")
        for (f in frames) {
            strictResult = strict.feed(f)
            if (strictResult is ReassembleResult.Ignored) break
        }
        assertTrue(strictResult is ReassembleResult.Ignored)

        val inconsistent = Reassembler()
        assertTrue(inconsistent.feed(frames[0]) is ReassembleResult.NeedMore)
        val badType = frames[1].copy(type = BtFrame.Type.PING)
        assertTrue(inconsistent.feed(badType) is ReassembleResult.Ignored)
    }

    @Test
    fun framerRejectsHeaderLargerThanMtuBudget() {
        val header = ByteArray(30) { 1 }
        try {
            MessageFramer().split(
                msgId = 44,
                headerBytes = header,
                payload = ByteArray(10),
                maxFrameBytes = 20
            )
            fail("expected Protocol error")
        } catch (e: BtError.Protocol) {
            assertTrue(e.message!!.contains("MTU too small"))
        }
    }

    @Test
    fun controlFrameFitsSmallPayload() {
        val ack = MessageFramer().controlFrame(BtFrame.Type.ACK, 7, ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(7).array())
        assertEquals(BtFrame.Type.ACK, ack.type)
        assertEquals(7, ack.msgId)
        assertEquals(1, ack.total)
        assertEquals(ack, BtFrame.decode(ack.toByteArray()))
    }

    // ------------------------------------------------------------ SendTicket

    @Test
    fun sendTicketCancelDiscardsLateSuccess() {
        val ticket = SendTicket(9)
        var hookCalled = false
        ticket.cancelHook = { hookCalled = true }
        ticket.cancel()
        ticket.completeSuccess(BtMessage(ByteArray(0), msgId = 9))
        assertTrue(hookCalled)
        assertTrue(ticket.awaitResult(100).isCanceled)
    }

    @Test
    fun sendTicketKeepsFirstFailure() {
        val ticket = SendTicket(10)
        ticket.completeFailure(BtError.Timeout(op = "write"))
        ticket.completeSuccess(BtMessage(ByteArray(0), msgId = 10))
        val result = ticket.awaitResult(100)
        assertTrue(result.isFailure)
        assertEquals(BtError.Code.TIMEOUT, result.code)
    }
}
