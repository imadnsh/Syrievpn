package com.example.vpn

import android.content.Context
import com.example.data.PoolHealth
import com.example.data.SpeedSample
import com.example.data.TunnelLogEntry
import com.example.data.TunnelMetrics
import com.example.data.TunnelStatus
import com.example.widget.PulseVpnWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object TunnelStateHolder {
    private const val MAX_SAMPLES = 36
    private const val MAX_LOGS = 150

    private val _metrics = MutableStateFlow(TunnelMetrics())
    val metrics: StateFlow<TunnelMetrics> = _metrics.asStateFlow()

    private val _logs = MutableStateFlow<List<TunnelLogEntry>>(emptyList())
    val logs: StateFlow<List<TunnelLogEntry>> = _logs.asStateFlow()

    private val _airResults = MutableStateFlow<List<com.example.data.AirNodeResult>>(emptyList())
    val airResults: StateFlow<List<com.example.data.AirNodeResult>> = _airResults.asStateFlow()

    private val dnsCacheHits = AtomicLong(0L)
    private val adsBlockedCount = AtomicLong(0L)
    private val carrierLeaksBlocked = AtomicLong(0L)
    private val retriedTcpFlows = AtomicLong(0L)
    private val failedTcpFlows = AtomicLong(0L)
    private val peakTcpFlows = AtomicInteger(0)
    private val failoverCount = AtomicInteger(0)
    private val consecutiveFailures = AtomicInteger(0)
    private val meterLock = Any()
    @Volatile private var appContext: Context? = null
    private var sessionBytesSent = 0L
    private var sessionBytesReceived = 0L
    private var windowBytesSent = 0L
    private var windowBytesReceived = 0L
    private var lastWindowTickMs = 0L

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun setStatus(status: TunnelStatus, error: String = "") {
        val now = System.currentTimeMillis()
        val resetSession = status == TunnelStatus.DISCONNECTED ||
            status == TunnelStatus.ERROR ||
            status == TunnelStatus.CONNECTING
        if (resetSession) {
            synchronized(meterLock) {
                sessionBytesSent = 0L
                sessionBytesReceived = 0L
                windowBytesSent = 0L
                windowBytesReceived = 0L
                lastWindowTickMs = 0L
            }
        }
        _metrics.update { current ->
            val connectedSince = when {
                status == TunnelStatus.CONNECTED && current.connectedSinceMs == 0L -> now
                status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR -> 0L
                else -> current.connectedSinceMs
            }
            if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR) {
                dnsCacheHits.set(0L)
                adsBlockedCount.set(0L)
                carrierLeaksBlocked.set(0L)
                retriedTcpFlows.set(0L)
                failedTcpFlows.set(0L)
                peakTcpFlows.set(0)
                failoverCount.set(0)
                consecutiveFailures.set(0)
            } else if (status == TunnelStatus.CONNECTING) {
                dnsCacheHits.set(0L)
                adsBlockedCount.set(0L)
                carrierLeaksBlocked.set(0L)
                retriedTcpFlows.set(0L)
                failedTcpFlows.set(0L)
                peakTcpFlows.set(0)
                failoverCount.set(0)
                consecutiveFailures.set(0)
            }
            val activeTunnels = if (resetSession) 0 else current.activeTunnelCount
            val nextHealth = LoadBalancePolicy.computePoolHealth(
                isConnected = status == TunnelStatus.CONNECTED,
                targetTunnels = current.targetTunnelCount,
                activeTunnels = activeTunnels,
                consecutiveFailures = consecutiveFailures.get(),
            )
            current.copy(
                status = status,
                errorMessage = error,
                connectedSinceMs = connectedSince,
                downBytesPerSec = if (status == TunnelStatus.CONNECTED) current.downBytesPerSec else 0L,
                upBytesPerSec = if (status == TunnelStatus.CONNECTED) current.upBytesPerSec else 0L,
                localSocksPort = if (resetSession) 0 else current.localSocksPort,
                localHttpPort = if (resetSession) 0 else current.localHttpPort,
                samples = if (resetSession) emptyList() else current.samples,
                peakDownBytesPerSec = if (resetSession) 0L else current.peakDownBytesPerSec,
                peakUpBytesPerSec = if (resetSession) 0L else current.peakUpBytesPerSec,
                dnsCacheHits = if (resetSession) 0L else dnsCacheHits.get(),
                bytesSent = if (resetSession) 0L else current.bytesSent,
                bytesReceived = if (resetSession) 0L else current.bytesReceived,
                exitIp = if (resetSession) "" else current.exitIp,
                activeServerLabel = if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR) "" else current.activeServerLabel,
                activeTunnelCount = activeTunnels,
                activeTcpFlows = if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR) 0 else current.activeTcpFlows,
                peakTcpFlows = if (resetSession) 0 else peakTcpFlows.get(),
                retriedTcpFlows = retriedTcpFlows.get(),
                failedTcpFlows = failedTcpFlows.get(),
                failoverCount = failoverCount.get(),
                poolHealth = nextHealth,
                adsBlockedCount = if (resetSession) 0L else adsBlockedCount.get(),
                carrierLeaksBlocked = if (resetSession) 0L else carrierLeaksBlocked.get(),
                lastBlockedDomain = if (resetSession) "" else current.lastBlockedDomain,
            )
        }
        notifyWidget()
    }

    fun updateProxyPorts(socksPort: Int? = null, httpPort: Int? = null) {
        _metrics.update {
            it.copy(
                localSocksPort = socksPort ?: it.localSocksPort,
                localHttpPort = httpPort ?: it.localHttpPort,
            )
        }
    }

    fun updateServerInfo(
        activeRegion: String? = null,
        clientRegion: String? = null,
        exitIp: String? = null,
        activeServerIp: String? = null,
        activeServerLabel: String? = null,
        protocolLabel: String? = null,
        availableRegions: List<String>? = null,
    ) {
        _metrics.update {
            it.copy(
                activeRegion = activeRegion ?: it.activeRegion,
                clientRegion = clientRegion ?: it.clientRegion,
                exitIp = exitIp ?: it.exitIp,
                activeServerIp = activeServerIp ?: it.activeServerIp,
                activeServerLabel = activeServerLabel ?: it.activeServerLabel,
                activeProtocolLabel = protocolLabel ?: it.activeProtocolLabel,
                availableRegions = availableRegions ?: it.availableRegions,
            )
        }
        if (activeRegion != null || activeServerLabel != null) {
            notifyWidget()
        }
    }

    fun recordDnsCacheHit() {
        val hits = dnsCacheHits.incrementAndGet()
        if (hits % 5L == 0L || hits <= 5L) {
            _metrics.update { it.copy(dnsCacheHits = hits) }
        }
    }

    fun updateActiveUdpFlows(count: Int) {
        _metrics.update { if (it.activeUdpFlows == count) it else it.copy(activeUdpFlows = count) }
    }

    fun configureLoadBalanceTarget(targetTunnels: Int) {
        val clamped = targetTunnels.coerceIn(LoadBalancePolicy.MIN_TUNNELS, LoadBalancePolicy.MAX_TUNNELS)
        _metrics.update { current ->
            current.copy(
                targetTunnelCount = clamped,
                poolHealth = LoadBalancePolicy.computePoolHealth(
                    isConnected = current.status == TunnelStatus.CONNECTED,
                    targetTunnels = clamped,
                    activeTunnels = current.activeTunnelCount,
                    consecutiveFailures = consecutiveFailures.get(),
                ),
            )
        }
    }

    fun updateActiveTunnelCount(count: Int) {
        val clamped = count.coerceAtLeast(0)
        _metrics.update { current ->
            current.copy(
                activeTunnelCount = clamped,
                poolHealth = LoadBalancePolicy.computePoolHealth(
                    isConnected = current.status == TunnelStatus.CONNECTED,
                    targetTunnels = current.targetTunnelCount,
                    activeTunnels = clamped,
                    consecutiveFailures = consecutiveFailures.get(),
                ),
            )
        }
    }

    fun updateActiveTcpFlows(count: Int) {
        val safe = count.coerceAtLeast(0)
        while (true) {
            val prev = peakTcpFlows.get()
            if (safe <= prev || peakTcpFlows.compareAndSet(prev, safe)) break
        }
        val peak = peakTcpFlows.get()
        _metrics.update { current ->
            if (current.activeTcpFlows == safe && current.peakTcpFlows == peak) {
                current
            } else {
                current.copy(activeTcpFlows = safe, peakTcpFlows = peak)
            }
        }
    }

    fun recordTcpFlowRetry() {
        val total = retriedTcpFlows.incrementAndGet()
        _metrics.update { it.copy(retriedTcpFlows = total) }
    }

    fun recordTcpFlowSuccess() {
        val prev = consecutiveFailures.getAndSet(0)
        if (prev >= 3) {
            _metrics.update { current ->
                current.copy(
                    poolHealth = LoadBalancePolicy.computePoolHealth(
                        isConnected = current.status == TunnelStatus.CONNECTED,
                        targetTunnels = current.targetTunnelCount,
                        activeTunnels = current.activeTunnelCount,
                        consecutiveFailures = 0,
                    ),
                )
            }
        }
    }

    fun recordTcpFlowFailure(): Int {
        val total = failedTcpFlows.incrementAndGet()
        val streak = consecutiveFailures.incrementAndGet()
        _metrics.update { current ->
            current.copy(
                failedTcpFlows = total,
                poolHealth = LoadBalancePolicy.computePoolHealth(
                    isConnected = current.status == TunnelStatus.CONNECTED,
                    targetTunnels = current.targetTunnelCount,
                    activeTunnels = current.activeTunnelCount,
                    consecutiveFailures = streak,
                ),
            )
        }
        return streak
    }

    fun recordFailoverEvent() {
        val count = failoverCount.incrementAndGet()
        _metrics.update { it.copy(failoverCount = count, poolHealth = PoolHealth.DEGRADED) }
    }

    fun recordAdBlocked(domain: String) {
        val total = adsBlockedCount.incrementAndGet()
        _metrics.update { it.copy(adsBlockedCount = total, lastBlockedDomain = domain) }
    }

    fun recordCarrierLeakBlocked(domain: String) {
        val total = carrierLeaksBlocked.incrementAndGet()
        _metrics.update { it.copy(carrierLeaksBlocked = total, lastBlockedDomain = domain) }
    }

    fun updateCameraAlert(inUse: Boolean, label: String) {
        _metrics.update {
            if (it.cameraInUseAlert == inUse && it.activeCameraLabel == label) it
            else it.copy(cameraInUseAlert = inUse, activeCameraLabel = label)
        }
    }

    fun updateScreenCaptureAlert(active: Boolean) {
        _metrics.update {
            if (it.screenCaptureAlert == active) it
            else it.copy(screenCaptureAlert = active)
        }
    }

    fun setAirResults(results: List<com.example.data.AirNodeResult>) {
        _airResults.value = results
    }

    data class BandwidthSnapshot(
        val totalSent: Long,
        val totalReceived: Long,
        val downBytesPerSec: Long,
        val upBytesPerSec: Long,
    )

    fun recordBytesTransferred(sent: Long, received: Long, nowMs: Long = System.currentTimeMillis()) {
        val safeSent = sent.coerceAtLeast(0L)
        val safeRecv = received.coerceAtLeast(0L)
        var snapshot: BandwidthSnapshot? = null
        var totalSentNow: Long
        var totalRecvNow: Long

        synchronized(meterLock) {
            if (lastWindowTickMs == 0L) {
                lastWindowTickMs = nowMs - 1000L
            }
            sessionBytesSent += safeSent
            sessionBytesReceived += safeRecv
            windowBytesSent += safeSent
            windowBytesReceived += safeRecv
            totalSentNow = sessionBytesSent
            totalRecvNow = sessionBytesReceived

            val elapsed = nowMs - lastWindowTickMs
            if (elapsed >= 950L) {
                val boundedMs = elapsed.coerceIn(500L, 5000L)
                val upRate = (windowBytesSent * 1000L) / boundedMs
                val downRate = (windowBytesReceived * 1000L) / boundedMs
                windowBytesSent = 0L
                windowBytesReceived = 0L
                lastWindowTickMs = nowMs
                snapshot = BandwidthSnapshot(
                    totalSent = totalSentNow,
                    totalReceived = totalRecvNow,
                    downBytesPerSec = downRate,
                    upBytesPerSec = upRate,
                )
            }
        }

        val snap = snapshot
        if (snap != null) {
            applyBandwidthSnapshot(snap)
        } else {
            _metrics.update { current ->
                if (current.bytesSent == totalSentNow && current.bytesReceived == totalRecvNow) {
                    current
                } else {
                    current.copy(
                        bytesSent = totalSentNow,
                        bytesReceived = totalRecvNow,
                        dnsCacheHits = dnsCacheHits.get(),
                    )
                }
            }
        }
    }

    fun sampleBandwidthWindow(nowMs: Long = System.currentTimeMillis()) {
        val snap = synchronized(meterLock) {
            if (lastWindowTickMs == 0L) {
                lastWindowTickMs = nowMs
                return
            }
            val elapsed = (nowMs - lastWindowTickMs).coerceAtLeast(250L)
            val boundedMs = elapsed.coerceIn(250L, 5000L)
            val upRate = (windowBytesSent * 1000L) / boundedMs
            val downRate = (windowBytesReceived * 1000L) / boundedMs
            windowBytesSent = 0L
            windowBytesReceived = 0L
            lastWindowTickMs = nowMs
            BandwidthSnapshot(
                totalSent = sessionBytesSent,
                totalReceived = sessionBytesReceived,
                downBytesPerSec = downRate,
                upBytesPerSec = upRate,
            )
        }
        applyBandwidthSnapshot(snap)
    }

    private fun applyBandwidthSnapshot(snap: BandwidthSnapshot) {
        _metrics.update { current ->
            if (current.status != TunnelStatus.CONNECTED && current.status != TunnelStatus.RECONNECTING) {
                return@update current
            }
            val newSamples = (current.samples + SpeedSample(snap.downBytesPerSec, snap.upBytesPerSec)).takeLast(MAX_SAMPLES)
            current.copy(
                bytesSent = snap.totalSent,
                bytesReceived = snap.totalReceived,
                downBytesPerSec = snap.downBytesPerSec,
                upBytesPerSec = snap.upBytesPerSec,
                peakDownBytesPerSec = maxOf(current.peakDownBytesPerSec, snap.downBytesPerSec),
                peakUpBytesPerSec = maxOf(current.peakUpBytesPerSec, snap.upBytesPerSec),
                dnsCacheHits = dnsCacheHits.get(),
                samples = newSamples,
            )
        }
    }

    fun addLog(tag: String, message: String, isError: Boolean = false) {
        val entry = TunnelLogEntry(
            timestampMs = System.currentTimeMillis(),
            tag = tag,
            message = message,
            isError = isError,
        )
        _logs.update { (it + entry).takeLast(MAX_LOGS) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private fun notifyWidget() {
        appContext?.let { ctx ->
            runCatching { PulseVpnWidgetProvider.updateAll(ctx) }
            runCatching { PulseVpnTileService.requestUpdate(ctx) }
        }
    }
}
