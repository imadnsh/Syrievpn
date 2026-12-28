package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vpnPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "pulsevpn_settings")

class VpnSettingsRepository(private val context: Context) {

    private object Keys {
        val SELECTED_REGION = stringPreferencesKey("selected_region")
        val PINNED_SERVER_ID = stringPreferencesKey("pinned_server_id")
        val PROTOCOL_MODE = stringPreferencesKey("protocol_mode")
        val SPEED_PROFILE = stringPreferencesKey("speed_profile")
        val DNS_PROVIDER = stringPreferencesKey("dns_provider")
        val WORKER_POOL_SIZE = intPreferencesKey("worker_pool_size")
        val TUNNEL_POOL_SIZE = intPreferencesKey("tunnel_pool_size")
        val LOAD_BALANCE_MODE = stringPreferencesKey("load_balance_mode")
        val LOAD_BALANCE_FAILOVER = booleanPreferencesKey("load_balance_failover")
        val MTU = intPreferencesKey("mtu")
        val ENABLE_DNS_CACHE = booleanPreferencesKey("enable_dns_cache")
        val GAME_UDP_DIRECT_RELAY = booleanPreferencesKey("game_udp_direct_relay")
        val SPLIT_TUNNEL_MODE = stringPreferencesKey("split_tunnel_mode")
        val SELECTED_GAME_PACKAGES = stringSetPreferencesKey("selected_game_packages")
        val ACTIVE_GAME_NAME = stringPreferencesKey("active_game_name")
        val ONLY_CLEAN_ENTRIES = booleanPreferencesKey("only_clean_entries")
        val HTTP_PROXY_ASSIST = booleanPreferencesKey("http_proxy_assist")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val FULL_PROTECTION_ENABLED = booleanPreferencesKey("full_protection_enabled")
        val STEALTH_AD_BLOCKER_ENABLED = booleanPreferencesKey("stealth_ad_blocker_enabled")
        val SIM_SHIELD_ENABLED = booleanPreferencesKey("sim_shield_enabled")
    }

    val settingsFlow: Flow<VpnSettings> = context.vpnPrefsDataStore.data.map { prefs ->
        val proto = prefs[Keys.PROTOCOL_MODE]?.let { name ->
            runCatching { ProtocolMode.valueOf(name) }.getOrNull()
        } ?: ProtocolMode.AUTO_TURBO

        val profile = prefs[Keys.SPEED_PROFILE]?.let { name ->
            runCatching { SpeedProfile.valueOf(name) }.getOrNull()
        } ?: SpeedProfile.BALANCED

        val dns = prefs[Keys.DNS_PROVIDER]?.let { name ->
            runCatching { DnsProvider.valueOf(name) }.getOrNull()
        } ?: DnsProvider.CLOUDFLARE

        val splitMode = prefs[Keys.SPLIT_TUNNEL_MODE]?.let { name ->
            runCatching { SplitTunnelMode.valueOf(name) }.getOrNull()
        } ?: SplitTunnelMode.FULL_DEVICE

        val defaultPool = when (profile) {
            SpeedProfile.MAX_THROUGHPUT -> 4
            SpeedProfile.BALANCED -> 2
            SpeedProfile.LOW_LATENCY -> 1
        }
        val poolSize = (prefs[Keys.TUNNEL_POOL_SIZE] ?: defaultPool).coerceIn(1, 8)
        val lbMode = prefs[Keys.LOAD_BALANCE_MODE]?.let { name ->
            runCatching { LoadBalanceMode.valueOf(name) }.getOrNull()
        } ?: LoadBalanceMode.fromPoolSize(poolSize)

        VpnSettings(
            selectedRegion = prefs[Keys.SELECTED_REGION] ?: "",
            pinnedServerId = prefs[Keys.PINNED_SERVER_ID] ?: "",
            protocolMode = proto,
            speedProfile = profile,
            dnsProvider = dns,
            workerPoolSize = (prefs[Keys.WORKER_POOL_SIZE] ?: 10).coerceIn(4, 16),
            tunnelPoolSize = poolSize,
            loadBalanceMode = lbMode,
            loadBalanceFailover = prefs[Keys.LOAD_BALANCE_FAILOVER] ?: true,
            mtu = (prefs[Keys.MTU] ?: 1320).coerceIn(1280, 1500),
            enableDnsCache = prefs[Keys.ENABLE_DNS_CACHE] ?: true,
            gameUdpDirectRelay = prefs[Keys.GAME_UDP_DIRECT_RELAY] ?: false,
            splitTunnelMode = splitMode,
            selectedGamePackages = prefs[Keys.SELECTED_GAME_PACKAGES] ?: emptySet(),
            activeGameName = prefs[Keys.ACTIVE_GAME_NAME] ?: "",
            onlyCleanEntries = prefs[Keys.ONLY_CLEAN_ENTRIES] ?: true,
            httpProxyAssist = prefs[Keys.HTTP_PROXY_ASSIST] ?: true,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            fullProtectionEnabled = prefs[Keys.FULL_PROTECTION_ENABLED] ?: false,
            stealthAdBlockerEnabled = prefs[Keys.STEALTH_AD_BLOCKER_ENABLED] ?: false,
            simShieldEnabled = prefs[Keys.SIM_SHIELD_ENABLED] ?: false,
        )
    }

    suspend fun currentSettings(): VpnSettings = settingsFlow.first()

    suspend fun setSelectedRegion(code: String) {
        context.vpnPrefsDataStore.edit { prefs ->
            prefs[Keys.SELECTED_REGION] = code
            prefs[Keys.PINNED_SERVER_ID] = ""
        }
    }

    suspend fun setPinnedServer(serverId: String, region: String) {
        context.vpnPrefsDataStore.edit { prefs ->
            prefs[Keys.PINNED_SERVER_ID] = serverId
            prefs[Keys.SELECTED_REGION] = region
        }
    }

    suspend fun setProtocolMode(mode: ProtocolMode) {
        context.vpnPrefsDataStore.edit { it[Keys.PROTOCOL_MODE] = mode.name }
    }

    suspend fun setSpeedProfile(profile: SpeedProfile) {
        context.vpnPrefsDataStore.edit {
            val pool = when (profile) {
                SpeedProfile.MAX_THROUGHPUT -> 4
                SpeedProfile.BALANCED -> 2
                SpeedProfile.LOW_LATENCY -> 1
            }
            it[Keys.SPEED_PROFILE] = profile.name
            it[Keys.WORKER_POOL_SIZE] = profile.defaultWorkers
            it[Keys.TUNNEL_POOL_SIZE] = pool
            it[Keys.LOAD_BALANCE_MODE] = LoadBalanceMode.fromPoolSize(pool).name
        }
    }

    suspend fun setDnsProvider(provider: DnsProvider) {
        context.vpnPrefsDataStore.edit { it[Keys.DNS_PROVIDER] = provider.name }
    }

    suspend fun setWorkerPoolSize(size: Int) {
        context.vpnPrefsDataStore.edit { it[Keys.WORKER_POOL_SIZE] = size.coerceIn(4, 16) }
    }

    suspend fun setTunnelPoolSize(size: Int) {
        val clamped = size.coerceIn(1, 8)
        context.vpnPrefsDataStore.edit {
            it[Keys.TUNNEL_POOL_SIZE] = clamped
            it[Keys.LOAD_BALANCE_MODE] = LoadBalanceMode.fromPoolSize(clamped).name
        }
    }

    suspend fun setLoadBalanceMode(mode: LoadBalanceMode) {
        context.vpnPrefsDataStore.edit {
            it[Keys.LOAD_BALANCE_MODE] = mode.name
            it[Keys.TUNNEL_POOL_SIZE] = mode.tunnelCount
            it[Keys.WORKER_POOL_SIZE] = mode.recommendedWorkers
        }
    }

    suspend fun setLoadBalanceFailover(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.LOAD_BALANCE_FAILOVER] = enabled }
    }

    suspend fun setMtu(mtu: Int) {
        context.vpnPrefsDataStore.edit { it[Keys.MTU] = mtu.coerceIn(1280, 1500) }
    }

    suspend fun setEnableDnsCache(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.ENABLE_DNS_CACHE] = enabled }
    }

    suspend fun setGameUdpDirectRelay(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.GAME_UDP_DIRECT_RELAY] = enabled }
    }

    suspend fun setSplitTunnelMode(mode: SplitTunnelMode) {
        context.vpnPrefsDataStore.edit { it[Keys.SPLIT_TUNNEL_MODE] = mode.name }
    }

    suspend fun toggleGamePackage(packageName: String) {
        context.vpnPrefsDataStore.edit { prefs ->
            val current = prefs[Keys.SELECTED_GAME_PACKAGES] ?: emptySet()
            prefs[Keys.SELECTED_GAME_PACKAGES] = if (packageName in current) current - packageName else current + packageName
        }
    }

    suspend fun applyGameBoostPreset(game: GameProfile, bestServerId: String?, bestRegion: String) {
        context.vpnPrefsDataStore.edit { prefs ->
            // AUTO_TURBO races valid Psiphon protocols without failing on unsupported names.
            // SINGLE (1x tunnel) guarantees Login + Lobby + Gateway share ONE identical EU exit IP
            // (prevents Riot Wild Rift Error 100013 caused by mid-session IP switching).
            prefs[Keys.PROTOCOL_MODE] = ProtocolMode.AUTO_TURBO.name
            prefs[Keys.SPEED_PROFILE] = SpeedProfile.LOW_LATENCY.name
            prefs[Keys.WORKER_POOL_SIZE] = 10
            prefs[Keys.TUNNEL_POOL_SIZE] = 1
            prefs[Keys.LOAD_BALANCE_MODE] = LoadBalanceMode.SINGLE.name
            prefs[Keys.MTU] = game.recommendedMtu.coerceIn(1320, 1500)
            prefs[Keys.ENABLE_DNS_CACHE] = true
            // Disable direct UDP bypass for geo-blocked games (especially Wild Rift) so real
            // Syrian IP is NEVER leaked to game matchmaking/gateway servers.
            prefs[Keys.GAME_UDP_DIRECT_RELAY] = false
            prefs[Keys.ACTIVE_GAME_NAME] = game.name
            prefs[Keys.SELECTED_REGION] = bestRegion
            prefs[Keys.PINNED_SERVER_ID] = bestServerId ?: ""
            // Keep FULL_DEVICE split tunnel so all apps (and Google Play auth) stay protected inside the VPN.
            prefs[Keys.SPLIT_TUNNEL_MODE] = SplitTunnelMode.FULL_DEVICE.name
            if (game.installedPackage != null) {
                val current = prefs[Keys.SELECTED_GAME_PACKAGES] ?: emptySet()
                prefs[Keys.SELECTED_GAME_PACKAGES] = current + game.installedPackage
            }
        }
    }

    suspend fun clearActiveGame() {
        context.vpnPrefsDataStore.edit { it[Keys.ACTIVE_GAME_NAME] = "" }
    }

    suspend fun setOnlyCleanEntries(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.ONLY_CLEAN_ENTRIES] = enabled }
    }

    suspend fun setHttpProxyAssist(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.HTTP_PROXY_ASSIST] = enabled }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun setFullProtectionEnabled(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.FULL_PROTECTION_ENABLED] = enabled }
    }

    suspend fun setStealthAdBlockerEnabled(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.STEALTH_AD_BLOCKER_ENABLED] = enabled }
    }

    suspend fun setSimShieldEnabled(enabled: Boolean) {
        context.vpnPrefsDataStore.edit { it[Keys.SIM_SHIELD_ENABLED] = enabled }
    }

    /**
     * One-tap Syria Low-Jitter & Speed Smart Auto preset:
     * - Prioritizes Syria-nearest EU hubs (IT/RS/RO/AT/DE/NL) over distant UK/US
     * - Direct protocols only (QUIC-OSSH / OSSH / TLS-OSSH / SSH) + DisableCompression
     * - 2x multipath pool + 10x workers + MTU 1320 (prevents 4G fragmentation & uplink bloat)
     */
    suspend fun applySyriaSmartAuto() {
        context.vpnPrefsDataStore.edit { prefs ->
            prefs[Keys.SELECTED_REGION] = ""
            prefs[Keys.PINNED_SERVER_ID] = ""
            prefs[Keys.PROTOCOL_MODE] = ProtocolMode.AUTO_TURBO.name
            prefs[Keys.SPEED_PROFILE] = SpeedProfile.BALANCED.name
            prefs[Keys.DNS_PROVIDER] = DnsProvider.CLOUDFLARE.name
            prefs[Keys.WORKER_POOL_SIZE] = 10
            prefs[Keys.TUNNEL_POOL_SIZE] = 2
            prefs[Keys.LOAD_BALANCE_MODE] = LoadBalanceMode.BALANCED.name
            prefs[Keys.LOAD_BALANCE_FAILOVER] = true
            prefs[Keys.MTU] = 1320
            prefs[Keys.ENABLE_DNS_CACHE] = true
            prefs[Keys.GAME_UDP_DIRECT_RELAY] = false
            prefs[Keys.ACTIVE_GAME_NAME] = ""
            prefs[Keys.SPLIT_TUNNEL_MODE] = SplitTunnelMode.FULL_DEVICE.name
            prefs[Keys.ONLY_CLEAN_ENTRIES] = true
            prefs[Keys.HTTP_PROXY_ASSIST] = true
            prefs[Keys.AUTO_RECONNECT] = true
        }
    }
}
