package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import ca.psiphon.PsiphonTunnel
import com.example.MainActivity
import com.example.PulseVpnApp
import com.example.R
import com.example.data.PsiphonConstants
import com.example.data.TunnelStatus
import com.example.data.VpnSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class PulseVpnService : VpnService(), PsiphonTunnel.HostService {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val tunSetupMutex = Mutex()
    private val isRunning = AtomicBoolean(false)
    private var psiphonTunnel: PsiphonTunnel? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var bridge: TunToSocksBridge? = null
    private var bandwidthSamplerJob: Job? = null

    @Volatile
    private var activeSettings: VpnSettings = VpnSettings()

    @Volatile
    private var activeConfigJson: String = "{}"

    @Volatile
    private var socksPort: Int = 0

    @Volatile
    private var httpPort: Int = 0

    @Volatile
    private var lastNotificationUpdateMs: Long = 0L

    @Volatile
    private var lastAutoReconnectMs: Long = 0L

    @Volatile
    private var lastLoggedTunnelCount: Int = -1

    companion object {
        const val ACTION_CONNECT = "com.example.vpn.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.example.vpn.ACTION_DISCONNECT"
        const val ACTION_RECONNECT = "com.example.vpn.ACTION_RECONNECT"
        const val ACTION_RESTART = "com.example.vpn.ACTION_RESTART"
        private const val NOTIFICATION_CHANNEL_ID = "pulsevpn_tunnel_channel"
        private const val NOTIFICATION_ID = 7001

        // Exact protocol names accepted by psiphon-tunnel-core TunnelProtocols.Validate
        val VALID_TUNNEL_PROTOCOLS = setOf(
            "SSH",
            "OSSH",
            "TLS-OSSH",
            "QUIC-OSSH",
            "DTLS-OSSH",
            "SHADOWSOCKS-OSSH",
            "UNFRONTED-MEEK-OSSH",
            "UNFRONTED-MEEK-HTTPS-OSSH",
            "UNFRONTED-MEEK-SESSION-TICKET-OSSH",
            "FRONTED-MEEK-OSSH",
            "FRONTED-MEEK-HTTP-OSSH",
            "FRONTED-MEEK-HTTPS-OSSH",
            "FRONTED-MEEK-QUIC-OSSH",
            "CONJURE-OSSH",
            "TAPDANCE-OSSH",
        )

        fun startConnect(context: Context) {
            val intent = Intent(context, PulseVpnService::class.java).apply {
                action = ACTION_CONNECT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun sendDisconnect(context: Context) {
            val intent = Intent(context, PulseVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                runCatching { context.stopService(Intent(context, PulseVpnService::class.java)) }
                TunnelStateHolder.setStatus(TunnelStatus.DISCONNECTED)
            }
        }

        fun sendReconnect(context: Context) {
            val intent = Intent(context, PulseVpnService::class.java).apply {
                action = ACTION_RECONNECT
            }
            context.startService(intent)
        }

        fun sendRestart(context: Context) {
            val intent = Intent(context, PulseVpnService::class.java).apply {
                action = ACTION_RESTART
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                stopTunnelAndSelf()
                return START_NOT_STICKY
            }
            ACTION_RECONNECT -> {
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        if (isRunning.get()) {
                            runCatching { psiphonTunnel?.reconnectPsiphon() }
                        }
                    }
                }
                return START_STICKY
            }
            ACTION_RESTART -> {
                startForegroundSafe(getString(R.string.vpn_status_reconnecting), "Applying updated VPN settings...")
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        if (isRunning.get()) {
                            TunnelStateHolder.setStatus(TunnelStatus.RECONNECTING)
                            TunnelStateHolder.addLog("VPN", "Restarting tunnel with updated settings...")
                            stopTunnelInternal(updateStatusToDisconnected = false)
                            delay(150L)
                        }
                        startTunnelLocked()
                    }
                }
                return START_STICKY
            }
            ACTION_CONNECT, null -> {
                startForegroundSafe(getString(R.string.vpn_status_connecting), "Racing fastest server nodes...")
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        if (!isRunning.get()) {
                            startTunnelLocked()
                        }
                    }
                }
                return START_STICKY
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        TunnelStateHolder.addLog("VPN", "VPN permission revoked by system", isError = true)
        stopTunnelAndSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        isRunning.set(false)
        bandwidthSamplerJob?.cancel()
        bandwidthSamplerJob = null
        cleanupResources()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startTunnelLocked() {
        try {
            isRunning.set(true)
            TunnelStateHolder.setStatus(TunnelStatus.CONNECTING)
            val app = application as PulseVpnApp
            val settings = app.container.settingsRepository.currentSettings()
            activeSettings = settings

            val pinned = app.container.serverRepository.servers.value.firstOrNull { it.id == settings.pinnedServerId }
            val label = if (pinned != null) {
                "${PsiphonConstants.regionName(pinned.region)} #${pinned.entryIndex + 1}"
            } else if (settings.selectedRegion.isNotBlank()) {
                PsiphonConstants.regionName(settings.selectedRegion)
            } else {
                "Fastest server"
            }

            TunnelStateHolder.updateServerInfo(
                activeRegion = settings.selectedRegion.ifBlank { "AUTO" },
                activeServerLabel = label,
                protocolLabel = settings.protocolMode.badge,
            )

            val payload = app.container.serverRepository.buildEncodedServerPayload(settings)
            val serverCount = payload.lineSequence().count { it.isNotBlank() }
            if (serverCount == 0) {
                throw IllegalStateException("No embedded servers available for the selected filter.")
            }

            val poolConfig = LoadBalancePolicy.computePsiphonPoolConfig(settings)
            lastLoggedTunnelCount = -1
            lastAutoReconnectMs = 0L
            TunnelStateHolder.configureLoadBalanceTarget(poolConfig.tunnelPoolSize)

            activeConfigJson = buildPsiphonConfig(settings, poolConfig)
            TunnelStateHolder.addLog(
                "CORE",
                "Starting LoadBalance pool=$serverCount mode=${settings.loadBalanceMode.displayName} tunnels=${poolConfig.tunnelPoolSize}x workers=${poolConfig.workerPoolSize}/${poolConfig.workerPoolMaxSize} retries=${poolConfig.maxConnectRetries} mtu=${settings.mtu}",
            )

            val tunnel = PsiphonTunnel.newPsiphonTunnel(this)
            psiphonTunnel = tunnel
            tunnel.setVpnMode(true)
            tunnel.startTunneling(payload)
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to start tunnel core"
            TunnelStateHolder.addLog("ERROR", msg, isError = true)
            stopTunnelInternal(updateStatusToDisconnected = false)
            TunnelStateHolder.setStatus(TunnelStatus.ERROR, msg)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildPsiphonConfig(
        settings: VpnSettings,
        poolConfig: LoadBalancePolicy.PsiphonPoolConfig = LoadBalancePolicy.computePsiphonPoolConfig(settings),
    ): String {
        val dataDir = File(filesDir, "psiphon_core").apply { mkdirs() }
        val json = JSONObject().apply {
            put("ClientVersion", PsiphonConstants.CLIENT_VERSION)
            put("PropagationChannelId", PsiphonConstants.PROPAGATION_CHANNEL_ID)
            put("SponsorId", PsiphonConstants.SPONSOR_ID)
            put("ServerEntrySignaturePublicKey", PsiphonConstants.SERVER_ENTRY_SIGNATURE_PUBLIC_KEY)
            put("ExchangeObfuscationKey", PsiphonConstants.SERVER_ENTRY_EXCHANGE_OBFUSCATION_KEY)
            put("DataRootDirectory", dataDir.absolutePath)
            put("EmitDiagnosticNotices", true)
            put("EmitDiagnosticNetworkParameters", true)
            put("EmitBytesTransferred", true)
            put("EmitServerAlerts", true)
            put("EstablishTunnelTimeoutSeconds", 60)
            put("EstablishTunnelPausePeriodSeconds", if (settings.autoReconnect) 1 else 5)
            put("TunnelPoolSize", poolConfig.tunnelPoolSize)
            put("ConnectionWorkerPoolSize", poolConfig.workerPoolSize)
            put("ConnectionWorkerPoolMaxSize", poolConfig.workerPoolMaxSize)
            put("StaggerConnectionWorkersMilliseconds", poolConfig.staggerMs)
            put("EstablishTunnelServerAffinityGracePeriodMilliseconds", poolConfig.serverAffinityGraceMs)
            put(
                "InitialLimitTunnelProtocolsCandidateCount",
                if (settings.protocolMode == com.example.data.ProtocolMode.AUTO_TURBO) 4 else poolConfig.workerPoolSize,
            )
            put("NetworkLatencyMultiplierLambda", settings.speedProfile.latencyLambda)
            put("DisablePeriodicSshKeepAlive", false)
            put("DisableCompression", true)
            put("TunnelWholeDevice", 0)
            put("UseIndistinguishableTLS", true)
            put("LocalSocksProxyPort", 0)
            put("LocalHttpProxyPort", 0)
            put(
                "DNSResolverAlternateServers",
                JSONArray().apply {
                    put(settings.dnsProvider.primaryIp)
                    put(settings.dnsProvider.secondaryIp)
                    put("1.1.1.1")
                    put("8.8.8.8")
                    put("9.9.9.9")
                },
            )
            if (settings.selectedRegion.isNotBlank() && settings.pinnedServerId.isBlank()) {
                put("EgressRegion", settings.selectedRegion)
            } else {
                put("EgressRegion", "")
            }
            val requestedProtocols = if (settings.protocolMode == com.example.data.ProtocolMode.AUTO_TURBO) {
                listOf("QUIC-OSSH", "OSSH", "TLS-OSSH", "SSH")
            } else {
                settings.protocolMode.protocols
            }
            val validRequested = requestedProtocols.filter { it in VALID_TUNNEL_PROTOCOLS }
            if (validRequested.isNotEmpty()) {
                put("LimitTunnelProtocols", JSONArray(validRequested))
            }
        }
        return json.toString()
    }

    private suspend fun establishVpnInterfaceIfReady() {
        tunSetupMutex.withLock {
            if (!isRunning.get() || tunInterface != null) return
            // If HTTP proxy assist is active without DNS shields, allow up to 250ms for onListeningHttpProxyPort
            val wantsHttpProxy = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                activeSettings.httpProxyAssist &&
                !activeSettings.stealthAdBlockerEnabled &&
                !activeSettings.simShieldEnabled
            var waited = 0
            while ((socksPort <= 0 || (wantsHttpProxy && httpPort <= 0)) && waited < 250 && isRunning.get()) {
                delay(50L)
                waited += 50
            }

            val currentSocks = socksPort
            if (currentSocks <= 0 || tunInterface != null || !isRunning.get()) return
            try {
                val effectiveMtu = activeSettings.mtu.coerceIn(1280, 1500)
                val builder = Builder()
                    .setSession("PulseVPN")
                    .setMtu(effectiveMtu)
                    .addAddress("10.10.10.2", 32)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer(activeSettings.dnsProvider.primaryIp)
                    .addDnsServer(activeSettings.dnsProvider.secondaryIp)
                    .setBlocking(true)

                // Capture IPv6 into TUN (where TunToSocksBridge drops it) to prevent dual-stack
                // 4G+/Wi-Fi IPv6 leaks — forces apps to fall back cleanly to tunneled IPv4.
                runCatching {
                    builder.addAddress("fd00:10:10::2", 128)
                    builder.addRoute("::", 0)
                }

                if (wantsHttpProxy && httpPort > 0) {
                    builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", httpPort))
                    TunnelStateHolder.addLog("TURBO", "HTTP proxy turbo assist enabled on 127.0.0.1:$httpPort")
                } else if (activeSettings.httpProxyAssist && (activeSettings.stealthAdBlockerEnabled || activeSettings.simShieldEnabled)) {
                    TunnelStateHolder.addLog("SHIELD", "Bypassed HTTP proxy assist so browser DNS runs through AdBlocker/SIM Shield")
                }

            // Per-App Split Tunneling (forced to FULL_DEVICE while Full Protection or SIM Shield is ON)
            val strictZeroLeak = activeSettings.fullProtectionEnabled || activeSettings.simShieldEnabled
            val effectiveSplitMode = if (strictZeroLeak) {
                com.example.data.SplitTunnelMode.FULL_DEVICE
            } else {
                activeSettings.splitTunnelMode
            }
            if (strictZeroLeak && activeSettings.splitTunnelMode != com.example.data.SplitTunnelMode.FULL_DEVICE) {
                TunnelStateHolder.addLog("SHIELD", "Privacy shield forced FULL_DEVICE tunnel (zero app bypass)")
            }
            when (effectiveSplitMode) {
                com.example.data.SplitTunnelMode.SELECTED_GAMES_ONLY -> {
                    val allowed = activeSettings.selectedGamePackages
                    var added = 0
                    allowed.forEach { pkg ->
                        runCatching {
                            builder.addAllowedApplication(pkg)
                            added++
                        }
                    }
                    if (added > 0) {
                        TunnelStateHolder.addLog("GAME", "Game-Only mode active for $added app(s) — zero background lag!")
                    } else {
                        TunnelStateHolder.addLog("GAME", "No installed game packages selected; falling back to full-device VPN")
                    }
                }
                com.example.data.SplitTunnelMode.BYPASS_SELECTED -> {
                    val bypassed = activeSettings.selectedGamePackages
                    var skipped = 0
                    bypassed.forEach { pkg ->
                        runCatching {
                            builder.addDisallowedApplication(pkg)
                            skipped++
                        }
                    }
                    if (skipped > 0) {
                        TunnelStateHolder.addLog("GAME", "Bypassed $skipped game(s) directly to ISP for lowest native ping")
                    }
                }
                com.example.data.SplitTunnelMode.FULL_DEVICE -> Unit
            }

                val pfd = builder.establish()
                    ?: throw IllegalStateException("VpnService.Builder.establish() returned null")
                tunInterface = pfd

                val poolConfig = LoadBalancePolicy.computePsiphonPoolConfig(activeSettings)
                val effectiveGameUdp = if (strictZeroLeak) false else activeSettings.gameUdpDirectRelay
                val packetBridge = TunToSocksBridge(
                    tunFd = pfd,
                    socksHost = "127.0.0.1",
                    socksPort = currentSocks,
                    dnsFallbackIp = activeSettings.dnsProvider.primaryIp,
                    mtu = effectiveMtu,
                    enableDnsCache = activeSettings.enableDnsCache,
                    gameUdpDirectRelay = effectiveGameUdp,
                    stealthAdBlockerEnabled = activeSettings.stealthAdBlockerEnabled,
                    simShieldEnabled = activeSettings.simShieldEnabled,
                    maxConnectRetries = poolConfig.maxConnectRetries,
                    protectUdpSocket = { sock -> protect(sock) },
                    onTcpFlowRetry = { TunnelStateHolder.recordTcpFlowRetry() },
                    onTcpFlowSuccess = { TunnelStateHolder.recordTcpFlowSuccess() },
                    onTcpFlowFailure = {
                        val streak = TunnelStateHolder.recordTcpFlowFailure()
                        maybeTriggerPoolFailover(streak)
                    },
                )
                bridge = packetBridge
                packetBridge.start()
                TunnelStateHolder.addLog(
                    "TUN",
                    "TUN active (${poolConfig.tunnelPoolSize}x pool, adBlock=${activeSettings.stealthAdBlockerEnabled}, simShield=${activeSettings.simShieldEnabled}, strictLock=$strictZeroLeak, MTU=$effectiveMtu) -> SOCKS5 :$currentSocks",
                )
            } catch (e: Exception) {
                TunnelStateHolder.addLog("TUN", "TUN setup error: ${e.message}", isError = true)
            }
        }
    }

    private fun stopTunnelAndSelf() {
        TunnelStateHolder.setStatus(TunnelStatus.STOPPING)
        serviceScope.launch {
            lifecycleMutex.withLock {
                stopTunnelInternal(updateStatusToDisconnected = true)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopTunnelInternal(updateStatusToDisconnected: Boolean) {
        isRunning.set(false)
        bandwidthSamplerJob?.cancel()
        bandwidthSamplerJob = null
        cleanupResources()
        if (updateStatusToDisconnected) {
            TunnelStateHolder.setStatus(TunnelStatus.DISCONNECTED)
            TunnelStateHolder.addLog("VPN", "Disconnected cleanly")
        }
    }

    private fun cleanupResources() {
        runCatching { bridge?.stop() }
        bridge = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        runCatching { psiphonTunnel?.stop() }
        psiphonTunnel = null
        socksPort = 0
        httpPort = 0
    }

    private fun startBandwidthSampler() {
        bandwidthSamplerJob?.cancel()
        bandwidthSamplerJob = serviceScope.launch {
            while (isActive && isRunning.get()) {
                delay(1000L)
                if (!isRunning.get()) break
                TunnelStateHolder.sampleBandwidthWindow()
                refreshBandwidthNotification(force = false)
            }
        }
    }

    private fun refreshBandwidthNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < 1500L) return
        val m = TunnelStateHolder.metrics.value
        if (m.status != TunnelStatus.CONNECTED) return
        lastNotificationUpdateMs = now
        val region = m.activeRegion.ifBlank { "AUTO" }
        val downStr = formatRate(m.downBytesPerSec)
        val upStr = formatRate(m.upBytesPerSec)
        val poolLabel = if (m.activeTunnelCount > 0) " • ${m.activeTunnelCount}/${m.targetTunnelCount}T" else ""
        updateNotification(
            title = "PulseVPN • ${PsiphonConstants.regionFlag(region)} ${PsiphonConstants.regionName(region)}",
            text = "↓ $downStr  •  ↑ $upStr$poolLabel",
        )
    }

    // ── PsiphonTunnel.HostService Callbacks ────────────────────────────────────

    override fun getContext(): Context = applicationContext

    override fun getPsiphonConfig(): String = activeConfigJson

    override fun loadLibrary(library: String) {
        System.loadLibrary(library)
    }

    override fun bindToDevice(fileDescriptor: Long) {
        if (!protect(fileDescriptor.toInt())) {
            throw PsiphonTunnel.Exception("VpnService.protect($fileDescriptor) failed")
        }
    }

    override fun onDiagnosticMessage(message: String) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return
        if (
            trimmed.contains("ConnectedServer", ignoreCase = true) ||
            trimmed.contains("Tunnels", ignoreCase = true) ||
            trimmed.contains("protocol", ignoreCase = true) ||
            trimmed.contains("region", ignoreCase = true) ||
            trimmed.contains("error", ignoreCase = true) ||
            trimmed.contains("failed", ignoreCase = true)
        ) {
            TunnelStateHolder.addLog(
                tag = "CORE",
                message = trimmed.take(180),
                isError = trimmed.contains("error", ignoreCase = true),
            )
        }
        // Parse live established tunnel count from Go core Tunnels notices
        LoadBalancePolicy.parseActiveTunnelCount(trimmed)?.let { count ->
            TunnelStateHolder.updateActiveTunnelCount(count)
            if (count != lastLoggedTunnelCount) {
                lastLoggedTunnelCount = count
                val target = activeSettings.tunnelPoolSize
                TunnelStateHolder.addLog("LB", "Active tunnel pool: $count/$target established")
            }
        }
        // Extract selected protocol if present in Go notice
        if (trimmed.contains("TUNNEL_PROTOCOL", ignoreCase = true) || trimmed.contains("SSH") || trimmed.contains("QUIC")) {
            val detected = when {
                trimmed.contains("QUIC-OSSH") || trimmed.contains("QUIC") -> "QUIC-OSSH"
                trimmed.contains("OSSH") -> "OSSH"
                trimmed.contains("TLS-OSSH") || trimmed.contains("TLS") -> "TLS-OSSH"
                trimmed.contains("MEEK") -> "MEEK"
                trimmed.contains("SSH") -> "SSH"
                else -> null
            }
            if (detected != null) {
                TunnelStateHolder.updateServerInfo(protocolLabel = detected)
            }
        }
    }

    private fun maybeTriggerPoolFailover(consecutiveFailures: Int) {
        if (!isRunning.get()) return
        val now = System.currentTimeMillis()
        val elapsed = if (lastAutoReconnectMs == 0L) Long.MAX_VALUE else now - lastAutoReconnectMs
        if (LoadBalancePolicy.shouldTriggerPoolReconnect(activeSettings.loadBalanceFailover, consecutiveFailures, elapsed)) {
            lastAutoReconnectMs = now
            TunnelStateHolder.recordFailoverEvent()
            TunnelStateHolder.addLog("LB", "Pool degraded ($consecutiveFailures failed flows) — rotating tunnels...")
            serviceScope.launch {
                runCatching { psiphonTunnel?.reconnectPsiphon() }
            }
        }
    }

    override fun onListeningSocksProxyPort(port: Int) {
        socksPort = port
        TunnelStateHolder.updateProxyPorts(socksPort = port)
        TunnelStateHolder.addLog("PROXY", "SOCKS5 listening on 127.0.0.1:$port")
        bridge?.updateSocksPort(port)
        if (TunnelStateHolder.metrics.value.status == TunnelStatus.CONNECTED && tunInterface == null) {
            serviceScope.launch { establishVpnInterfaceIfReady() }
        }
    }

    override fun onListeningHttpProxyPort(port: Int) {
        httpPort = port
        TunnelStateHolder.updateProxyPorts(httpPort = port)
        TunnelStateHolder.addLog("PROXY", "HTTP proxy listening on 127.0.0.1:$port")
    }

    override fun onConnecting() {
        val current = TunnelStateHolder.metrics.value.status
        val next = if (current == TunnelStatus.CONNECTED || current == TunnelStatus.RECONNECTING) {
            TunnelStatus.RECONNECTING
        } else {
            TunnelStatus.CONNECTING
        }
        if (next == TunnelStatus.RECONNECTING && current == TunnelStatus.CONNECTED) {
            TunnelStateHolder.recordFailoverEvent()
        }
        TunnelStateHolder.setStatus(next)
        updateNotification(
            title = getString(if (next == TunnelStatus.RECONNECTING) R.string.vpn_status_reconnecting else R.string.vpn_status_connecting),
            text = "Negotiating ${activeSettings.tunnelPoolSize}x tunnel pool...",
        )
    }

    override fun onConnected() {
        TunnelStateHolder.setStatus(TunnelStatus.CONNECTED)
        val region = TunnelStateHolder.metrics.value.activeRegion.ifBlank { "AUTO" }
        TunnelStateHolder.addLog("VPN", "Connected! Tunnel active ($region)")
        serviceScope.launch { establishVpnInterfaceIfReady() }
        startBandwidthSampler()
        updateNotification(
            title = "PulseVPN • Connected (${PsiphonConstants.regionName(region)})",
            text = "Protected • Ready for high-speed browsing",
        )
    }

    override fun onConnectedServerRegion(region: String) {
        val current = TunnelStateHolder.metrics.value
        val displayLabel = if (activeSettings.pinnedServerId.isNotBlank() && current.activeServerLabel.contains("#")) {
            current.activeServerLabel
        } else {
            val regionName = PsiphonConstants.regionName(region)
            if (activeSettings.tunnelPoolSize > 1) {
                "Auto • $regionName (${activeSettings.tunnelPoolSize}x)"
            } else {
                "Auto • $regionName"
            }
        }
        TunnelStateHolder.updateServerInfo(activeRegion = region, activeServerLabel = displayLabel)
        TunnelStateHolder.addLog("REGION", "Connected server region: $displayLabel")
    }

    override fun onAvailableEgressRegions(regions: MutableList<String>) {
        TunnelStateHolder.updateServerInfo(availableRegions = regions.toList())
    }

    override fun onClientRegion(region: String) {
        TunnelStateHolder.updateServerInfo(clientRegion = region)
    }

    override fun onClientAddress(clientAddress: String) {
        TunnelStateHolder.updateServerInfo(exitIp = clientAddress)
    }

    override fun onBytesTransferred(sent: Long, received: Long) {
        TunnelStateHolder.recordBytesTransferred(sent, received)
        refreshBandwidthNotification(force = false)
    }

    override fun onStartedWaitingForNetworkConnectivity() {
        TunnelStateHolder.addLog("NET", "Waiting for network connectivity...")
        updateNotification("PulseVPN • Waiting for network", "Will resume automatically")
    }

    override fun onStoppedWaitingForNetworkConnectivity() {
        TunnelStateHolder.addLog("NET", "Network restored — resuming tunnel")
    }

    override fun onExiting() {
        TunnelStateHolder.addLog("CORE", "Tunnel core exited")
        serviceScope.launch {
            lifecycleMutex.withLock {
                if (isRunning.get()) {
                    stopTunnelInternal(updateStatusToDisconnected = true)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    // ── Notification Helpers ───────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.vpn_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_notification_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PulseVpnService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_lock_closed)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.vpn_action_disconnect), disconnectIntent)
            .build()
    }

    private fun startForegroundSafe(title: String, text: String) {
        val notification = buildNotification(title, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun formatRate(bytesPerSec: Long): String {
        val mbps = (bytesPerSec * 8.0) / 1_000_000.0
        return when {
            mbps >= 1.0 -> String.format(Locale.US, "%.1f Mbps", mbps)
            bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }
}
