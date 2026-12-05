package pt.cpcompanion.wear

import java.io.ByteArrayOutputStream
import java.io.InputStream
import pt.cpcompanion.wear.shared.WearProtocol

/** Read one byte beyond the protocol limit so oversized assets are rejected without an unbounded allocation. */
internal fun InputStream.readWearPayload(): ByteArray {
    val limit = WearProtocol.MAX_PAYLOAD_BYTES + 1
    val buffer = ByteArray(minOf(8192, limit))
    val output = ByteArrayOutputStream(buffer.size)
    while (output.size() < limit) {
        val count = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (count == -1) break
        if (count == 0) {
            val next = read()
            if (next == -1) break
            output.write(next)
        } else output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
