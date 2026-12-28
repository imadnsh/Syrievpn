package com.example.vpn

import com.example.data.LoadBalanceMode
import com.example.data.PoolHealth
import com.example.data.VpnSettings

/**
 * Pure-Kotlin policy engine governing Psiphon multi-connection tunnel pooling,
 * diagnostic notice parsing, health grading, and automatic failover backoff.
 *
 * Note: Client-side multi-tunnel pooling distributes concurrent TCP flows across
 * multiple Psiphon servers to bypass per-connection throttling and recover quickly
 * from dead/slow nodes. It cannot exceed the physical bandwidth ceiling of the ISP line.
 */
object LoadBalancePolicy {

    const val MIN_TUNNELS = 1
    const val MAX_TUNNELS = 8
    const val MIN_WORKERS = 4
    const val MAX_WORKERS = 16
    const val FAILURE_RECONNECT_THRESHOLD = 6
    const val RECONNECT_COOLDOWN_MS = 25_000L

    private val JSON_COUNT_REGEX = Regex(""""count"\s*:\s*(\d+)""")
    private val ESTABLISHED_COUNT_REGEX = Regex("""establishedTunnelsCount["']?\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)

    data class PsiphonPoolConfig(
        val tunnelPoolSize: Int,
        val workerPoolSize: Int,
        val workerPoolMaxSize: Int,
        val serverAffinityGraceMs: Int,
        val maxConnectRetries: Int,
        val staggerMs: Int,
    )

    fun computePsiphonPoolConfig(settings: VpnSettings): PsiphonPoolConfig {
        val tunnels = settings.tunnelPoolSize.coerceIn(MIN_TUNNELS, MAX_TUNNELS)
        val workers = settings.workerPoolSize
            .coerceAtLeast(tunnels * 2)
            .coerceIn(MIN_WORKERS, MAX_WORKERS)
        val maxWorkers = maxOf(workers, 16)
        // Zero affinity grace on 4x+ pools encourages psiphon-tunnel-core to spread across
        // distinct servers instead of clinging to a single slow/throttled entry.
        val affinityGraceMs = when {
            tunnels >= 4 -> 0
            tunnels >= 2 -> 500
            else -> 2000
        }
        val maxRetries = when {
            !settings.loadBalanceFailover -> 0
            tunnels >= 4 -> 2
            tunnels >= 2 -> 1
            else -> 1
        }
        val staggerMs = if (tunnels >= 4) 0 else 0
        return PsiphonPoolConfig(
            tunnelPoolSize = tunnels,
            workerPoolSize = workers,
            workerPoolMaxSize = maxWorkers,
            serverAffinityGraceMs = affinityGraceMs,
            maxConnectRetries = maxRetries,
            staggerMs = staggerMs,
        )
    }

    /**
     * Parses the live count of established Psiphon tunnels from diagnostic notices emitted
     * by psiphon-tunnel-core (e.g. `Tunnels: {"count":3}` or `{"noticeType":"Tunnels","data":{"count":3}}`).
     */
    fun parseActiveTunnelCount(diagnosticMessage: String): Int? {
        val trimmed = diagnosticMessage.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains("Tunnels", ignoreCase = true) && !trimmed.contains("Exiting", ignoreCase = true)) {
            JSON_COUNT_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                return it.coerceIn(0, MAX_TUNNELS * 2)
            }
        }
        ESTABLISHED_COUNT_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it.coerceIn(0, MAX_TUNNELS * 2)
        }
        return null
    }

    fun computePoolHealth(
        isConnected: Boolean,
        targetTunnels: Int,
        activeTunnels: Int,
        consecutiveFailures: Int,
    ): PoolHealth {
        if (!isConnected) return PoolHealth.OFFLINE
        val target = targetTunnels.coerceIn(MIN_TUNNELS, MAX_TUNNELS)
        if (consecutiveFailures >= 3) return PoolHealth.DEGRADED
        if (target <= 1) return PoolHealth.SINGLE
        return when {
            activeTunnels >= target -> PoolHealth.HEALTHY
            activeTunnels > 0 -> PoolHealth.WARMING
            else -> PoolHealth.WARMING
        }
    }

    fun shouldTriggerPoolReconnect(
        autoFailover: Boolean,
        consecutiveFailures: Int,
        elapsedSinceLastReconnectMs: Long,
    ): Boolean {
        if (!autoFailover) return false
        if (consecutiveFailures < FAILURE_RECONNECT_THRESHOLD) return false
        return elapsedSinceLastReconnectMs >= RECONNECT_COOLDOWN_MS
    }

    fun modeForPoolSize(poolSize: Int): LoadBalanceMode = LoadBalanceMode.fromPoolSize(poolSize)
}
