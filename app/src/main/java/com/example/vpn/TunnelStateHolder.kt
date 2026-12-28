package com.example.vpn

import android.content.Context
import com.example.data.SpeedSample
import com.example.data.TunnelLogEntry
import com.example.data.TunnelMetrics
import com.example.data.TunnelStatus
import com.example.widget.PulseVpnWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    @Volatile private var appContext: Context? = null
    private var lastBytesSent = 0L
    private var lastBytesReceived = 0L
    private var lastSampleTimeMs = 0L

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun setStatus(status: TunnelStatus, error: String = "") {
        val now = System.currentTimeMillis()
        _metrics.update { current ->
            val connectedSince = when {
                status == TunnelStatus.CONNECTED && current.connectedSinceMs == 0L -> now
                status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR -> 0L
                else -> current.connectedSinceMs
            }
            if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR) {
                lastBytesSent = 0L
                lastBytesReceived = 0L
                lastSampleTimeMs = 0L
                dnsCacheHits.set(0L)
            }
            current.copy(
                status = status,
                errorMessage = error,
                connectedSinceMs = connectedSince,
                downBytesPerSec = if (status == TunnelStatus.CONNECTED) current.downBytesPerSec else 0L,
                upBytesPerSec = if (status == TunnelStatus.CONNECTED) current.upBytesPerSec else 0L,
                localSocksPort = if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR) 0 else current.localSocksPort,
                localHttpPort = if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.ERROR) 0 else current.localHttpPort,
                samples = if (status == TunnelStatus.DISCONNECTED) emptyList() else current.samples,
                peakDownBytesPerSec = if (status == TunnelStatus.DISCONNECTED) 0L else current.peakDownBytesPerSec,
                peakUpBytesPerSec = if (status == TunnelStatus.DISCONNECTED) 0L else current.peakUpBytesPerSec,
                dnsCacheHits = if (status == TunnelStatus.DISCONNECTED) 0L else dnsCacheHits.get(),
                bytesSent = if (status == TunnelStatus.CONNECTING) 0L else current.bytesSent,
                bytesReceived = if (status == TunnelStatus.CONNECTING) 0L else current.bytesReceived,
                exitIp = if (status == TunnelStatus.DISCONNECTED || status == TunnelStatus.CONNECTING) "" else current.exitIp,
                activeServerLabel = if (status == TunnelStatus.DISCONNECTED) "" else current.activeServerLabel,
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

    fun setAirResults(results: List<com.example.data.AirNodeResult>) {
        _airResults.value = results
    }

    fun recordBytesTransferred(sent: Long, received: Long) {
        val now = System.currentTimeMillis()
        val elapsedMs = if (lastSampleTimeMs > 0L) (now - lastSampleTimeMs).coerceAtLeast(100L) else 1000L
        val deltaSent = if (lastBytesSent > 0L && sent >= lastBytesSent) sent - lastBytesSent else 0L
        val deltaRecv = if (lastBytesReceived > 0L && received >= lastBytesReceived) received - lastBytesReceived else 0L

        val upRate = if (lastSampleTimeMs > 0L) (deltaSent * 1000L) / elapsedMs else 0L
        val downRate = if (lastSampleTimeMs > 0L) (deltaRecv * 1000L) / elapsedMs else 0L

        lastBytesSent = sent
        lastBytesReceived = received
        lastSampleTimeMs = now

        _metrics.update { current ->
            val newSamples = (current.samples + SpeedSample(downRate, upRate)).takeLast(MAX_SAMPLES)
            current.copy(
                bytesSent = sent,
                bytesReceived = received,
                downBytesPerSec = downRate,
                upBytesPerSec = upRate,
                peakDownBytesPerSec = maxOf(current.peakDownBytesPerSec, downRate),
                peakUpBytesPerSec = maxOf(current.peakUpBytesPerSec, upRate),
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
        }
    }
}
