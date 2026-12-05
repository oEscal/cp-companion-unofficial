package pt.cpcompanion.wear

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test
import pt.cpcompanion.wear.shared.WearProtocol

class WearPayloadReaderTest {
    @Test fun preservesPayloadsAcrossShortReadsAndBufferBoundaries() {
        val bytes = ByteArray(20_001) { (it % 251).toByte() }
        val stream = object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                super.read(buffer, offset, minOf(length, 7))
        }
        assertArrayEquals(bytes, stream.readWearPayload())
        assertArrayEquals(byteArrayOf(), ByteArrayInputStream(byteArrayOf()).readWearPayload())
    }

    @Test fun acceptsMaximumSizeAndReadsOnlyOneExtraByteToDetectOversizedAssets() {
        val bytes = ByteArray(WearProtocol.MAX_PAYLOAD_BYTES + 2) { (it % 251).toByte() }
        assertArrayEquals(bytes.copyOf(WearProtocol.MAX_PAYLOAD_BYTES),
            ByteArrayInputStream(bytes.copyOf(WearProtocol.MAX_PAYLOAD_BYTES)).readWearPayload())
        val stream = ByteArrayInputStream(bytes)
        assertArrayEquals(bytes.copyOf(WearProtocol.MAX_PAYLOAD_BYTES + 1), stream.readWearPayload())
        assertEquals(1, stream.available())
    }
}
