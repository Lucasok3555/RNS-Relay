package com.example.core.protocol

import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight Reticulum Transport Node packet relay & deduplicator.
 *
 * Uses a strictly bounded LRU cache (256 packet hashes = ~8KB RAM) so the relay
 * never loops packets across TCP, Shared Instance, and BLE interfaces while staying
 * ultra-lightweight in memory and CPU.
 */
class ReticulumPacketRouter(
    private val maxSeenHashes: Int = 256
) {
    fun interface Sink {
        fun sendPacket(packet: ByteArray)
    }

    private val sinks = ConcurrentHashMap<String, Sink>()
    private val seenHashes = object : LinkedHashMap<Long, Long>(maxSeenHashes, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Long>?): Boolean {
            return size > maxSeenHashes
        }
    }

    private val digestLocal = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    val totalRxBytes = AtomicLong(0L)
    val totalTxBytes = AtomicLong(0L)
    val packetsRelayed = AtomicLong(0L)

    fun registerSink(id: String, sink: Sink) {
        sinks[id] = sink
    }

    fun unregisterSink(id: String) {
        sinks.remove(id)
    }

    fun clearSinks() {
        sinks.clear()
        synchronized(seenHashes) { seenHashes.clear() }
    }

    /**
     * Routes an incoming Reticulum packet from [sourceId] to every other active sink.
     * Drops invalid frames and recently relayed duplicates.
     * Returns the number of target interfaces the packet was forwarded to.
     */
    fun onIncomingPacket(sourceId: String, packet: ByteArray): Int {
        if (packet.size < MIN_RNS_PACKET_BYTES) return 0
        totalRxBytes.addAndGet(packet.size.toLong())

        val packetHash = computeHashKey(packet)
        val now = System.currentTimeMillis()
        synchronized(seenHashes) {
            val prev = seenHashes[packetHash]
            if (prev != null && now - prev < DEDUP_WINDOW_MS) {
                return 0
            }
            seenHashes[packetHash] = now
        }

        // Increment hop count byte in Reticulum header when relaying as a Transport Node
        // Reticulum header byte 0 = flags, byte 1 = hops (unsigned 8-bit)
        val relayed = packet.copyOf()
        val hops = relayed[1].toInt() and 0xFF
        if (hops >= MAX_TRANSPORT_HOPS) {
            return 0
        }
        relayed[1] = (hops + 1).toByte()

        var forwarded = 0
        for ((targetId, sink) in sinks) {
            if (targetId != sourceId) {
                sink.sendPacket(relayed)
                totalTxBytes.addAndGet(relayed.size.toLong())
                forwarded++
            }
        }
        if (forwarded > 0) {
            packetsRelayed.incrementAndGet()
        }
        return forwarded
    }

    fun resetCounters() {
        totalRxBytes.set(0L)
        totalTxBytes.set(0L)
        packetsRelayed.set(0L)
        synchronized(seenHashes) { seenHashes.clear() }
    }

    private fun computeHashKey(packet: ByteArray): Long {
        val md = digestLocal.get() ?: MessageDigest.getInstance("SHA-256")
        md.reset()
        // Hash payload skipping hop counter byte (index 1) so multi-hop loops are detected reliably
        md.update(packet, 0, 1)
        if (packet.size > 2) {
            md.update(packet, 2, packet.size - 2)
        }
        val hash = md.digest()
        var key = 0L
        for (i in 0 until 8) {
            key = (key shl 8) or (hash[i].toLong() and 0xFFL)
        }
        return key
    }

    companion object {
        // Minimum Reticulum header is 2 bytes (flags + hops) + 16 bytes dest hash
        private const val MIN_RNS_PACKET_BYTES = 18
        private const val MAX_TRANSPORT_HOPS = 128
        private const val DEDUP_WINDOW_MS = 20_000L
    }
}
