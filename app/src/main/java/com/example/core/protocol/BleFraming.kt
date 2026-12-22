package com.example.core.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Compact BLE fragmentation & reassembly compatible with Columba / ble-reticulum framing.
 *
 * Fragment Header (5 bytes):
 *   Byte 0: Type flag (0x01 = START, 0x02 = MIDDLE, 0x03 = END, 0x04 = SINGLE)
 *   Byte 1..2: Big-endian sequence index (0-based)
 *   Byte 3..4: Big-endian total fragment count
 *
 * Default GATT payload budget = negotiated MTU - 3 bytes ATT overhead - 5 bytes header.
 */
object BleFraming {
    const val HEADER_SIZE = 5
    const val ATT_OVERHEAD = 3
    const val MIN_MTU = 23
    const val TARGET_MTU = 512
    const val IDENTITY_LENGTH = 16
    const val MAX_REASSEMBLED_BYTES = 8192

    const val TYPE_START: Byte = 0x01
    const val TYPE_MIDDLE: Byte = 0x02
    const val TYPE_END: Byte = 0x03
    const val TYPE_SINGLE: Byte = 0x04

    fun maxPayloadForMtu(mtu: Int): Int {
        val safeMtu = mtu.coerceAtLeast(MIN_MTU)
        return (safeMtu - ATT_OVERHEAD - HEADER_SIZE).coerceAtLeast(12)
    }

    fun fragment(packet: ByteArray, mtu: Int): List<ByteArray> {
        val maxPayload = maxPayloadForMtu(mtu)
        if (packet.size <= maxPayload) {
            val single = ByteArray(HEADER_SIZE + packet.size)
            single[0] = TYPE_SINGLE
            writeShort(single, 1, 0)
            writeShort(single, 3, 1)
            System.arraycopy(packet, 0, single, HEADER_SIZE, packet.size)
            return listOf(single)
        }

        val total = (packet.size + maxPayload - 1) / maxPayload
        val result = ArrayList<ByteArray>(total)
        var offset = 0
        var seq = 0
        while (offset < packet.size) {
            val len = minOf(maxPayload, packet.size - offset)
            val type = when (seq) {
                0 -> TYPE_START
                total - 1 -> TYPE_END
                else -> TYPE_MIDDLE
            }
            val chunk = ByteArray(HEADER_SIZE + len)
            chunk[0] = type
            writeShort(chunk, 1, seq)
            writeShort(chunk, 3, total)
            System.arraycopy(packet, offset, chunk, HEADER_SIZE, len)
            result.add(chunk)
            offset += len
            seq++
        }
        return result
    }

    private fun writeShort(dest: ByteArray, pos: Int, value: Int) {
        dest[pos] = ((value shr 8) and 0xFF).toByte()
        dest[pos + 1] = (value and 0xFF).toByte()
    }

    internal fun readShort(src: ByteArray, pos: Int): Int {
        return ((src[pos].toInt() and 0xFF) shl 8) or (src[pos + 1].toInt() and 0xFF)
    }
}

/**
 * Per-peer low-memory BLE fragment reassembler with timeout guard.
 */
class BleReassembler {
    private val stream = ByteArrayOutputStream(256)
    private var expectedSeq = 0
    private var expectedTotal = 0
    private var startedAtMs = 0L

    fun feed(fragment: ByteArray): ByteArray? {
        if (fragment.size < BleFraming.HEADER_SIZE) {
            // Raw short unframed packet fallback
            return if (fragment.isNotEmpty()) fragment else null
        }

        val now = System.currentTimeMillis()
        if (startedAtMs > 0L && now - startedAtMs > REASSEMBLY_TIMEOUT_MS) {
            reset()
        }

        val type = fragment[0]
        val seq = BleFraming.readShort(fragment, 1)
        val total = BleFraming.readShort(fragment, 3)

        if (total <= 0 || seq >= total || total > MAX_FRAGMENTS) {
            reset()
            return null
        }

        val payloadLen = fragment.size - BleFraming.HEADER_SIZE
        if (stream.size() + payloadLen > BleFraming.MAX_REASSEMBLED_BYTES) {
            reset()
            return null
        }

        return when (type) {
            BleFraming.TYPE_SINGLE -> {
                reset()
                fragment.copyOfRange(BleFraming.HEADER_SIZE, fragment.size)
            }
            BleFraming.TYPE_START -> {
                reset()
                expectedTotal = total
                expectedSeq = 1
                startedAtMs = now
                stream.write(fragment, BleFraming.HEADER_SIZE, payloadLen)
                null
            }
            BleFraming.TYPE_MIDDLE -> {
                if (total != expectedTotal || seq != expectedSeq) {
                    reset()
                    return null
                }
                expectedSeq++
                stream.write(fragment, BleFraming.HEADER_SIZE, payloadLen)
                null
            }
            BleFraming.TYPE_END -> {
                if (total != expectedTotal || seq != expectedSeq) {
                    reset()
                    return null
                }
                stream.write(fragment, BleFraming.HEADER_SIZE, payloadLen)
                val complete = stream.toByteArray()
                reset()
                complete
            }
            else -> {
                reset()
                null
            }
        }
    }

    fun reset() {
        stream.reset()
        expectedSeq = 0
        expectedTotal = 0
        startedAtMs = 0L
    }

    companion object {
        private const val REASSEMBLY_TIMEOUT_MS = 10_000L
        private const val MAX_FRAGMENTS = 512
    }
}

/**
 * Formats compact 16-byte identity hash for BLE Identity characteristic handshake.
 */
object BleIdentityUtil {
    fun toShortHex(bytes: ByteArray): String {
        val len = minOf(bytes.size, 8)
        return (0 until len).joinToString("") { "%02x".format(bytes[it]) }
    }

    fun toLongKey(bytes: ByteArray): Long {
        if (bytes.size < 8) return 0L
        return ByteBuffer.wrap(bytes, 0, 8).order(ByteOrder.BIG_ENDIAN).long
    }
}
