package com.example.vpn

import com.example.data.SpeedTestPhase
import com.example.data.SpeedTestRecord
import com.example.data.SpeedTestState
import com.example.data.TunnelStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Multi-stream benchmark engine inspired by Ookla/Cloudflare:
 * - 5 rapid RTT probes for accurate ping, jitter, exit IP, and POP datacenter
 * - 4 parallel download streams (16 MB total) to saturate multipath tunnels
 * - 2 parallel upload streams (3 MB total) to measure sustained uplink throughput
 */
class SpeedTestEngine {
    private val _state = MutableStateFlow(SpeedTestState())
    val state: StateFlow<SpeedTestState> = _state.asStateFlow()

    suspend fun runSpeedTest() = withContext(Dispatchers.IO) {
        if (_state.value.phase == SpeedTestPhase.PING ||
            _state.value.phase == SpeedTestPhase.DOWNLOAD ||
            _state.value.phase == SpeedTestPhase.UPLOAD
        ) return@withContext

        val metrics = TunnelStateHolder.metrics.value
        val viaVpn = metrics.status == TunnelStatus.CONNECTED || metrics.status == TunnelStatus.RECONNECTING
        val client = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 30, TimeUnit.SECONDS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        _state.update {
            it.copy(
                phase = SpeedTestPhase.PING,
                progress = 0.05f,
                liveMbps = 0.0,
                pingMs = 0.0,
                jitterMs = 0.0,
                downloadMbps = 0.0,
                uploadMbps = 0.0,
                exitIp = "",
                colo = "",
                viaVpn = viaVpn,
                error = "",
                curvePoints = emptyList(),
            )
        }

        try {
            // 1. Ping + Jitter + Exit IP
            val rtts = mutableListOf<Double>()
            var ip = ""
            var colo = ""
            repeat(5) { attempt ->
                val startNs = System.nanoTime()
                val req = Request.Builder().url("https://1.1.1.1/cdn-cgi/trace").get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("Trace HTTP ${resp.code}")
                    val body = resp.body?.string().orEmpty()
                    val ms = (System.nanoTime() - startNs) / 1_000_000.0
                    // Skip first cold TLS handshake RTT from jitter if multiple samples exist
                    rtts.add(ms)
                    if (ip.isBlank() || colo.isBlank()) {
                        body.lineSequence().forEach { line ->
                            if (ip.isBlank() && line.startsWith("ip=")) ip = line.removePrefix("ip=").trim()
                            if (colo.isBlank() && line.startsWith("colo=")) colo = line.removePrefix("colo=").trim()
                        }
                    }
                }
                _state.update {
                    it.copy(
                        progress = 0.05f + (attempt + 1) * 0.04f,
                        exitIp = ip,
                        colo = colo,
                    )
                }
            }
            val warmRtts = if (rtts.size > 2) rtts.drop(1) else rtts
            val avgPing = if (warmRtts.isNotEmpty()) warmRtts.average() else rtts.average()
            val jitter = if (warmRtts.size > 1) {
                warmRtts.zipWithNext { a, b -> abs(b - a) }.average()
            } else 0.0

            if (viaVpn && ip.isNotBlank()) {
                TunnelStateHolder.updateServerInfo(exitIp = ip)
            }

            _state.update {
                it.copy(
                    phase = SpeedTestPhase.DOWNLOAD,
                    pingMs = avgPing,
                    jitterMs = jitter,
                    progress = 0.25f,
                    exitIp = ip,
                    colo = colo,
                )
            }

            // 2. Parallel 4-stream download throughput (4 x 4 MB = 16 MB)
            val dlStreams = 4
            val dlBytesPerStream = 4_000_000L
            val dlTotalTarget = dlStreams * dlBytesPerStream
            val dlTotal = AtomicLong(0L)
            val dlStartNs = System.nanoTime()
            val dlLastTickNs = AtomicLong(dlStartNs)

            coroutineScope {
                (0 until dlStreams).map {
                    async(Dispatchers.IO) {
                        val req = Request.Builder()
                            .url("https://speed.cloudflare.com/__down?bytes=$dlBytesPerStream")
                            .header("Cache-Control", "no-cache")
                            .get()
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val stream = resp.body?.byteStream() ?: return@use
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = stream.read(buf)
                                if (n < 0) break
                                val current = dlTotal.addAndGet(n.toLong())
                                val nowNs = System.nanoTime()
                                val totalSec = ((nowNs - dlStartNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                                if (totalSec > 10.0) break
                                val prev = dlLastTickNs.get()
                                if ((nowNs - prev) >= 120_000_000L && dlLastTickNs.compareAndSet(prev, nowNs)) {
                                    val mbps = (current * 8.0) / (totalSec * 1_000_000.0)
                                    val frac = (current.toFloat() / dlTotalTarget.toFloat()).coerceIn(0f, 1f)
                                    _state.update { st ->
                                        st.copy(
                                            liveMbps = mbps,
                                            downloadMbps = mbps,
                                            progress = 0.25f + frac * 0.40f,
                                            curvePoints = (st.curvePoints + mbps.toFloat()).takeLast(36),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
            val finalDlSec = ((System.nanoTime() - dlStartNs) / 1_000_000_000.0).coerceAtLeast(0.05)
            val finalDlBytes = dlTotal.get()
            if (finalDlBytes == 0L) throw IllegalStateException("Download stream received 0 bytes")
            val finalDlMbps = (finalDlBytes * 8.0) / (finalDlSec * 1_000_000.0)

            _state.update {
                it.copy(
                    phase = SpeedTestPhase.UPLOAD,
                    downloadMbps = finalDlMbps,
                    liveMbps = 0.0,
                    progress = 0.65f,
                )
            }

            // 3. Parallel 2-stream upload throughput (2 x 1.5 MB = 3 MB)
            val upStreams = 2
            val upBytesPerStream = 1_500_000L
            val upTotalTarget = upStreams * upBytesPerStream
            val upTotal = AtomicLong(0L)
            val upStartNs = System.nanoTime()
            val upLastTickNs = AtomicLong(upStartNs)

            coroutineScope {
                (0 until upStreams).map {
                    async(Dispatchers.IO) {
                        val streamWritten = AtomicLong(0L)
                        val body = object : RequestBody() {
                            override fun contentType() = "application/octet-stream".toMediaType()
                            override fun contentLength() = upBytesPerStream
                            override fun writeTo(sink: BufferedSink) {
                                streamWritten.set(0L)
                                val chunk = ByteArray(16 * 1024)
                                var remaining = upBytesPerStream
                                while (remaining > 0L) {
                                    val toWrite = minOf(chunk.size.toLong(), remaining).toInt()
                                    sink.write(chunk, 0, toWrite)
                                    remaining -= toWrite
                                    streamWritten.addAndGet(toWrite.toLong())
                                    val current = upTotal.addAndGet(toWrite.toLong())
                                    val nowNs = System.nanoTime()
                                    val prev = upLastTickNs.get()
                                    if ((nowNs - prev) >= 120_000_000L && upLastTickNs.compareAndSet(prev, nowNs)) {
                                        val sec = ((nowNs - upStartNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                                        val mbps = (current * 8.0) / (sec * 1_000_000.0)
                                        val frac = (current.toFloat() / upTotalTarget.toFloat()).coerceIn(0f, 1f)
                                        _state.update { st ->
                                            st.copy(
                                                liveMbps = mbps,
                                                uploadMbps = mbps,
                                                progress = 0.65f + frac * 0.30f,
                                                curvePoints = (st.curvePoints + mbps.toFloat()).takeLast(36),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val req = Request.Builder()
                            .url("https://speed.cloudflare.com/__up")
                            .post(body)
                            .build()
                        val ok = runCatching {
                            client.newCall(req).execute().use { resp -> resp.isSuccessful }
                        }.getOrDefault(false)
                        if (!ok) {
                            upTotal.addAndGet(-streamWritten.get())
                        }
                    }
                }.awaitAll()
            }
            val finalUpSec = ((System.nanoTime() - upStartNs) / 1_000_000_000.0).coerceAtLeast(0.05)
            val verifiedUpBytes = upTotal.get().coerceAtLeast(0L)
            val finalUpMbps = (verifiedUpBytes * 8.0) / (finalUpSec * 1_000_000.0)

            val record = SpeedTestRecord(
                timestampMs = System.currentTimeMillis(),
                viaVpn = viaVpn,
                regionLabel = if (viaVpn) metrics.activeRegion.ifBlank { "AUTO" } else "DIRECT",
                pingMs = avgPing,
                jitterMs = jitter,
                downloadMbps = finalDlMbps,
                uploadMbps = finalUpMbps,
                exitIp = ip,
                colo = colo,
            )

            _state.update {
                it.copy(
                    phase = SpeedTestPhase.DONE,
                    progress = 1f,
                    liveMbps = finalDlMbps,
                    pingMs = avgPing,
                    jitterMs = jitter,
                    downloadMbps = finalDlMbps,
                    uploadMbps = finalUpMbps,
                    exitIp = ip,
                    colo = colo,
                    viaVpn = viaVpn,
                    history = (listOf(record) + it.history).take(8),
                )
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    phase = SpeedTestPhase.FAILED,
                    progress = 0f,
                    error = e.message ?: "Speed test failed",
                )
            }
        } finally {
            runCatching { client.dispatcher.executorService.shutdown() }
            runCatching { client.connectionPool.evictAll() }
        }
    }
}
