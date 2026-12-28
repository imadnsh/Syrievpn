package com.example.ui

import android.app.Application
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.PulseVpnApp
import com.example.data.AirNodeResult
import com.example.data.DnsProvider
import com.example.data.GameCatalog
import com.example.data.GameProfile
import com.example.data.LoadBalanceMode
import com.example.data.ProbeProgress
import com.example.data.ProtocolMode
import com.example.data.RegionSummary
import com.example.data.ServerNode
import com.example.data.SpeedProfile
import com.example.data.SpeedTestState
import com.example.data.SplitTunnelMode
import com.example.data.TunnelLogEntry
import com.example.data.TunnelMetrics
import com.example.data.TunnelStatus
import com.example.data.VpnSettings
import com.example.vpn.PulseVpnService
import com.example.vpn.TunnelStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ServerFilter(val label: String) {
    ALL("All"),
    ONLINE("Online"),
    CLEAN("Clean"),
    FAST("<100ms"),
    QUIC("QUIC"),
    TLS("TLS"),
    SHADOWSOCKS("SS"),
}

data class DashboardUiState(
    val settings: VpnSettings = VpnSettings(),
    val metrics: TunnelMetrics = TunnelMetrics(),
    val servers: List<ServerNode> = emptyList(),
    val regions: List<RegionSummary> = emptyList(),
    val games: List<GameProfile> = emptyList(),
    val airResults: List<AirNodeResult> = emptyList(),
    val isRunningAir: Boolean = false,
    val probeProgress: ProbeProgress = ProbeProgress(),
    val speedTest: SpeedTestState = SpeedTestState(),
    val logs: List<TunnelLogEntry> = emptyList(),
    val searchQuery: String = "",
    val activeFilter: ServerFilter = ServerFilter.ONLINE,
    val regionFilter: String = "",
) {
    val totalServers: Int get() = servers.size
    val onlineServers: Int get() = servers.count { it.online }
    val cleanOnlineServers: Int get() = servers.count { it.online && !it.hasUsernameBug }
    val usernameBugCount: Int get() = servers.count { it.hasUsernameBug }
    val offlineServers: Int get() = servers.count { !it.online }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as PulseVpnApp).container
    private val serverRepo = container.serverRepository
    private val settingsRepo = container.settingsRepository
    private val speedTestEngine = container.speedTestEngine

    private val searchQuery = MutableStateFlow("")
    private val activeFilter = MutableStateFlow(ServerFilter.ONLINE)
    private val regionFilter = MutableStateFlow("")
    private val gamesList = MutableStateFlow<List<GameProfile>>(emptyList())
    private val isRunningAir = MutableStateFlow(false)

    val uiState: StateFlow<DashboardUiState> = combine(
        combine(
            settingsRepo.settingsFlow,
            TunnelStateHolder.metrics,
            serverRepo.servers,
            serverRepo.probeProgress,
        ) { settings, metrics, servers, probe ->
            Quad(settings, metrics, servers, probe)
        },
        combine(
            speedTestEngine.state,
            TunnelStateHolder.logs,
            searchQuery,
            activeFilter,
            regionFilter,
        ) { speed, logs, query, filter, reg ->
            Quint(speed, logs, query, filter, reg)
        },
        combine(
            gamesList,
            TunnelStateHolder.airResults,
            isRunningAir,
        ) { games, air, runningAir ->
            Triple(games, air, runningAir)
        },
    ) { q1, q2, g ->
        DashboardUiState(
            settings = q1.a,
            metrics = q1.b,
            servers = q1.c,
            regions = serverRepo.getRegionSummaries(q1.c),
            probeProgress = q1.d,
            speedTest = q2.a,
            logs = q2.b,
            searchQuery = q2.c,
            activeFilter = q2.d,
            regionFilter = q2.e,
            games = g.first,
            airResults = g.second,
            isRunningAir = g.third,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardUiState(),
    )

    init {
        viewModelScope.launch {
            serverRepo.ensureLoaded()
            gamesList.value = GameCatalog.detectInstalled(getApplication())
        }
    }

    fun prepareVpnIntent() = VpnService.prepare(getApplication())

    fun startVpn() {
        PulseVpnService.startConnect(getApplication())
    }

    fun stopVpn() {
        PulseVpnService.sendDisconnect(getApplication())
    }

    fun probeAllServers() {
        viewModelScope.launch {
            serverRepo.probeAllServers(timeoutMs = 1200)
        }
    }

    fun runAirProbe(preferredRegion: String = "") {
        if (isRunningAir.value) return
        viewModelScope.launch {
            isRunningAir.value = true
            try {
                val results = serverRepo.runAirGamingProbe(preferredRegion = preferredRegion, maxCandidates = 20)
                TunnelStateHolder.setAirResults(results)
                if (results.isNotEmpty()) {
                    val top = results.first()
                    TunnelStateHolder.addLog(
                        "AIR",
                        "Best gaming node: ${top.region} ${top.ip} (avg=${String.format("%.1f", top.avgMs)}ms, jitter=${String.format("%.1f", top.jitterMs)}ms, loss=${top.lossCount}/5)",
                    )
                }
            } finally {
                isRunningAir.value = false
            }
        }
    }

    fun boostGame(game: GameProfile, regionOverride: String? = null) {
        viewModelScope.launch {
            val targetRegion = regionOverride?.takeIf { it.isNotBlank() } ?: game.recommendedRegion
            val best = TunnelStateHolder.airResults.value.firstOrNull {
                it.region.equals(targetRegion, true)
            }
            settingsRepo.applyGameBoostPreset(game, best?.serverId, targetRegion)
            TunnelStateHolder.addLog(
                "GAME",
                "Boost preset applied for ${game.name}: Single-IP 1x + Zero-Leak UDP OFF + MTU ${game.recommendedMtu} + Region $targetRegion",
            )
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun runSpeedTest() {
        viewModelScope.launch {
            speedTestEngine.runSpeedTest()
        }
    }

    fun selectRegion(regionCode: String) {
        viewModelScope.launch {
            settingsRepo.setSelectedRegion(regionCode)
            settingsRepo.clearActiveGame()
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                stopVpn()
            }
        }
    }

    fun selectServerNode(node: ServerNode) {
        viewModelScope.launch {
            settingsRepo.setPinnedServer(node.id, node.region)
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun setProtocolMode(mode: ProtocolMode) {
        viewModelScope.launch { settingsRepo.setProtocolMode(mode) }
    }

    fun setSpeedProfile(profile: SpeedProfile) {
        viewModelScope.launch { settingsRepo.setSpeedProfile(profile) }
    }

    fun setDnsProvider(provider: DnsProvider) {
        viewModelScope.launch { settingsRepo.setDnsProvider(provider) }
    }

    fun setWorkerPoolSize(size: Int) {
        viewModelScope.launch { settingsRepo.setWorkerPoolSize(size) }
    }

    fun setTunnelPoolSize(size: Int) {
        val clamped = size.coerceIn(1, 8)
        TunnelStateHolder.configureLoadBalanceTarget(clamped)
        viewModelScope.launch { settingsRepo.setTunnelPoolSize(clamped) }
    }

    fun setLoadBalanceMode(mode: LoadBalanceMode) {
        TunnelStateHolder.configureLoadBalanceTarget(mode.tunnelCount)
        viewModelScope.launch {
            settingsRepo.setLoadBalanceMode(mode)
            TunnelStateHolder.addLog(
                "LB",
                "Load Balance mode set to ${mode.displayName} (${mode.tunnelCount}x tunnels, ${mode.recommendedWorkers}x workers)",
            )
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun setLoadBalanceFailover(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setLoadBalanceFailover(enabled) }
    }

    fun setMtu(mtu: Int) {
        viewModelScope.launch { settingsRepo.setMtu(mtu) }
    }

    fun setEnableDnsCache(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setEnableDnsCache(enabled) }
    }

    fun setGameUdpDirectRelay(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setGameUdpDirectRelay(enabled) }
    }

    fun setSplitTunnelMode(mode: SplitTunnelMode) {
        viewModelScope.launch { settingsRepo.setSplitTunnelMode(mode) }
    }

    fun toggleGamePackage(pkg: String) {
        viewModelScope.launch { settingsRepo.toggleGamePackage(pkg) }
    }

    fun setOnlyCleanEntries(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setOnlyCleanEntries(enabled) }
    }

    fun setHttpProxyAssist(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setHttpProxyAssist(enabled) }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoReconnect(enabled) }
    }

    fun setFullProtectionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setFullProtectionEnabled(enabled)
            TunnelStateHolder.addLog(
                "SHIELD",
                if (enabled) "Full Protection ON (FLAG_SECURE + hardware watchdog + zero-leak lock)" else "Full Protection OFF",
            )
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun setStealthAdBlockerEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setStealthAdBlockerEnabled(enabled)
            TunnelStateHolder.addLog(
                "ADBLOCK",
                if (enabled) "Stealth Ad Blocker ON (low-detection DNS filter)" else "Stealth Ad Blocker OFF",
            )
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun setSimShieldEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setSimShieldEnabled(enabled)
            TunnelStateHolder.addLog(
                "SIM",
                if (enabled) "SIM & Carrier Shield ON (carrier-tracker DNS filter + cellular bypass lock)" else "SIM & Carrier Shield OFF",
            )
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun applySyriaSmartAuto() {
        viewModelScope.launch {
            settingsRepo.applySyriaSmartAuto()
            TunnelStateHolder.addLog(
                "AUTO",
                "Smart Auto enabled: Anti-DPI AUTO_TURBO + 2x pool + MTU 1320 + Ordered DSCP EF Game UDP + DNS Cache",
            )
            val status = TunnelStateHolder.metrics.value.status
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                PulseVpnService.sendDisconnect(getApplication())
            }
        }
    }

    fun requestPinWidget(): Boolean {
        val ctx = getApplication<Application>()
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
            if (mgr.isRequestPinAppWidgetSupported) {
                val provider = android.content.ComponentName(ctx, com.example.widget.PulseVpnWidgetProvider::class.java)
                mgr.requestPinAppWidget(provider, null, null)
            } else {
                false
            }
        } else {
            false
        }
    }

    fun requestAddQuickSettingsTile(onResult: (String) -> Unit) {
        val ctx = getApplication<Application>()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val sbm = ctx.getSystemService(android.app.StatusBarManager::class.java)
            if (sbm == null) {
                onResult("Pull down Quick Settings → Edit (pencil) → add PulseVPN")
                return
            }
            val component = android.content.ComponentName(ctx, com.example.vpn.PulseVpnTileService::class.java)
            val icon = android.graphics.drawable.Icon.createWithResource(ctx, com.example.R.drawable.ic_qs_vpn_on)
            runCatching {
                sbm.requestAddTileService(
                    component,
                    ctx.getString(com.example.R.string.qs_tile_label),
                    icon,
                    ctx.mainExecutor,
                ) { resultCode ->
                    val msg = when (resultCode) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            "PulseVPN added to Quick Settings panel!"
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            "PulseVPN tile is already in your panel"
                        else ->
                            "Pull down Quick Settings → Edit (pencil) → add PulseVPN"
                    }
                    onResult(msg)
                }
            }.onFailure {
                onResult("Pull down Quick Settings → Edit (pencil) → add PulseVPN")
            }
        } else {
            onResult("Pull down Quick Settings → Edit (pencil) → add PulseVPN")
        }
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun updateServerFilter(filter: ServerFilter) {
        activeFilter.value = filter
    }

    fun updateRegionFilter(region: String) {
        regionFilter.value = if (regionFilter.value == region) "" else region
    }

    fun clearLogs() {
        TunnelStateHolder.clearLogs()
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
    private data class Quint<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
