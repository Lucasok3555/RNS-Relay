package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InterfacesScreen
import com.example.ui.screens.LogScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.RelayViewModel
import kotlinx.coroutines.launch

enum class AppTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME(
        route = "home",
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_home"
    ),
    INTERFACES(
        route = "interfaces",
        labelRes = R.string.nav_interfaces,
        selectedIcon = Icons.Rounded.Hub,
        unselectedIcon = Icons.Outlined.Hub,
        testTag = "nav_interfaces"
    ),
    LOGS(
        route = "logs",
        labelRes = R.string.nav_logs,
        selectedIcon = Icons.Rounded.Terminal,
        unselectedIcon = Icons.Outlined.Terminal,
        testTag = "nav_logs"
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme(darkTheme = true) {
                RnsRelayApp()
            }
        }
    }
}

@Composable
private fun RnsRelayApp(
    viewModel: RelayViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val runtime by viewModel.runtime.collectAsStateWithLifecycle()
    val tcpInterfaces by viewModel.tcpInterfaces.collectAsStateWithLifecycle()
    val hasBlePermission by viewModel.hasBlePermission.collectAsStateWithLifecycle()
    val networkStatus by viewModel.currentNetworkSnapshot.collectAsStateWithLifecycle()
    val logs by viewModel.filteredLogs.collectAsStateWithLifecycle()
    val selectedLogFilter by viewModel.selectedLogFilter.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(AppTab.HOME) }

    // Return to Home tab on back press from secondary tabs
    BackHandler(enabled = currentTab != AppTab.HOME) {
        currentTab = AppTab.HOME
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissionsAndNetwork()
    }

    val blePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissionsAndNetwork()
    }

    LaunchedEffect(Unit) {
        viewModel.refreshPermissionsAndNetwork()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val requestBlePermissions = {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        blePermLauncher.launch(perms)
    }

    val shareConfig = {
        val snippet = viewModel.buildShareText()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "RNS Relay Shared Instance")
            putExtra(Intent.EXTRA_TEXT, snippet)
        }
        context.startActivity(
            Intent.createChooser(intent, context.getString(R.string.share_chooser_title))
        )
    }

    val copyToClipboard: (String, String, Int) -> Unit = { label, text, msgRes ->
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(msgRes))
        }
    }

    val openBatterySettings = {
        val intent = try {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } catch (_: Exception) {
            Intent(Settings.ACTION_SETTINGS)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            // Device ROM omitted settings screen
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                val contentPadding = if (useRail) {
                    PaddingValues(
                        top = innerPadding.calculateTopPadding(),
                        bottom = innerPadding.calculateBottomPadding()
                    )
                } else {
                    innerPadding
                }

                when (currentTab) {
                    AppTab.HOME -> HomeScreen(
                        settings = settings,
                        runtime = runtime,
                        enabledTcpCount = tcpInterfaces.count { it.enabled },
                        onToggleNode = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            viewModel.toggleNodeRunning()
                        },
                        onToggleAutoBoot = viewModel::setAutoStartOnBoot,
                        onToggleLowPower = viewModel::setLowPowerMode,
                        onToggleShareInstance = viewModel::setShareInstanceEnabled,
                        onShareInstance = shareConfig,
                        onCopyConfig = {
                            copyToClipboard(
                                "RNS Shared Instance",
                                viewModel.buildShareText(),
                                R.string.msg_config_copied
                            )
                        },
                        onCopyIdentity = {
                            copyToClipboard(
                                "RNS Node Identity",
                                settings.nodeIdentityHex,
                                R.string.msg_hash_copied
                            )
                        },
                        onOpenBatterySettings = openBatterySettings,
                        contentPadding = contentPadding,
                        modifier = Modifier.weight(1f)
                    )

                    AppTab.INTERFACES -> InterfacesScreen(
                        settings = settings,
                        runtime = runtime,
                        networkStatus = networkStatus,
                        tcpInterfaces = tcpInterfaces,
                        hasBlePermission = hasBlePermission,
                        onToggleUniversalNetwork = viewModel::setUniversalNetworkEnabled,
                        onToggleBle = { enabled ->
                            if (enabled && !hasBlePermission) {
                                requestBlePermissions()
                            }
                            viewModel.setBleEnabled(enabled)
                        },
                        onRequestBlePermission = requestBlePermissions,
                        onUpdateBleConfig = viewModel::updateBleConfig,
                        onAddTcpInterface = viewModel::addTcpInterface,
                        onUpdateTcpInterface = viewModel::updateTcpInterface,
                        onToggleTcpInterface = viewModel::setTcpInterfaceEnabled,
                        onDeleteTcpInterface = viewModel::deleteTcpInterface,
                        contentPadding = contentPadding,
                        modifier = Modifier.weight(1f)
                    )

                    AppTab.LOGS -> LogScreen(
                        logs = logs,
                        selectedFilter = selectedLogFilter,
                        onSelectFilter = viewModel::setLogFilter,
                        onClearLogs = viewModel::clearLogs,
                        contentPadding = contentPadding,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
