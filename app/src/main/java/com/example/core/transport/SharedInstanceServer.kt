package com.example.core.transport

import com.example.core.protocol.HdlcFraming
import com.example.core.protocol.HdlcStreamDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local Reticulum Shared Instance server bound strictly to loopback (127.0.0.1).
 *
 * Allows other Reticulum apps on the same Android device (Columba, Sideband, NomadNet, Termux RNS)
 * to share this Transport Node instance over HDLC-framed TCP port 37428.
 */
class SharedInstanceServer(
    private val port: Int,
    private val controlPort: Int,
    private val scope: CoroutineScope,
    private val onPacketFromClient: (sinkId: String, packet: ByteArray) -> Unit,
    private val onClientCountChanged: (Boolean, Int) -> Unit,
    private val onRegisterSink: (String, (ByteArray) -> Unit) -> Unit,
    private val onUnregisterSink: (String) -> Unit,
    private val buildStatusJson: () -> String,
    private val onLog: (String, Boolean) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var controlSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var controlJob: Job? = null
    private val clientSockets = ConcurrentHashMap<String, Socket>()
    private val clientIdSeq = AtomicInteger(0)

    @Volatile
    var isRunning: Boolean = false
        private set

    fun start() {
        if (acceptJob?.isActive == true) return
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val loopback = InetAddress.getByName("127.0.0.1")
                val ss = ServerSocket(port, 8, loopback).apply { reuseAddress = true }
                serverSocket = ss
                isRunning = true
                onClientCountChanged(true, 0)
                onLog("Instância compartilhada aberta em 127.0.0.1:$port", false)
                startControlServer(loopback)

                while (scope.isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: IOException) {
                        break
                    }
                    handleClient(client)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                onLog("Falha ao abrir porta local $port: ${e.message}", true)
            } finally {
                isRunning = false
                onClientCountChanged(false, 0)
                closeAll()
            }
        }
    }

    private fun startControlServer(loopback: InetAddress) {
        controlJob?.cancel()
        controlJob = scope.launch(Dispatchers.IO) {
            try {
                val cs = ServerSocket(controlPort, 4, loopback).apply { reuseAddress = true }
                controlSocket = cs
                while (scope.isActive && !cs.isClosed) {
                    val sock = try {
                        cs.accept()
                    } catch (_: IOException) {
                        break
                    }
                    launch(Dispatchers.IO) {
                        try {
                            sock.soTimeout = 3000
                            val payload = (buildStatusJson() + "\n").toByteArray(Charsets.UTF_8)
                            sock.getOutputStream().write(payload)
                            sock.getOutputStream().flush()
                        } catch (_: Exception) {
                            // Ignore transient control client error
                        } finally {
                            try {
                                sock.close()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Control port is optional; keep shared instance running
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val id = "shared_${clientIdSeq.incrementAndGet()}"
        socket.tcpNoDelay = true
        clientSockets[id] = socket
        onClientCountChanged(true, clientSockets.size)
        onLog("App local conectado à instância (#${clientIdSeq.get()})", false)

        val outStream = socket.getOutputStream()
        onRegisterSink(id) { packet ->
            val framed = HdlcFraming.frame(packet)
            scope.launch(Dispatchers.IO) {
                try {
                    synchronized(outStream) {
                        outStream.write(framed)
                        outStream.flush()
                    }
                } catch (_: Exception) {
                    removeClient(id)
                }
            }
        }

        scope.launch(Dispatchers.IO) {
            try {
                val decoder = HdlcStreamDecoder { packet ->
                    onPacketFromClient(id, packet)
                }
                val input = socket.getInputStream()
                val buf = ByteArray(1024)
                while (scope.isActive && !socket.isClosed) {
                    val n = input.read(buf)
                    if (n == -1) break
                    if (n > 0) decoder.feed(buf, n)
                }
            } catch (_: Exception) {
                // Normal disconnect
            } finally {
                removeClient(id)
            }
        }
    }

    private fun removeClient(id: String) {
        onUnregisterSink(id)
        val sock = clientSockets.remove(id)
        if (sock != null) {
            try {
                sock.close()
            } catch (_: Exception) {
            }
            onClientCountChanged(isRunning, clientSockets.size)
        }
    }

    fun stop() {
        acceptJob?.cancel()
        controlJob?.cancel()
        acceptJob = null
        controlJob = null
        isRunning = false
        closeAll()
        onClientCountChanged(false, 0)
    }

    private fun closeAll() {
        for (id in clientSockets.keys().toList()) {
            removeClient(id)
        }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        try {
            controlSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        controlSocket = null
    }
}
