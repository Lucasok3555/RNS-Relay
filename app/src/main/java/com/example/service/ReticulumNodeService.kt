package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.core.protocol.ReticulumPacketRouter
import com.example.core.transport.BleColumbaTransport
import com.example.core.transport.NetworkMonitor
import com.example.core.transport.SharedInstanceServer
import com.example.core.transport.TcpClientTransport
import com.example.data.local.RelayDatabase
import com.example.data.local.RelayPreferences
import com.example.data.model.InterfaceRuntimeInfo
import com.example.data.model.LinkStatus
import com.example.data.model.LogCategory
import com.example.data.model.LogLevel
import com.example.data.model.NodeRunStatus
import com.example.data.model.NodeRuntimeSnapshot
import com.example.data.model.TcpInterfaceEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight, battery-friendly Foreground Service running the Reticulum Transport Node relay.
 * Compatible from Android 7.0 (API 24) through Android 16/17 (API 37).
 */
class ReticulumNodeService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val router = ReticulumPacketRouter(maxSeenHashes = 256)
    private val tcpTransports = ConcurrentHashMap<Long, TcpClientTransport>()

    private lateinit var preferences: RelayPreferences
    private lateinit var networkMonitor: NetworkMonitor
    private var sharedServer: SharedInstanceServer? = null
    private var bleTransport: BleColumbaTransport? = null

    private var dbObserverJob: Job? = null
    private var settingsObserverJob: Job? = null
    private var telemetryJob: Job? = null

    @Volatile
    private var isNodeActive = false

    override fun onCreate() {
        super.onCreate()
        preferences = RelayPreferences(applicationContext)
        networkMonitor = NetworkMonitor(applicationContext) { status ->
            _runtimeState.update {
                it.copy(
                    activeNetworkMedium = status.medium,
                    activeNetworkLabel = status.label
                )
            }
            if (status.isConnected) {
                NodeLogBuffer.add(LogCategory.SYSTEM, LogLevel.INFO, "Rede ativa: ${status.label}")
                tcpTransports.values.forEach { it.triggerReconnect() }
            } else {
                NodeLogBuffer.add(LogCategory.SYSTEM, LogLevel.WARN, "Sem conectividade de rede")
            }
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                preferences.setShouldRun(false)
                stopNode()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                if (isNodeActive) {
                    applySettingsNow()
                }
                return START_STICKY
            }
            else -> {
                enterForeground(getString(R.string.notif_title_starting))
                preferences.setShouldRun(true)
                startNode()
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopNode()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startNode() {
        if (isNodeActive) return
        isNodeActive = true
        val startMs = System.currentTimeMillis()
        router.resetCounters()

        val initialNet = networkMonitor.queryCurrentNetwork()
        _runtimeState.update {
            it.copy(
                status = NodeRunStatus.STARTING,
                startedAtMs = startMs,
                activeNetworkMedium = initialNet.medium,
                activeNetworkLabel = initialNet.label,
                sharedInstancePort = preferences.getCurrent().sharedInstancePort,
                lastError = null
            )
        }

        NodeLogBuffer.add(LogCategory.SYSTEM, LogLevel.INFO, "Transport Node iniciado (RAM enxuta)")
        networkMonitor.start()

        startSharedInstanceIfEnabled()
        startBleIfEnabled()
        observeInterfaces()
        observeSettings()
        startLightweightTelemetry()

        _runtimeState.update { it.copy(status = NodeRunStatus.RUNNING) }
        updateNotification(getString(R.string.notif_title_running))
    }

    private fun stopNode() {
        if (!isNodeActive && _runtimeState.value.status == NodeRunStatus.STOPPED) return
        isNodeActive = false

        dbObserverJob?.cancel()
        settingsObserverJob?.cancel()
        telemetryJob?.cancel()
        dbObserverJob = null
        settingsObserverJob = null
        telemetryJob = null

        networkMonitor.stop()

        for (transport in tcpTransports.values) {
            router.unregisterSink(transport.sinkId)
            transport.stop()
        }
        tcpTransports.clear()

        sharedServer?.stop()
        sharedServer = null

        bleTransport?.let {
            router.unregisterSink(it.sinkId)
            it.stop()
        }
        bleTransport = null

        router.clearSinks()
        _runtimeState.update {
            NodeRuntimeSnapshot(
                status = NodeRunStatus.STOPPED,
                activeNetworkMedium = it.activeNetworkMedium,
                activeNetworkLabel = it.activeNetworkLabel,
                sharedInstancePort = preferences.getCurrent().sharedInstancePort,
                usedRamMb = readUsedRamMb(),
                totalRamMb = readMaxRamMb()
            )
        }
        NodeLogBuffer.add(LogCategory.SYSTEM, LogLevel.INFO, "Transport Node encerrado")
    }

    private fun observeInterfaces() {
        dbObserverJob?.cancel()
        val dao = RelayDatabase.getInstance(applicationContext).tcpInterfaceDao()
        dbObserverJob = serviceScope.launch {
            dao.observeAll().collect { list ->
                syncTcpTransports(list)
            }
        }
    }

    private fun observeSettings() {
        settingsObserverJob?.cancel()
        settingsObserverJob = serviceScope.launch {
            preferences.settings.collect {
                if (isNodeActive) {
                    applySettingsNow()
                }
            }
        }
    }

    private fun applySettingsNow() {
        val cfg = preferences.getCurrent()
        if (cfg.shareInstanceEnabled) {
            if (sharedServer == null) startSharedInstanceIfEnabled()
        } else {
            sharedServer?.stop()
            sharedServer = null
        }

        if (cfg.bleEnabled) {
            if (bleTransport == null) {
                startBleIfEnabled()
            }
        } else {
            bleTransport?.let {
                router.unregisterSink(it.sinkId)
                it.stop()
            }
            bleTransport = null
        }

        if (!cfg.universalNetworkEnabled) {
            for ((id, transport) in tcpTransports.entries.toList()) {
                router.unregisterSink(transport.sinkId)
                transport.stop()
                tcpTransports.remove(id)
            }
        } else {
            serviceScope.launch {
                val list = RelayDatabase.getInstance(applicationContext).tcpInterfaceDao().getAllOnce()
                syncTcpTransports(list)
            }
        }
    }

    private fun syncTcpTransports(entities: List<TcpInterfaceEntity>) {
        if (!isNodeActive) return
        val netEnabled = preferences.getCurrent().universalNetworkEnabled
        val targetMap = entities.associateBy { it.id }

        // Remove deleted, disabled, or modified transports
        for ((id, existing) in tcpTransports.entries.toList()) {
            val target = targetMap[id]
            val changed = target != null && (
                target.host != existing.config.host ||
                    target.port != existing.config.port ||
                    target.mode != existing.config.mode ||
                    target.name != existing.config.name
                )
            if (target == null || !target.enabled || !netEnabled || changed) {
                router.unregisterSink(existing.sinkId)
                existing.stop()
                tcpTransports.remove(id)
                _runtimeState.update { state ->
                    state.copy(tcpStates = state.tcpStates - id)
                }
            }
        }

        if (!netEnabled) return

        // Start newly enabled transports
        for (entity in entities) {
            if (!entity.enabled) continue
            if (tcpTransports.containsKey(entity.id)) continue
            val transport = TcpClientTransport(
                config = entity,
                scope = serviceScope,
                lowPowerMode = { preferences.getCurrent().lowPowerMode },
                isNetworkAvailable = { networkMonitor.status.value.isConnected },
                onPacketReceived = { sinkId, packet ->
                    router.onIncomingPacket(sinkId, packet)
                },
                onStateChanged = { id, info ->
                    _runtimeState.update { state ->
                        state.copy(tcpStates = state.tcpStates + (id to info))
                    }
                },
                onLog = { msg, isWarn ->
                    NodeLogBuffer.add(
                        LogCategory.TCP,
                        if (isWarn) LogLevel.WARN else LogLevel.INFO,
                        msg
                    )
                }
            )
            tcpTransports[entity.id] = transport
            router.registerSink(transport.sinkId) { pkt -> transport.sendPacket(pkt) }
            transport.start()
        }
    }

    private fun startSharedInstanceIfEnabled() {
        val cfg = preferences.getCurrent()
        if (!cfg.shareInstanceEnabled) return
        val server = SharedInstanceServer(
            port = cfg.sharedInstancePort,
            controlPort = cfg.controlPort,
            scope = serviceScope,
            onPacketFromClient = { sinkId, packet ->
                router.onIncomingPacket(sinkId, packet)
            },
            onClientCountChanged = { running, count ->
                _runtimeState.update {
                    it.copy(
                        sharedInstanceRunning = running,
                        sharedInstanceClients = count,
                        sharedInstancePort = cfg.sharedInstancePort
                    )
                }
            },
            onRegisterSink = { sinkId, sender ->
                router.registerSink(sinkId) { pkt -> sender(pkt) }
            },
            onUnregisterSink = { sinkId ->
                router.unregisterSink(sinkId)
            },
            buildStatusJson = {
                val snap = _runtimeState.value
                """{"role":"transport_node","status":"${snap.status}","packets_relayed":${snap.packetsRelayed},"tcp_active":${snap.tcpStates.count { it.value.status == LinkStatus.CONNECTED }},"ble_peers":${snap.blePeerCount},"shared_clients":${snap.sharedInstanceClients}}"""
            },
            onLog = { msg, isWarn ->
                NodeLogBuffer.add(
                    LogCategory.SYSTEM,
                    if (isWarn) LogLevel.WARN else LogLevel.INFO,
                    msg
                )
            }
        )
        sharedServer = server
        server.start()
    }

    private fun startBleIfEnabled() {
        val cfg = preferences.getCurrent()
        if (!cfg.bleEnabled) return
        val transport = BleColumbaTransport(
            context = applicationContext,
            scope = serviceScope,
            identityBytes = preferences.getIdentityBytes(),
            configProvider = { preferences.getCurrent().bleConfig },
            lowPowerMode = { preferences.getCurrent().lowPowerMode },
            onPacketReceived = { sinkId, packet ->
                router.onIncomingPacket(sinkId, packet)
            },
            onStateChanged = { status, detail, peers, mtu ->
                _runtimeState.update {
                    it.copy(
                        bleStatus = status,
                        bleDetail = detail,
                        blePeerCount = peers,
                        bleNegotiatedMtu = mtu
                    )
                }
            },
            onLog = { msg, isWarn ->
                NodeLogBuffer.add(
                    LogCategory.BLE,
                    if (isWarn) LogLevel.WARN else LogLevel.INFO,
                    msg
                )
            }
        )
        bleTransport = transport
        router.registerSink(transport.sinkId) { pkt -> transport.sendPacket(pkt) }
        transport.start()
    }

    private fun startLightweightTelemetry() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            while (isActive && isNodeActive) {
                _runtimeState.update {
                    it.copy(
                        packetsRelayed = router.packetsRelayed.get(),
                        totalRxBytes = router.totalRxBytes.get(),
                        totalTxBytes = router.totalTxBytes.get(),
                        usedRamMb = readUsedRamMb(),
                        totalRamMb = readMaxRamMb()
                    )
                }
                delay(if (preferences.getCurrent().lowPowerMode) 4_000L else 2_000L)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openPi = PendingIntent.getActivity(this, 0, openIntent, piFlags)

        val stopIntent = Intent(this, ReticulumNodeService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(getString(R.string.home_subtitle))
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notif_action_stop), stopPi)
            .build()
    }

    private fun enterForeground(title: String) {
        val notification = buildNotification(title)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification(title: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(title))
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
    }

    companion object {
        const val ACTION_START = "com.example.rnsrelay.ACTION_START"
        const val ACTION_STOP = "com.example.rnsrelay.ACTION_STOP"
        const val ACTION_REFRESH = "com.example.rnsrelay.ACTION_REFRESH"
        private const val CHANNEL_ID = "rns_relay_channel"
        private const val NOTIF_ID = 4242

        private val _runtimeState = MutableStateFlow(
            NodeRuntimeSnapshot(
                usedRamMb = readUsedRamMb(),
                totalRamMb = readMaxRamMb()
            )
        )
        val runtimeState: StateFlow<NodeRuntimeSnapshot> = _runtimeState.asStateFlow()

        fun startService(context: Context) {
            val intent = Intent(context, ReticulumNodeService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, ReticulumNodeService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun refreshService(context: Context) {
            if (_runtimeState.value.status == NodeRunStatus.RUNNING ||
                _runtimeState.value.status == NodeRunStatus.STARTING
            ) {
                val intent = Intent(context, ReticulumNodeService::class.java).apply {
                    action = ACTION_REFRESH
                }
                context.startService(intent)
            }
        }

        fun readUsedRamMb(): Float {
            val rt = Runtime.getRuntime()
            return (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
        }

        fun readMaxRamMb(): Float {
            return Runtime.getRuntime().maxMemory() / (1024f * 1024f)
        }
    }
}
