package com.example.core.transport

import com.example.core.protocol.HdlcFraming
import com.example.core.protocol.HdlcStreamDecoder
import com.example.data.model.InterfaceRuntimeInfo
import com.example.data.model.LinkStatus
import com.example.data.model.TcpInterfaceEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight Reticulum TCPClientInterface with HDLC framing and battery-aware reconnect backoff.
 */
class TcpClientTransport(
    val config: TcpInterfaceEntity,
    private val scope: CoroutineScope,
    private val lowPowerMode: () -> Boolean,
    private val isNetworkAvailable: () -> Boolean,
    private val onPacketReceived: (sinkId: String, packet: ByteArray) -> Unit,
    private val onStateChanged: (Long, InterfaceRuntimeInfo) -> Unit,
    private val onLog: (String, Boolean) -> Unit
) {
    val sinkId: String = "tcp_${config.id}"

    private val currentSocket = AtomicReference<Socket?>(null)
    private val outgoingQueue = Channel<ByteArray>(capacity = 32)
    private var readerJob: Job? = null
    private var writerJob: Job? = null
    private val reconnectSignal = Channel<Unit>(Channel.CONFLATED)

    private val rxBytes = AtomicLong(0L)
    private val txBytes = AtomicLong(0L)
    private val packetsIn = AtomicLong(0L)
    private val packetsOut = AtomicLong(0L)

    @Volatile
    private var lastStatus = LinkStatus.CONNECTING

    @Volatile
    private var lastDetail = ""

    @Volatile
    private var lastActivityMs = 0L

    fun start() {
        if (readerJob?.isActive == true) return
        readerJob = scope.launch(Dispatchers.IO) {
            runLoop()
        }
    }

    fun triggerReconnect() {
        reconnectSignal.trySend(Unit)
    }

    fun sendPacket(packet: ByteArray) {
        if (lastStatus != LinkStatus.CONNECTED) return
        val framed = HdlcFraming.frame(packet)
        // Drop oldest/excess frames silently if link stalls to keep RAM bounded
        outgoingQueue.trySend(framed)
    }

    fun stop() {
        readerJob?.cancel()
        writerJob?.cancel()
        readerJob = null
        writerJob = null
        closeSocketQuietly()
        outgoingQueue.close()
        publishState(LinkStatus.DISABLED, "Desativada")
    }

    private suspend fun runLoop() {
        var backoffMs = if (lowPowerMode()) 10_000L else 5_000L
        val maxBackoffMs = if (lowPowerMode()) 120_000L else 60_000L

        while (scope.isActive) {
            if (!isNetworkAvailable()) {
                publishState(LinkStatus.WAITING_NETWORK, "Aguardando rede")
                // Sleep cleanly until connectivity callback wakes us or 30s passes
                waitForRetry(30_000L)
                continue
            }

            publishState(LinkStatus.CONNECTING, "${config.host}:${config.port}")
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.soTimeout = if (lowPowerMode()) 90_000 else 60_000
                socket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
                currentSocket.set(socket)

                backoffMs = if (lowPowerMode()) 10_000L else 5_000L
                publishState(LinkStatus.CONNECTED, "${config.host}:${config.port}")
                onLog("TCP conectado: ${config.name} (${config.host}:${config.port})", false)

                val outStream = socket.getOutputStream()
                startWriter(outStream)

                val decoder = HdlcStreamDecoder { packet ->
                    packetsIn.incrementAndGet()
                    lastActivityMs = System.currentTimeMillis()
                    onPacketReceived(sinkId, packet)
                    publishState(LinkStatus.CONNECTED, "${config.host}:${config.port}")
                }

                val input = socket.getInputStream()
                val readBuf = ByteArray(1024)
                while (scope.isActive && !socket.isClosed) {
                    val read = try {
                        input.read(readBuf)
                    } catch (_: java.net.SocketTimeoutException) {
                        // Normal idle timeout on low-power link; keep socket open
                        continue
                    }
                    if (read == -1) break
                    if (read > 0) {
                        rxBytes.addAndGet(read.toLong())
                        decoder.feed(readBuf, read)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: IOException) {
                val msg = e.message?.take(60) ?: "Conexão perdida"
                publishState(LinkStatus.ERROR, msg)
                onLog("TCP ${config.name}: $msg", true)
            } catch (e: Exception) {
                val msg = e.message?.take(60) ?: "Erro de socket"
                publishState(LinkStatus.ERROR, msg)
                onLog("TCP ${config.name}: $msg", true)
            } finally {
                writerJob?.cancel()
                writerJob = null
                closeSocketQuietly()
            }

            if (scope.isActive) {
                waitForRetry(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(maxBackoffMs)
            }
        }
    }

    private fun startWriter(outStream: OutputStream) {
        writerJob?.cancel()
        writerJob = scope.launch(Dispatchers.IO) {
            try {
                for (framed in outgoingQueue) {
                    if (!isActive) break
                    synchronized(outStream) {
                        outStream.write(framed)
                        outStream.flush()
                    }
                    txBytes.addAndGet(framed.size.toLong())
                    packetsOut.incrementAndGet()
                    lastActivityMs = System.currentTimeMillis()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                closeSocketQuietly()
            }
        }
    }

    private suspend fun waitForRetry(delayMs: Long) {
        try {
            kotlinx.coroutines.withTimeoutOrNull(delayMs) {
                reconnectSignal.receive()
            }
        } catch (_: CancellationException) {
            throw CancellationException()
        } catch (_: Exception) {
            delay(delayMs.coerceAtMost(5_000L))
        }
    }

    private fun closeSocketQuietly() {
        val sock = currentSocket.getAndSet(null) ?: return
        try {
            sock.close()
        } catch (_: Exception) {
            // Ignore close failure
        }
    }

    private fun publishState(status: LinkStatus, detail: String) {
        lastStatus = status
        lastDetail = detail
        onStateChanged(
            config.id,
            InterfaceRuntimeInfo(
                id = sinkId,
                status = status,
                detail = detail,
                rxBytes = rxBytes.get(),
                txBytes = txBytes.get(),
                packetsIn = packetsIn.get(),
                packetsOut = packetsOut.get(),
                lastActivityMs = lastActivityMs
            )
        )
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 12_000
    }
}
