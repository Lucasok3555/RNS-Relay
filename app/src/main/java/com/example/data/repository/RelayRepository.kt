package com.example.data.repository

import android.content.Context
import com.example.data.local.RelayDatabase
import com.example.data.local.RelayPreferences
import com.example.data.model.BleConfig
import com.example.data.model.RelaySettings
import com.example.data.model.TcpInterfaceEntity
import com.example.data.model.TransportMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class RelayRepository(context: Context) {
    private val dao = RelayDatabase.getInstance(context.applicationContext).tcpInterfaceDao()
    val preferences = RelayPreferences(context.applicationContext)

    val interfaces: Flow<List<TcpInterfaceEntity>> = dao.observeAll()
    val settings: StateFlow<RelaySettings> = preferences.settings

    suspend fun getInterfacesOnce(): List<TcpInterfaceEntity> = dao.getAllOnce()

    suspend fun addInterface(
        name: String,
        host: String,
        port: Int,
        mode: TransportMode
    ): Long {
        return dao.insert(
            TcpInterfaceEntity(
                name = name.trim().ifEmpty { "$host:$port" },
                host = host.trim(),
                port = port,
                mode = mode.configValue,
                enabled = true
            )
        )
    }

    suspend fun updateInterface(entity: TcpInterfaceEntity) {
        dao.update(
            entity.copy(
                name = entity.name.trim().ifEmpty { "${entity.host}:${entity.port}" },
                host = entity.host.trim()
            )
        )
    }

    suspend fun setInterfaceEnabled(id: Long, enabled: Boolean) {
        dao.setEnabled(id, enabled)
    }

    suspend fun deleteInterface(entity: TcpInterfaceEntity) {
        dao.delete(entity)
    }

    fun setAutoStartOnBoot(enabled: Boolean) = preferences.setAutoStartOnBoot(enabled)
    fun setLowPowerMode(enabled: Boolean) = preferences.setLowPowerMode(enabled)
    fun setUniversalNetworkEnabled(enabled: Boolean) = preferences.setUniversalNetworkEnabled(enabled)
    fun setBleEnabled(enabled: Boolean) = preferences.setBleEnabled(enabled)
    fun setShareInstanceEnabled(enabled: Boolean) = preferences.setShareInstanceEnabled(enabled)
    fun setShouldRun(shouldRun: Boolean) = preferences.setShouldRun(shouldRun)
    fun updateBleConfig(config: BleConfig) = preferences.updateBleConfig(config)

    fun buildSharedInstanceConfigSnippet(settings: RelaySettings): String {
        return """
            # Instância compartilhada do RNS Relay (Android Transport Node)
            [reticulum]
              enable_transport = Yes
              share_instance = Yes
              shared_instance_port = ${settings.sharedInstancePort}
              instance_control_port = ${settings.controlPort}

            [interfaces]
              [[Android RNS Relay]]
                type = TCPClientInterface
                enabled = yes
                target_host = 127.0.0.1
                target_port = ${settings.sharedInstancePort}
                mode = full
        """.trimIndent()
    }
}
