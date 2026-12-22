package com.example.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.transport.NetworkMonitor
import com.example.data.model.BleConfig
import com.example.data.model.LogCategory
import com.example.data.model.NodeLogEntry
import com.example.data.model.NodeRunStatus
import com.example.data.model.NodeRuntimeSnapshot
import com.example.data.model.RelaySettings
import com.example.data.model.TcpInterfaceEntity
import com.example.data.model.TransportMode
import com.example.data.repository.RelayRepository
import com.example.service.NodeLogBuffer
import com.example.service.ReticulumNodeService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RelayViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val repository = RelayRepository(appContext)
    private val passiveNetMonitor = NetworkMonitor(appContext) {}

    val settings: StateFlow<RelaySettings> = repository.settings
    val runtime: StateFlow<NodeRuntimeSnapshot> = ReticulumNodeService.runtimeState

    val tcpInterfaces: StateFlow<List<TcpInterfaceEntity>> = repository.interfaces
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _selectedLogFilter = MutableStateFlow<LogCategory?>(null)
    val selectedLogFilter: StateFlow<LogCategory?> = _selectedLogFilter.asStateFlow()

    val filteredLogs: StateFlow<List<NodeLogEntry>> = combine(
        NodeLogBuffer.entries,
        _selectedLogFilter
    ) { entries, filter ->
        if (filter == null) entries else entries.filter { it.category == filter }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _hasBlePermission = MutableStateFlow(checkBlePermission())
    val hasBlePermission: StateFlow<Boolean> = _hasBlePermission.asStateFlow()

    private val _currentNetworkSnapshot = MutableStateFlow(passiveNetMonitor.queryCurrentNetwork())
    val currentNetworkSnapshot = _currentNetworkSnapshot.asStateFlow()

    init {
        passiveNetMonitor.refresh().also { _currentNetworkSnapshot.value = it }
    }

    fun refreshPermissionsAndNetwork() {
        _hasBlePermission.value = checkBlePermission()
        _currentNetworkSnapshot.value = passiveNetMonitor.queryCurrentNetwork()
    }

    fun toggleNodeRunning() {
        val status = runtime.value.status
        if (status == NodeRunStatus.RUNNING || status == NodeRunStatus.STARTING) {
            ReticulumNodeService.stopService(appContext)
        } else {
            ReticulumNodeService.startService(appContext)
        }
    }

    fun startNode() {
        if (runtime.value.status == NodeRunStatus.STOPPED || runtime.value.status == NodeRunStatus.ERROR) {
            ReticulumNodeService.startService(appContext)
        }
    }

    fun stopNode() {
        ReticulumNodeService.stopService(appContext)
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        repository.setAutoStartOnBoot(enabled)
    }

    fun setLowPowerMode(enabled: Boolean) {
        repository.setLowPowerMode(enabled)
        ReticulumNodeService.refreshService(appContext)
    }

    fun setUniversalNetworkEnabled(enabled: Boolean) {
        repository.setUniversalNetworkEnabled(enabled)
        ReticulumNodeService.refreshService(appContext)
    }

    fun setBleEnabled(enabled: Boolean) {
        repository.setBleEnabled(enabled)
        ReticulumNodeService.refreshService(appContext)
    }

    fun setShareInstanceEnabled(enabled: Boolean) {
        repository.setShareInstanceEnabled(enabled)
        ReticulumNodeService.refreshService(appContext)
    }

    fun updateBleConfig(config: BleConfig) {
        repository.updateBleConfig(config)
        ReticulumNodeService.refreshService(appContext)
    }

    fun addTcpInterface(name: String, host: String, port: Int, mode: TransportMode) {
        viewModelScope.launch {
            repository.addInterface(name, host, port, mode)
        }
    }

    fun updateTcpInterface(entity: TcpInterfaceEntity) {
        viewModelScope.launch {
            repository.updateInterface(entity)
        }
    }

    fun setTcpInterfaceEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch {
            repository.setInterfaceEnabled(id, enabled)
        }
    }

    fun deleteTcpInterface(entity: TcpInterfaceEntity) {
        viewModelScope.launch {
            repository.deleteInterface(entity)
        }
    }

    fun setLogFilter(category: LogCategory?) {
        _selectedLogFilter.value = category
    }

    fun clearLogs() {
        NodeLogBuffer.clear()
    }

    fun buildShareText(): String = repository.buildSharedInstanceConfigSnippet(settings.value)

    private fun checkBlePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }
}
