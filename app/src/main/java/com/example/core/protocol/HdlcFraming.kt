package com.example.core.protocol

import java.io.ByteArrayOutputStream

/**
 * Reticulum-compatible HDLC framing for TCPClientInterface and local Shared Instance IPC.
 *
 * Wire format:
 *   [FLAG 0x7E] <escaped payload> [FLAG 0x7E]
 * Escaping:
 *   0x7D -> 0x7D (0x7D XOR 0x20)
 *   0x7E -> 0x7D (0x7E XOR 0x20)
 */
object HdlcFraming {
    const val FLAG: Byte = 0x7E
    const val ESC: Byte = 0x7D
    const val ESC_MASK: Int = 0x20
    const val MAX_PACKET_SIZE: Int = 8192

    fun escape(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size + 16)
        for (b in data) {
            if (b == ESC) {
                out.write(ESC.toInt())
                out.write(ESC.toInt() xor ESC_MASK)
            } else if (b == FLAG) {
                out.write(ESC.toInt())
                out.write(FLAG.toInt() xor ESC_MASK)
            } else {
                out.write(b.toInt() and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun frame(packet: ByteArray): ByteArray {
        val escaped = escape(packet)
        val out = ByteArray(escaped.size + 2)
        out[0] = FLAG
        System.arraycopy(escaped, 0, out, 1, escaped.size)
        out[out.size - 1] = FLAG
        return out
    }
}

/**
 * Streaming low-allocation HDLC decoder safe for incremental socket reads.
 */
class HdlcStreamDecoder(
    private val maxPacketSize: Int = HdlcFraming.MAX_PACKET_SIZE,
    private val onPacket: (ByteArray) -> Unit
) {
    private val buffer = ByteArrayOutputStream(512)
    private var inFrame = false
    private var escapeNext = false

    fun feed(bytes: ByteArray, length: Int = bytes.size) {
        for (i in 0 until length) {
            val b = bytes[i]
            if (b == HdlcFraming.FLAG) {
                if (inFrame && buffer.size() > 0) {
                    val packet = buffer.toByteArray()
                    buffer.reset()
                    onPacket(packet)
                } else {
                    buffer.reset()
                }
                inFrame = true
                escapeNext = false
            } else if (inFrame) {
                if (escapeNext) {
                    val unescaped = (b.toInt() and 0xFF) xor HdlcFraming.ESC_MASK
                    appendByte(unescaped)
                    escapeNext = false
                } else if (b == HdlcFraming.ESC) {
                    escapeNext = true
                } else {
                    appendByte(b.toInt() and 0xFF)
                }
            }
        }
    }

    private fun appendByte(value: Int) {
        if (buffer.size() >= maxPacketSize) {
            // Drop oversized frame to guard RAM on constrained devices
            buffer.reset()
            inFrame = false
            escapeNext = false
            return
        }
        buffer.write(value)
    }

    fun reset() {
        buffer.reset()
        inFrame = false
        escapeNext = false
    }
}
