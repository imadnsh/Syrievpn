package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.TunnelStatus
import com.example.ui.MainViewModel
import com.example.ui.screens.GamesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ServersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SpeedScreen
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.PulseVpnTheme

enum class AppTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME(R.string.nav_home, Icons.Rounded.Shield, Icons.Outlined.Shield, "nav_home"),
    GAMES(R.string.nav_games, Icons.Rounded.SportsEsports, Icons.Outlined.SportsEsports, "nav_games"),
    SERVERS(R.string.nav_servers, Icons.Rounded.Public, Icons.Outlined.Public, "nav_servers"),
    SPEED(R.string.nav_speed, Icons.Rounded.Speed, Icons.Outlined.Speed, "nav_speed"),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_settings"),
}

class MainActivity : ComponentActivity() {
    private var widgetAutoConnectTrigger by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleWidgetIntent(intent)
        setContent {
            PulseVpnTheme {
                PulseVpnRoot(autoConnectTrigger = widgetAutoConnectTrigger)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    private fun handleWidgetIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(com.example.widget.PulseVpnWidgetProvider.EXTRA_AUTO_CONNECT, false) == true) {
            intent.removeExtra(com.example.widget.PulseVpnWidgetProvider.EXTRA_AUTO_CONNECT)
            widgetAutoConnectTrigger++
        }
    }
}

@Composable
private fun PulseVpnRoot(
    autoConnectTrigger: Int = 0,
    viewModel: MainViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var currentTab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    val context = LocalContext.current
    val activity = context as? Activity

    androidx.compose.runtime.DisposableEffect(state.settings.fullProtectionEnabled, activity) {
        val enabled = state.settings.fullProtectionEnabled
        val monitor = if (enabled) {
            com.example.vpn.HardwarePrivacyMonitor(
                context = context,
                onCameraStateChanged = { inUse, label ->
                    com.example.vpn.TunnelStateHolder.updateCameraAlert(inUse, label)
                },
                onScreenCaptureRiskChanged = { risk ->
                    com.example.vpn.TunnelStateHolder.updateScreenCaptureAlert(risk)
                },
            )
        } else {
            null
        }
        if (enabled) {
            activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            monitor?.start()
        } else {
            activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            com.example.vpn.TunnelStateHolder.updateCameraAlert(false, "")
            com.example.vpn.TunnelStateHolder.updateScreenCaptureAlert(false)
        }
        onDispose {
            monitor?.stop()
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpn()
        }
    }

    val requestStartVpn: () -> Unit = remember(viewModel, vpnPermissionLauncher) {
        {
            val prepareIntent = viewModel.prepareVpnIntent()
            if (prepareIntent != null) {
                vpnPermissionLauncher.launch(prepareIntent)
            } else {
                viewModel.startVpn()
            }
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Proceed to VPN consent regardless of notification grant
        requestStartVpn()
    }

    val onToggleConnect: () -> Unit = {
        when (state.metrics.status) {
            TunnelStatus.CONNECTED,
            TunnelStatus.CONNECTING,
            TunnelStatus.RECONNECTING,
            -> viewModel.stopVpn()
            TunnelStatus.STOPPING -> Unit
            TunnelStatus.DISCONNECTED,
            TunnelStatus.ERROR,
            -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    requestStartVpn()
                }
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(autoConnectTrigger) {
        if (autoConnectTrigger > 0 && (state.metrics.status == TunnelStatus.DISCONNECTED || state.metrics.status == TunnelStatus.ERROR)) {
            requestStartVpn()
        }
    }

    if (currentTab != AppTab.HOME) {
        BackHandler { currentTab = AppTab.HOME }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val useRail = maxWidth >= 720.dp

        if (useRail) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    AppTab.entries.forEach { tab ->
                        val selected = currentTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { currentTab = tab },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = stringResource(tab.labelRes),
                                )
                            },
                            label = { Text(stringResource(tab.labelRes)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = PulseCyan,
                                selectedTextColor = PulseCyan,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag(tab.testTag),
                        )
                    }
                }
                TabContent(
                    currentTab = currentTab,
                    state = state,
                    viewModel = viewModel,
                    onToggleConnect = onToggleConnect,
                    onSwitchTab = { currentTab = it },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                        windowInsets = WindowInsets.navigationBars,
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = PulseCyan,
                                    selectedTextColor = PulseCyan,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                },
            ) { innerPadding ->
                TabContent(
                    currentTab = currentTab,
                    state = state,
                    viewModel = viewModel,
                    onToggleConnect = onToggleConnect,
                    onSwitchTab = { currentTab = it },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            }
        }
    }
}

@Composable
private fun TabContent(
    currentTab: AppTab,
    state: com.example.ui.DashboardUiState,
    viewModel: MainViewModel,
    onToggleConnect: () -> Unit,
    onSwitchTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Crossfade(targetState = currentTab, modifier = modifier, label = "tabCrossfade") { tab ->
        when (tab) {
            AppTab.HOME -> HomeScreen(
                state = state,
                onToggleConnect = onToggleConnect,
                onOpenServers = { onSwitchTab(AppTab.SERVERS) },
                onOpenSpeed = { onSwitchTab(AppTab.SPEED) },
                onSelectProfile = { viewModel.setSpeedProfile(it) },
                onQuickBoostGame = { game -> viewModel.boostGame(game) },
                onOpenGames = { onSwitchTab(AppTab.GAMES) },
                onOpenSettings = { onSwitchTab(AppTab.SETTINGS) },
                onApplySmartAuto = { viewModel.applySyriaSmartAuto() },
            )
            AppTab.GAMES -> GamesScreen(
                state = state,
                onRunAirProbe = { region -> viewModel.runAirProbe(region) },
                onToggleUdpRelay = { viewModel.setGameUdpDirectRelay(it) },
                onSelectSplitMode = { viewModel.setSplitTunnelMode(it) },
                onToggleGamePackage = { viewModel.toggleGamePackage(it) },
                onBoostGame = { game, region ->
                    viewModel.boostGame(game, region)
                    onSwitchTab(AppTab.HOME)
                },
            )
            AppTab.SERVERS -> ServersScreen(
                state = state,
                onSelectAutoRegion = {
                    viewModel.selectRegion("")
                    onSwitchTab(AppTab.HOME)
                },
                onSelectRegion = { code ->
                    viewModel.selectRegion(code)
                    onSwitchTab(AppTab.HOME)
                },
                onSelectServer = { node ->
                    viewModel.selectServerNode(node)
                    onSwitchTab(AppTab.HOME)
                },
                onProbeAll = { viewModel.probeAllServers() },
                onSearchChange = { viewModel.updateSearchQuery(it) },
                onFilterChange = { viewModel.updateServerFilter(it) },
                onRegionFilterToggle = { viewModel.updateRegionFilter(it) },
            )
            AppTab.SPEED -> SpeedScreen(
                state = state,
                onRunSpeedTest = { viewModel.runSpeedTest() },
            )
            AppTab.SETTINGS -> SettingsScreen(
                state = state,
                onSelectProtocol = { viewModel.setProtocolMode(it) },
                onSelectDns = { viewModel.setDnsProvider(it) },
                onWorkerPoolChange = { viewModel.setWorkerPoolSize(it) },
                onWorkerPoolChangeFinished = { viewModel.onTunnelConfigFinished() },
                onTunnelPoolChange = { viewModel.setTunnelPoolSize(it) },
                onTunnelPoolChangeFinished = { viewModel.onTunnelConfigFinished() },
                onSelectLoadBalanceMode = { viewModel.setLoadBalanceMode(it) },
                onToggleLoadBalanceFailover = { viewModel.setLoadBalanceFailover(it) },
                onSelectMtu = { viewModel.setMtu(it) },
                onToggleDnsCache = { viewModel.setEnableDnsCache(it) },
                onToggleCleanOnly = { viewModel.setOnlyCleanEntries(it) },
                onToggleHttpAssist = { viewModel.setHttpProxyAssist(it) },
                onToggleAutoReconnect = { viewModel.setAutoReconnect(it) },
                onToggleFullProtection = { viewModel.setFullProtectionEnabled(it) },
                onToggleStealthAdBlocker = { viewModel.setStealthAdBlockerEnabled(it) },
                onToggleSimShield = { viewModel.setSimShieldEnabled(it) },
                onApplySmartAuto = { viewModel.applySyriaSmartAuto() },
                onPinWidget = { viewModel.requestPinWidget() },
                onAddQuickTile = { onResult -> viewModel.requestAddQuickSettingsTile(onResult) },
                onClearLogs = { viewModel.clearLogs() },
            )
        }
    }
}
