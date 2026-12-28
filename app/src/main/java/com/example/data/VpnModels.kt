package com.example.data

enum class TunnelStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    STOPPING,
    ERROR,
}

enum class ProtocolMode(
    val displayName: String,
    val badge: String,
    val description: String,
    val protocols: List<String>,
) {
    AUTO_TURBO(
        displayName = "Auto Turbo",
        badge = "AUTO",
        description = "Races QUIC, OSSH, TLS & SSH in parallel for fastest throughput",
        protocols = emptyList(),
    ),
    QUIC_UDP(
        displayName = "QUIC / UDP",
        badge = "QUIC",
        description = "QUIC-OSSH over UDP — lowest latency and fastest browsing",
        protocols = listOf("QUIC-OSSH"),
    ),
    OSSH_FAST(
        displayName = "OSSH Fast",
        badge = "OSSH",
        description = "Obfuscated SSH stream — strong balance of speed & stealth",
        protocols = listOf("OSSH"),
    ),
    TLS_STEALTH(
        displayName = "TLS Stealth",
        badge = "TLS",
        description = "HTTPS port 443 wrapped tunnel for restricted networks",
        protocols = listOf("TLS-OSSH"),
    ),
    SSH_DIRECT(
        displayName = "SSH Direct",
        badge = "SSH",
        description = "Direct port 22 SSH tunnel — minimal framing overhead",
        protocols = listOf("SSH"),
    ),
    MEEK_BYPASS(
        displayName = "Meek Bypass",
        badge = "MEEK",
        description = "HTTP/HTTPS/QUIC Meek fallback when direct ports are blocked",
        protocols = listOf(
            "UNFRONTED-MEEK-HTTPS-OSSH",
            "UNFRONTED-MEEK-SESSION-TICKET-OSSH",
            "UNFRONTED-MEEK-OSSH",
            "FRONTED-MEEK-HTTPS-OSSH",
            "FRONTED-MEEK-QUIC-OSSH",
            "FRONTED-MEEK-OSSH",
        ),
    ),
}

enum class SpeedProfile(
    val displayName: String,
    val subtitle: String,
    val latencyLambda: Double,
    val defaultWorkers: Int,
) {
    MAX_THROUGHPUT(
        displayName = "Max Speed",
        subtitle = "Downloads & Uploads",
        latencyLambda = 0.85,
        defaultWorkers = 10,
    ),
    BALANCED(
        displayName = "Balanced",
        subtitle = "Daily Browsing",
        latencyLambda = 0.4,
        defaultWorkers = 8,
    ),
    LOW_LATENCY(
        displayName = "Low Ping",
        subtitle = "Gaming & Calls",
        latencyLambda = 0.1,
        defaultWorkers = 6,
    ),
}

enum class DnsProvider(
    val displayName: String,
    val primaryIp: String,
    val secondaryIp: String,
) {
    CLOUDFLARE("Cloudflare", "1.1.1.1", "1.0.0.1"),
    GOOGLE("Google", "8.8.8.8", "8.8.4.4"),
    QUAD9("Quad9", "9.9.9.9", "149.112.112.112"),
}

data class ServerNode(
    val id: String,
    val ip: String,
    val region: String,
    val sshPort: Int,
    val osshPort: Int,
    val tlsPort: Int,
    val quicPort: Int,
    val meekPort: Int,
    val shadowsocksPort: Int,
    val capabilities: List<String>,
    val sshOpen: Boolean,
    val osshOpen: Boolean,
    val tlsOpen: Boolean,
    val meekOpen: Boolean,
    val online: Boolean,
    val latencyMs: Int,
    val sshBanner: String,
    val hasUsernameBug: Boolean,
    val entryIndex: Int,
    val probed: Boolean = false,
) {
    val supportsQuic: Boolean
        get() = capabilities.any { it.contains("QUIC", ignoreCase = true) } || quicPort > 0
    val supportsTls: Boolean
        get() = capabilities.any { it == "TLS" } || tlsPort > 0
    val supportsShadowsocks: Boolean
        get() = capabilities.any { it == "SHADOWSOCKS" } || shadowsocksPort > 0
    val supportsOssh: Boolean
        get() = capabilities.any { it == "OSSH" } || osshPort > 0
    val supportsMeek: Boolean
        get() = capabilities.any { it.contains("MEEK", ignoreCase = true) } || meekPort > 0
}

data class RegionSummary(
    val code: String,
    val name: String,
    val flag: String,
    val totalCount: Int,
    val onlineCount: Int,
    val cleanOnlineCount: Int,
    val bestLatencyMs: Int,
)

enum class SplitTunnelMode(
    val displayName: String,
    val subtitle: String,
) {
    FULL_DEVICE(
        displayName = "Full Device",
        subtitle = "All apps go through VPN",
    ),
    SELECTED_GAMES_ONLY(
        displayName = "Games Only",
        subtitle = "GearUP-style: only boosted games use tunnel",
    ),
    BYPASS_SELECTED(
        displayName = "Bypass Selected",
        subtitle = "Selected games bypass tunnel for direct ping",
    ),
}

enum class LoadBalanceMode(
    val displayName: String,
    val badge: String,
    val subtitle: String,
    val tunnelCount: Int,
    val recommendedWorkers: Int,
) {
    SINGLE(
        displayName = "Single",
        badge = "1x",
        subtitle = "1 tunnel • Lowest RAM & fixed exit IP",
        tunnelCount = 1,
        recommendedWorkers = 6,
    ),
    BALANCED(
        displayName = "Smart 2x",
        badge = "2x",
        subtitle = "2 parallel tunnels • Best for Syria 4G+/Wi-Fi",
        tunnelCount = 2,
        recommendedWorkers = 12,
    ),
    SPREAD(
        displayName = "Multi 4x",
        badge = "4x",
        subtitle = "Spreads flows across up to 4 servers",
        tunnelCount = 4,
        recommendedWorkers = 14,
    ),
    TURBO_POOL(
        displayName = "Turbo 6x",
        badge = "6x",
        subtitle = "Max parallel pool with rapid failover",
        tunnelCount = 6,
        recommendedWorkers = 16,
    );

    companion object {
        fun fromPoolSize(poolSize: Int): LoadBalanceMode = when {
            poolSize <= 1 -> SINGLE
            poolSize <= 3 -> BALANCED
            poolSize <= 5 -> SPREAD
            else -> TURBO_POOL
        }
    }
}

enum class PoolHealth(val label: String) {
    OFFLINE("Offline"),
    SINGLE("Single"),
    WARMING("Warming"),
    HEALTHY("Healthy"),
    DEGRADED("Failing Over"),
}

data class AirNodeResult(
    val serverId: String,
    val ip: String,
    val region: String,
    val avgMs: Double,
    val jitterMs: Double,
    val lossCount: Int,
    val airScore: Double,
) {
    companion object {
        fun computeScore(avgMs: Double, jitterMs: Double, lossCount: Int): Double =
            avgMs + (jitterMs * 2.0) + (lossCount * 50.0)
    }
}

data class VpnSettings(
    val selectedRegion: String = "", // empty = Fastest Auto (races all clean nodes; nearby EU wins naturally)
    val pinnedServerId: String = "", // empty = pool mode
    val protocolMode: ProtocolMode = ProtocolMode.AUTO_TURBO,
    val speedProfile: SpeedProfile = SpeedProfile.BALANCED,
    val dnsProvider: DnsProvider = DnsProvider.CLOUDFLARE,
    val workerPoolSize: Int = 12, // Fast parallel connect racing past blocked/throttled routes
    val tunnelPoolSize: Int = 2, // Optimal 2x multipath for Syria ADSL/4G without upload bufferbloat
    val loadBalanceMode: LoadBalanceMode = LoadBalanceMode.BALANCED,
    val loadBalanceFailover: Boolean = true, // Retries stalled TCP flows across healthy pool tunnels
    val mtu: Int = 1320, // Syria Telecom PPPoE & Syriatel/MTN 4G safe MTU (prevents fragmentation)
    val enableDnsCache: Boolean = true,
    val gameUdpDirectRelay: Boolean = false, // OFF by default (Zero-Leak: prevents Syrian IP leak to Wild Rift/geo-blocked games)
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.FULL_DEVICE,
    val selectedGamePackages: Set<String> = emptySet(),
    val activeGameName: String = "",
    val onlyCleanEntries: Boolean = true,
    val httpProxyAssist: Boolean = true,
    val autoReconnect: Boolean = true,
    // Optional privacy shields — ALL OFF by default per user choice
    val fullProtectionEnabled: Boolean = false,
    val stealthAdBlockerEnabled: Boolean = false,
    val simShieldEnabled: Boolean = false,
) {
    val isSmartAuto: Boolean
        get() = selectedRegion.isBlank() &&
            pinnedServerId.isBlank() &&
            protocolMode == ProtocolMode.AUTO_TURBO &&
            splitTunnelMode == SplitTunnelMode.FULL_DEVICE &&
            mtu == 1320 &&
            tunnelPoolSize == 2 &&
            loadBalanceMode == LoadBalanceMode.BALANCED &&
            loadBalanceFailover &&
            enableDnsCache &&
            !gameUdpDirectRelay &&
            onlyCleanEntries &&
            autoReconnect
}

data class SpeedSample(
    val downBytesPerSec: Long,
    val upBytesPerSec: Long,
)

data class TunnelMetrics(
    val status: TunnelStatus = TunnelStatus.DISCONNECTED,
    val activeRegion: String = "",
    val activeServerIp: String = "",
    val activeServerLabel: String = "",
    val exitIp: String = "",
    val clientRegion: String = "",
    val localSocksPort: Int = 0,
    val localHttpPort: Int = 0,
    val bytesSent: Long = 0L,
    val bytesReceived: Long = 0L,
    val downBytesPerSec: Long = 0L,
    val upBytesPerSec: Long = 0L,
    val peakDownBytesPerSec: Long = 0L,
    val peakUpBytesPerSec: Long = 0L,
    val dnsCacheHits: Long = 0L,
    val activeUdpFlows: Int = 0,
    val activeTunnelCount: Int = 0,
    val targetTunnelCount: Int = 2,
    val activeTcpFlows: Int = 0,
    val peakTcpFlows: Int = 0,
    val retriedTcpFlows: Long = 0L,
    val failedTcpFlows: Long = 0L,
    val failoverCount: Int = 0,
    val poolHealth: PoolHealth = PoolHealth.OFFLINE,
    val adsBlockedCount: Long = 0L,
    val carrierLeaksBlocked: Long = 0L,
    val lastBlockedDomain: String = "",
    val cameraInUseAlert: Boolean = false,
    val activeCameraLabel: String = "",
    val screenCaptureAlert: Boolean = false,
    val connectedSinceMs: Long = 0L,
    val activeProtocolLabel: String = "",
    val errorMessage: String = "",
    val availableRegions: List<String> = emptyList(),
    val samples: List<SpeedSample> = emptyList(),
)

data class TunnelLogEntry(
    val timestampMs: Long,
    val tag: String,
    val message: String,
    val isError: Boolean = false,
)

enum class SpeedTestPhase {
    IDLE,
    PING,
    DOWNLOAD,
    UPLOAD,
    DONE,
    FAILED,
}

data class SpeedTestRecord(
    val timestampMs: Long,
    val viaVpn: Boolean,
    val regionLabel: String,
    val pingMs: Double,
    val jitterMs: Double,
    val downloadMbps: Double,
    val uploadMbps: Double,
    val exitIp: String,
    val colo: String,
)

data class SpeedTestState(
    val phase: SpeedTestPhase = SpeedTestPhase.IDLE,
    val progress: Float = 0f,
    val liveMbps: Double = 0.0,
    val pingMs: Double = 0.0,
    val jitterMs: Double = 0.0,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val exitIp: String = "",
    val colo: String = "",
    val viaVpn: Boolean = false,
    val error: String = "",
    val curvePoints: List<Float> = emptyList(),
    val history: List<SpeedTestRecord> = emptyList(),
)

data class ProbeProgress(
    val isProbing: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val onlineFound: Int = 0,
)
