package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class NodeRunStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

enum class LinkStatus {
    DISABLED,
    WAITING_NETWORK,
    CONNECTING,
    CONNECTED,
    LISTENING,
    ADVERTISING,
    ERROR
}

enum class NetworkMedium {
    NONE,
    ETHERNET,
    WIFI,
    CELLULAR,
    VPN,
    BLUETOOTH,
    OTHER
}

enum class LogCategory {
    SYSTEM,
    TCP,
    BLE
}

enum class LogLevel {
    INFO,
    WARN,
    ERROR
}

enum class TransportMode(val configValue: String, val label: String) {
    FULL("full", "Full"),
    ROAMING("roaming", "Roaming"),
    BOUNDARY("boundary", "Boundary");

    companion object {
        fun fromConfig(value: String): TransportMode =
            entries.firstOrNull { it.configValue.equals(value, ignoreCase = true) } ?: FULL
    }
}

@Entity(tableName = "tcp_interfaces")
data class TcpInterfaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val host: String,
    val port: Int,
    val mode: String = TransportMode.FULL.configValue,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

data class InterfaceRuntimeInfo(
    val id: String,
    val status: LinkStatus = LinkStatus.DISABLED,
    val detail: String = "",
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val packetsIn: Long = 0L,
    val packetsOut: Long = 0L,
    val lastActivityMs: Long = 0L
)

data class NodeLogEntry(
    val id: Long,
    val timestampMs: Long,
    val category: LogCategory,
    val level: LogLevel,
    val message: String
)

data class BleConfig(
    val serviceUuid: String = DEFAULT_SERVICE_UUID,
    val rxCharUuid: String = DEFAULT_RX_CHAR_UUID,
    val txCharUuid: String = DEFAULT_TX_CHAR_UUID,
    val identityCharUuid: String = DEFAULT_IDENTITY_CHAR_UUID
) {
    companion object {
        const val DEFAULT_SERVICE_UUID = "37145b00-442d-4a94-917f-8f42c5da28e3"
        const val DEFAULT_RX_CHAR_UUID = "37145b00-442d-4a94-917f-8f42c5da28e4"
        const val DEFAULT_TX_CHAR_UUID = "37145b00-442d-4a94-917f-8f42c5da28e5"
        const val DEFAULT_IDENTITY_CHAR_UUID = "37145b00-442d-4a94-917f-8f42c5da28e6"
        const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"
    }
}

data class RelaySettings(
    val autoStartOnBoot: Boolean = true,
    val lowPowerMode: Boolean = true,
    val universalNetworkEnabled: Boolean = true,
    val bleEnabled: Boolean = true,
    val shareInstanceEnabled: Boolean = true,
    val sharedInstancePort: Int = DEFAULT_SHARED_PORT,
    val controlPort: Int = DEFAULT_CONTROL_PORT,
    val nodeIdentityHex: String = "",
    val shouldRun: Boolean = false,
    val bleConfig: BleConfig = BleConfig()
) {
    companion object {
        const val DEFAULT_SHARED_PORT = 37428
        const val DEFAULT_CONTROL_PORT = 37429
    }
}

data class NodeRuntimeSnapshot(
    val status: NodeRunStatus = NodeRunStatus.STOPPED,
    val startedAtMs: Long = 0L,
    val packetsRelayed: Long = 0L,
    val totalRxBytes: Long = 0L,
    val totalTxBytes: Long = 0L,
    val activeNetworkMedium: NetworkMedium = NetworkMedium.NONE,
    val activeNetworkLabel: String = "",
    val sharedInstanceRunning: Boolean = false,
    val sharedInstanceClients: Int = 0,
    val sharedInstancePort: Int = RelaySettings.DEFAULT_SHARED_PORT,
    val bleStatus: LinkStatus = LinkStatus.DISABLED,
    val bleDetail: String = "",
    val blePeerCount: Int = 0,
    val bleNegotiatedMtu: Int = 23,
    val tcpStates: Map<Long, InterfaceRuntimeInfo> = emptyMap(),
    val usedRamMb: Float = 0f,
    val totalRamMb: Float = 0f,
    val lastError: String? = null
)
