package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.transport.NetworkStatus
import com.example.data.model.BleConfig
import com.example.data.model.LinkStatus
import com.example.data.model.NetworkMedium
import com.example.data.model.NodeRuntimeSnapshot
import com.example.data.model.RelaySettings
import com.example.data.model.TcpInterfaceEntity
import com.example.data.model.TransportMode
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalRelayColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InterfacesScreen(
    settings: RelaySettings,
    runtime: NodeRuntimeSnapshot,
    networkStatus: NetworkStatus,
    tcpInterfaces: List<TcpInterfaceEntity>,
    hasBlePermission: Boolean,
    onToggleUniversalNetwork: (Boolean) -> Unit,
    onToggleBle: (Boolean) -> Unit,
    onRequestBlePermission: () -> Unit,
    onUpdateBleConfig: (BleConfig) -> Unit,
    onAddTcpInterface: (name: String, host: String, port: Int, mode: TransportMode) -> Unit,
    onUpdateTcpInterface: (TcpInterfaceEntity) -> Unit,
    onToggleTcpInterface: (Long, Boolean) -> Unit,
    onDeleteTcpInterface: (TcpInterfaceEntity) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val extended = LocalRelayColors.current

    var showAddEditDialog by remember { mutableStateOf(false) }
    var editingInterface by remember { mutableStateOf<TcpInterfaceEntity?>(null) }
    var deletingInterface by remember { mutableStateOf<TcpInterfaceEntity?>(null) }
    var showBleDialog by remember { mutableStateOf(false) }

    val mediumLabel = when (networkStatus.medium) {
        NetworkMedium.WIFI -> stringResource(R.string.network_medium_wifi)
        NetworkMedium.CELLULAR -> stringResource(R.string.network_medium_cellular)
        NetworkMedium.ETHERNET -> stringResource(R.string.network_medium_ethernet)
        NetworkMedium.VPN -> stringResource(R.string.network_medium_vpn)
        NetworkMedium.BLUETOOTH -> stringResource(R.string.network_medium_bluetooth)
        NetworkMedium.OTHER -> stringResource(R.string.network_medium_other)
        NetworkMedium.NONE -> stringResource(R.string.network_status_offline)
    }

    val mediumIcon = when (networkStatus.medium) {
        NetworkMedium.ETHERNET -> Icons.Rounded.Cable
        NetworkMedium.WIFI -> Icons.Rounded.Wifi
        NetworkMedium.CELLULAR -> Icons.Rounded.SignalCellularAlt
        NetworkMedium.VPN -> Icons.Rounded.VpnKey
        NetworkMedium.BLUETOOTH -> Icons.Rounded.Bluetooth
        else -> Icons.Rounded.Lan
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentPadding.calculateTopPadding() + 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column {
                    Text(
                        text = stringResource(R.string.interfaces_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.interfaces_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 1. Universal Network Interface Card
            item {
                SectionHeader(title = stringResource(R.string.section_network_universal))
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (settings.universalNetworkEnabled && networkStatus.isConnected) {
                            extended.tcpAccent.copy(alpha = 0.4f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(extended.tcpContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = mediumIcon,
                                    contentDescription = null,
                                    tint = extended.tcpAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.network_universal_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = mediumLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (networkStatus.isConnected) extended.running
                                    else extended.warning
                                )
                            }
                            Switch(
                                checked = settings.universalNetworkEnabled,
                                onCheckedChange = onToggleUniversalNetwork,
                                modifier = Modifier.testTag("universal_network_switch")
                            )
                        }

                        Text(
                            text = stringResource(R.string.network_universal_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val mediums = listOf(
                                NetworkMedium.ETHERNET to stringResource(R.string.network_medium_ethernet),
                                NetworkMedium.WIFI to stringResource(R.string.network_medium_wifi),
                                NetworkMedium.CELLULAR to stringResource(R.string.network_medium_cellular),
                                NetworkMedium.VPN to stringResource(R.string.network_medium_vpn)
                            )
                            mediums.forEach { (medium, label) ->
                                val isCurrent = networkStatus.medium == medium
                                TelemetryBadge(
                                    label = label,
                                    accent = if (isCurrent) extended.running
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    container = if (isCurrent) extended.runningContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLow
                                )
                            }
                        }
                    }
                }
            }

            // 2. Bluetooth LE (Columba) Interface Card
            item {
                SectionHeader(title = stringResource(R.string.section_bluetooth_columba))
                Spacer(modifier = Modifier.height(6.dp))
                val bleStateColor = when (runtime.bleStatus) {
                    LinkStatus.CONNECTED -> extended.running
                    LinkStatus.ADVERTISING, LinkStatus.LISTENING -> extended.bleAccent
                    LinkStatus.ERROR -> MaterialTheme.colorScheme.error
                    LinkStatus.WAITING_NETWORK -> extended.warning
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val bleStateLabel = when (runtime.bleStatus) {
                    LinkStatus.CONNECTED -> stringResource(R.string.state_connected)
                    LinkStatus.ADVERTISING -> stringResource(R.string.state_advertising)
                    LinkStatus.LISTENING -> stringResource(R.string.state_listening)
                    LinkStatus.ERROR -> runtime.bleDetail.ifEmpty { stringResource(R.string.state_error) }
                    LinkStatus.WAITING_NETWORK -> runtime.bleDetail.ifEmpty { stringResource(R.string.state_waiting) }
                    else -> stringResource(R.string.state_disabled)
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (settings.bleEnabled) extended.bleAccent.copy(alpha = 0.4f)
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(extended.bleContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bluetooth,
                                    contentDescription = null,
                                    tint = extended.bleAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.ble_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = bleStateLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = bleStateColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = settings.bleEnabled,
                                onCheckedChange = onToggleBle,
                                modifier = Modifier.testTag("ble_columba_switch")
                            )
                        }

                        Text(
                            text = stringResource(R.string.ble_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (!hasBlePermission) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = extended.warningContainer,
                                border = BorderStroke(1.dp, extended.warning.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.ble_perm_needed),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Button(
                                        onClick = onRequestBlePermission,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("grant_ble_permission_button"),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = extended.warning,
                                            contentColor = MaterialTheme.colorScheme.background
                                        )
                                    ) {
                                        Text(stringResource(R.string.ble_perm_grant))
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = stringResource(R.string.ble_peers_label),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = runtime.blePeerCount.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = extended.bleAccent
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = stringResource(R.string.ble_mtu_label),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "${runtime.bleNegotiatedMtu} B",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.ble_uuid_label),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = settings.bleConfig.serviceUuid,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = { showBleDialog = true },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("ble_config_button"),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.ble_edit_uuids), maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 3. TCP/IP Interfaces Section
            item {
                SectionHeader(
                    title = stringResource(R.string.section_tcp_interfaces),
                    trailing = {
                        Button(
                            onClick = {
                                editingInterface = null
                                showAddEditDialog = true
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("add_tcp_interface_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_add_interface))
                        }
                    }
                )
            }

            if (tcpInterfaces.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Dns,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = stringResource(R.string.empty_tcp_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.empty_tcp_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(tcpInterfaces, key = { it.id }) { iface ->
                    val info = runtime.tcpStates[iface.id]
                    val linkStatus = when {
                        !iface.enabled -> LinkStatus.DISABLED
                        info != null -> info.status
                        else -> LinkStatus.WAITING_NETWORK
                    }
                    val dotColor = when (linkStatus) {
                        LinkStatus.CONNECTED -> extended.running
                        LinkStatus.CONNECTING -> extended.warning
                        LinkStatus.ERROR -> MaterialTheme.colorScheme.error
                        LinkStatus.WAITING_NETWORK -> extended.tcpAccent
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val statusLabel = when (linkStatus) {
                        LinkStatus.CONNECTED -> stringResource(R.string.state_connected)
                        LinkStatus.CONNECTING -> stringResource(R.string.state_connecting)
                        LinkStatus.WAITING_NETWORK -> stringResource(R.string.state_waiting)
                        LinkStatus.ERROR -> info?.detail?.ifEmpty { stringResource(R.string.state_error) }
                            ?: stringResource(R.string.state_error)
                        else -> stringResource(R.string.state_disabled)
                    }

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (linkStatus == LinkStatus.CONNECTED) extended.running.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tcp_interface_card_${iface.id}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPulseDot(
                                    color = dotColor,
                                    isPulsing = linkStatus == LinkStatus.CONNECTED ||
                                        linkStatus == LinkStatus.CONNECTING,
                                    dotSize = 9.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = iface.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${iface.host}:${iface.port}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extended.tcpAccent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Switch(
                                    checked = iface.enabled,
                                    onCheckedChange = { onToggleTcpInterface(iface.id, it) },
                                    modifier = Modifier.testTag("tcp_toggle_${iface.id}")
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    TelemetryBadge(
                                        label = iface.mode.uppercase(),
                                        accent = extended.tcpAccent,
                                        container = extended.tcpContainer
                                    )
                                    Text(
                                        text = statusLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = dotColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = {
                                            editingInterface = iface
                                            showAddEditDialog = true
                                        },
                                        modifier = Modifier.testTag("tcp_edit_${iface.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = stringResource(R.string.action_edit),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { deletingInterface = iface },
                                        modifier = Modifier.testTag("tcp_delete_${iface.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }

                            if (info != null && (info.rxBytes > 0L || info.txBytes > 0L)) {
                                Text(
                                    text = "RX ${formatBytes(info.rxBytes)} · TX ${formatBytes(info.txBytes)} · HDLC ${info.packetsIn}/${info.packetsOut}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddEditDialog) {
        TcpInterfaceEditorDialog(
            initial = editingInterface,
            onDismiss = { showAddEditDialog = false },
            onSave = { name, host, port, mode ->
                val current = editingInterface
                if (current == null) {
                    onAddTcpInterface(name, host, port, mode)
                } else {
                    onUpdateTcpInterface(
                        current.copy(name = name, host = host, port = port, mode = mode.configValue)
                    )
                }
                showAddEditDialog = false
            }
        )
    }

    val pendingDelete = deletingInterface
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingInterface = null },
            title = { Text(stringResource(R.string.confirm_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.confirm_delete_body,
                        "${pendingDelete.name} (${pendingDelete.host}:${pendingDelete.port})"
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteTcpInterface(pendingDelete)
                        deletingInterface = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingInterface = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showBleDialog) {
        BleConfigDialog(
            initial = settings.bleConfig,
            onDismiss = { showBleDialog = false },
            onSave = { updated ->
                onUpdateBleConfig(updated)
                showBleDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TcpInterfaceEditorDialog(
    initial: TcpInterfaceEntity?,
    onDismiss: () -> Unit,
    onSave: (name: String, host: String, port: Int, mode: TransportMode) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var host by remember(initial) { mutableStateOf(initial?.host ?: "") }
    var portText by remember(initial) { mutableStateOf(initial?.port?.toString() ?: "4242") }
    var mode by remember(initial) {
        mutableStateOf(TransportMode.fromConfig(initial?.mode ?: TransportMode.FULL.configValue))
    }
    var hostError by remember { mutableStateOf(false) }
    var portError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.dialog_add_title else R.string.dialog_edit_title
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_name)) },
                    placeholder = { Text(stringResource(R.string.field_hint_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tcp_name_input")
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = {
                        host = it
                        hostError = false
                    },
                    label = { Text(stringResource(R.string.field_host)) },
                    placeholder = { Text(stringResource(R.string.field_hint_host)) },
                    singleLine = true,
                    isError = hostError,
                    supportingText = if (hostError) {
                        { Text(stringResource(R.string.error_invalid_host)) }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tcp_host_input")
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { input ->
                        portText = input.filter { it.isDigit() }.take(5)
                        portError = false
                    },
                    label = { Text(stringResource(R.string.field_port)) },
                    placeholder = { Text(stringResource(R.string.field_hint_port)) },
                    singleLine = true,
                    isError = portError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = if (portError) {
                        { Text(stringResource(R.string.error_invalid_port)) }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tcp_port_input")
                )
                Text(
                    text = stringResource(R.string.field_mode),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransportMode.entries.forEach { option ->
                        FilterChip(
                            selected = mode == option,
                            onClick = { mode = option },
                            label = { Text(option.label) },
                            modifier = Modifier.testTag("tcp_mode_${option.configValue}")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedHost = host.trim()
                    val parsedPort = portText.toIntOrNull()
                    if (trimmedHost.isEmpty() || trimmedHost.contains(" ")) {
                        hostError = true
                    } else if (parsedPort == null || parsedPort !in 1..65535) {
                        portError = true
                    } else {
                        onSave(name.trim(), trimmedHost, parsedPort, mode)
                    }
                },
                modifier = Modifier.testTag("save_tcp_interface_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun BleConfigDialog(
    initial: BleConfig,
    onDismiss: () -> Unit,
    onSave: (BleConfig) -> Unit
) {
    var serviceUuid by remember(initial) { mutableStateOf(initial.serviceUuid) }
    var rxUuid by remember(initial) { mutableStateOf(initial.rxCharUuid) }
    var txUuid by remember(initial) { mutableStateOf(initial.txCharUuid) }
    var idUuid by remember(initial) { mutableStateOf(initial.identityCharUuid) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_ble_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = serviceUuid,
                    onValueChange = { serviceUuid = it },
                    label = { Text(stringResource(R.string.field_service_uuid)) },
                    textStyle = MaterialTheme.typography.labelSmall,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rxUuid,
                    onValueChange = { rxUuid = it },
                    label = { Text(stringResource(R.string.field_rx_uuid)) },
                    textStyle = MaterialTheme.typography.labelSmall,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = txUuid,
                    onValueChange = { txUuid = it },
                    label = { Text(stringResource(R.string.field_tx_uuid)) },
                    textStyle = MaterialTheme.typography.labelSmall,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = idUuid,
                    onValueChange = { idUuid = it },
                    label = { Text(stringResource(R.string.field_id_uuid)) },
                    textStyle = MaterialTheme.typography.labelSmall,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = {
                        serviceUuid = BleConfig.DEFAULT_SERVICE_UUID
                        rxUuid = BleConfig.DEFAULT_RX_CHAR_UUID
                        txUuid = BleConfig.DEFAULT_TX_CHAR_UUID
                        idUuid = BleConfig.DEFAULT_IDENTITY_CHAR_UUID
                    },
                    modifier = Modifier.testTag("restore_ble_defaults_button")
                ) {
                    Text(stringResource(R.string.action_restore_defaults))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        BleConfig(
                            serviceUuid = serviceUuid.trim(),
                            rxCharUuid = rxUuid.trim(),
                            txCharUuid = txUuid.trim(),
                            identityCharUuid = idUuid.trim()
                        )
                    )
                },
                modifier = Modifier.testTag("save_ble_config_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
