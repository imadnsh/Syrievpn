package com.example.vpn

import android.os.ParcelFileDescriptor
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * High-throughput, low-jitter pure-Kotlin IPv4 TUN-to-SOCKS5 + Native Gaming UDP Bridge (v4).
 *
 * Key optimizations & correctness fixes:
 * - Strict FIFO ordered per-session TCP writer (eliminates out-of-order TLS/HTTP2 corruption)
 * - TCP Window Scaling (WS=4 -> ~1 MB BDP window instead of 64 KB cap) for 20-50+ Mbps throughput
 * - Proper TCP half-close handling (shutdownOutput on client FIN without killing server responses)
 * - Out-of-order TCP segment reassembly buffer (eliminates 4G+ packet reorder stalls & jitter spikes)
 * - Instant IPv6 TCP RST / ICMPv6 Unreachable fail-fast (zero IPv6 leak, <1ms IPv4 fallback)
 * - Zero-allocation synchronized TUN packet scratch buffer (eliminates GC pauses under load)
 * - 512 KB socket buffers + 32 KB relay chunks + 256-entry TTL DNS cache
 */
class TunToSocksBridge(
    private val tunFd: ParcelFileDescriptor,
    private val socksHost: String = "127.0.0.1",
    @Volatile private var socksPort: Int,
    private val dnsFallbackIp: String = "1.1.1.1",
    private val mtu: Int = 1380,
    private val enableDnsCache: Boolean = true,
    private val gameUdpDirectRelay: Boolean = false,
    private val stealthAdBlockerEnabled: Boolean = false,
    private val simShieldEnabled: Boolean = false,
    private val maxConnectRetries: Int = 1,
    private val protectUdpSocket: ((DatagramSocket) -> Boolean)? = null,
    private val onTcpFlowRetry: (() -> Unit)? = null,
    private val onTcpFlowSuccess: (() -> Unit)? = null,
    private val onTcpFlowFailure: (() -> Unit)? = null,
) {
    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val txPacketBuf = ByteArray(2048)
    private val tcpSessions = ConcurrentHashMap<FlowKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<FlowKey, UdpSession>()
    private val inFlightDns = ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<ByteArray?>>()
    private val ipIdCounter = AtomicInteger(1)
    private val dnsCache = DnsResponseCache(maxEntries = 256)
    private val payloadBufferPool = ConcurrentLinkedQueue<ByteArray>()
    private var readerThread: Thread? = null
    private lateinit var tunOut: FileOutputStream

    private val clampedMtu = mtu.coerceIn(1280, 1500)
    private val maxTcpPayload = (clampedMtu - 40).coerceIn(1200, 1460)
    private val maxUdpPayload = (clampedMtu - 28).coerceIn(512, 1472)

    fun updateSocksPort(newPort: Int) {
        if (newPort > 0) {
            socksPort = newPort
        }
    }

    companion object {
        private const val SOCKET_BUFFER_BYTES = 512 * 1024 // 512 KB BDP window
        private const val IP_TOS_LOW_DELAY = 0x10
        private const val DSCP_EF_GAMING = 0xB8 // Expedited Forwarding for real-time game UDP
        private const val PROTO_TCP = 6
        private const val PROTO_UDP = 17
        private const val PROTO_ICMPV6 = 58
        private const val FLAG_FIN = 0x01
        private const val FLAG_SYN = 0x02
        private const val FLAG_RST = 0x04
        private const val FLAG_PSH = 0x08
        private const val FLAG_ACK = 0x10
        private const val MAX_CONCURRENT_SESSIONS = 512
        private const val MAX_UDP_SESSIONS = 256
        private const val UDP_IDLE_TIMEOUT_MS = 60_000L
        private const val PRIORITY_GAME_UDP_IDLE_TIMEOUT_MS = 120_000L
        private const val UDP_SEND_QUEUE_CAPACITY = 256
        private const val RELAY_CHUNK_SIZE = 32 * 1024
        private const val WINDOW_SCALE_SHIFT = 4 // 16x -> up to ~1 MB receive window
        private const val SCALED_MAX_WINDOW = 1_048_560
        private const val UNSCALED_MAX_WINDOW = 65_535
        private const val MAX_OOO_SEGMENTS = 32

        /**
         * Identifies real-time UDP port ranges for priority games (PUBG Mobile & Wild Rift).
         */
        fun isPriorityGamePort(port: Int): Boolean =
            port in 7086..7995 ||       // PUBG Mobile lobby/voice/match
                port in 10012..17500 || // PUBG Mobile primary match UDP
                port in 20000..20002 || // PUBG Mobile auxiliary match UDP
                port == 2099 ||         // Wild Rift / Riot matchmaking
                port in 5000..5500 ||   // Wild Rift real-time combat UDP
                port in 5222..5223 ||   // Wild Rift chat/session signaling
                port == 8080            // Wild Rift alternate relay

        /**
         * Zero-leak guard: NEVER bypass the VPN tunnel for QUIC/HTTP3 (UDP 443/80),
         * DNS (53), NTP (123), or WebRTC/STUN (3478, 5349, 19302..19309).
         */
        fun shouldBypassUdpForGame(dstPort: Int, allowGameUdpBypass: Boolean): Boolean {
            if (!allowGameUdpBypass) return false
            if (dstPort == 53 || dstPort == 80 || dstPort == 123 || dstPort == 443 ||
                dstPort == 3478 || dstPort == 5349 || dstPort in 19302..19309
            ) {
                return false
            }
            return isPriorityGamePort(dstPort)
        }

        /**
         * 32-bit unsigned TCP sequence modular comparison:
         * > 0 means a is ahead of b; < 0 means a is behind b; == 0 means equal.
         */
        internal fun seqDiff(a: Long, b: Long): Int = ((a - b) and 0xFFFFFFFFL).toInt()

        /**
         * Parses TCP SYN options to extract the peer's RFC 1323 Window Scale shift (0..14), or null if omitted.
         */
        internal fun parseTcpWindowScaleShift(packet: ByteArray, optStart: Int, optEnd: Int): Int? {
            var pos = optStart
            while (pos < optEnd) {
                val kind = packet[pos].toInt() and 0xFF
                when (kind) {
                    0 -> return null // End of option list
                    1 -> pos++        // NOP
                    3 -> {
                        if (pos + 2 < optEnd && (packet[pos + 1].toInt() and 0xFF) == 3) {
                            return (packet[pos + 2].toInt() and 0xFF).coerceIn(0, 14)
                        }
                        return null
                    }
                    else -> {
                        if (pos + 1 >= optEnd) return null
                        val len = (packet[pos + 1].toInt() and 0xFF).coerceAtLeast(2)
                        pos += len
                    }
                }
            }
            return null
        }

        internal fun hasTcpWindowScaleOption(packet: ByteArray, optStart: Int, optEnd: Int): Boolean =
            parseTcpWindowScaleShift(packet, optStart, optEnd) != null

        /**
         * Builds a valid RFC 1035 truncated (TC=1) DNS reply when an upstream UDP answer exceeds MTU,
         * signaling Android's stub resolver to fall back cleanly to TCP port 53 instead of dropping the packet.
         */
        internal fun buildTruncatedDnsResponse(query: ByteArray): ByteArray? {
            if (query.size <= 16) return null
            var idx = 12
            var steps = 0
            while (idx < query.size && steps < 64) {
                steps++
                val len = query[idx].toInt() and 0xFF
                if (len == 0) {
                    idx++
                    break
                }
                if ((len and 0xC0) != 0) return null
                idx += 1 + len
            }
            val qEnd = idx + 4
            if (qEnd > query.size) return null
            val resp = ByteArray(qEnd)
            resp[0] = query[0]
            resp[1] = query[1]
            val rd = query[2].toInt() and 0x01
            resp[2] = (0x82 or rd).toByte() // QR=1, TC=1 (Truncated), RD preserved
            resp[3] = 0x80.toByte()        // RA=1, RCODE=0
            resp[4] = 0x00
            resp[5] = 0x01                 // QDCOUNT=1
            System.arraycopy(query, 12, resp, 12, qEnd - 12)
            return resp
        }
    }

    private data class FlowKey(
        val srcIp: Int,
        val srcPort: Int,
        val dstIp: Int,
        val dstPort: Int,
    )

    private sealed interface WriteOp {
        class Data(val bytes: ByteArray) : WriteOp
        data object Fin : WriteOp
    }

    private fun acquireRelayBuffer(): ByteArray =
        payloadBufferPool.poll() ?: ByteArray(RELAY_CHUNK_SIZE)

    private fun releaseRelayBuffer(buf: ByteArray) {
        if (buf.size == RELAY_CHUNK_SIZE && payloadBufferPool.size < 64) {
            payloadBufferPool.offer(buf)
        }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        tunOut = FileOutputStream(tunFd.fileDescriptor)
        val tunIn = FileInputStream(tunFd.fileDescriptor)

        readerThread = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
            val buffer = ByteArray(clampedMtu.coerceAtLeast(2048))
            try {
                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val length = tunIn.read(buffer)
                    if (length < 0) break
                    if (length < 20) continue
                    handlePacket(buffer, length)
                }
            } catch (_: Exception) {
                // TUN closed or stopping
            } finally {
                stop()
            }
        }, "PulseTunReader").apply {
            isDaemon = true
            start()
        }

        // Idle UDP NAT session reaper (prevents socket leaks during long gaming sessions)
        scope.launch {
            while (running.get()) {
                kotlinx.coroutines.delay(15_000L)
                val now = System.currentTimeMillis()
                val expired = udpSessions.entries.filter { (_, session) ->
                    val timeoutMs = if (session.isPriorityGame) {
                        PRIORITY_GAME_UDP_IDLE_TIMEOUT_MS
                    } else {
                        UDP_IDLE_TIMEOUT_MS
                    }
                    (now - session.lastActiveMs) > timeoutMs
                }
                expired.forEach { (k, s) ->
                    udpSessions.remove(k)
                    s.close()
                }
                TunnelStateHolder.updateActiveUdpFlows(udpSessions.size)
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        readerThread?.interrupt()
        readerThread = null
        tcpSessions.values.forEach { it.close(sendRst = false) }
        tcpSessions.clear()
        udpSessions.values.forEach { it.close() }
        udpSessions.clear()
        inFlightDns.values.forEach { it.cancel() }
        inFlightDns.clear()
        TunnelStateHolder.updateActiveUdpFlows(0)
        TunnelStateHolder.updateActiveTcpFlows(0)
        dnsCache.clear()
        payloadBufferPool.clear()
        scope.cancel()
    }

    private fun handlePacket(packet: ByteArray, length: Int) {
        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version == 6) {
            handleIpv6Packet(packet, length)
            return
        }
        if (version != 4) return
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl) return
        val totalLen = readU16(packet, 2).coerceAtMost(length)
        val proto = packet[9].toInt() and 0xFF
        val srcIp = readI32(packet, 12)
        val dstIp = readI32(packet, 16)

        when (proto) {
            PROTO_TCP -> if (totalLen >= ihl + 20) handleTcp(packet, ihl, totalLen, srcIp, dstIp)
            PROTO_UDP -> if (totalLen >= ihl + 8) handleUdp(packet, ihl, totalLen, srcIp, dstIp)
        }
    }

    /**
     * Fails IPv6 packets locally in <0.2ms (zero IPv6 leak) so dual-stack apps like Chrome,
     * Cloudflare Speed Test, and Riot Games fall back to IPv4 immediately instead of stalling 300-1000ms.
     */
    private fun handleIpv6Packet(packet: ByteArray, length: Int) {
        if (length < 40) return
        val payloadLen = readU16(packet, 4)
        val totalLen = (40 + payloadLen).coerceAtMost(length)
        val nextHeader = packet[6].toInt() and 0xFF
        if (nextHeader == PROTO_TCP && totalLen >= 60) {
            val flags = packet[40 + 13].toInt() and 0xFF
            if ((flags and FLAG_SYN) != 0 && (flags and FLAG_ACK) == 0) {
                val srcPort = readU16(packet, 40)
                val dstPort = readU16(packet, 42)
                val clientSeq = readU32(packet, 44)
                sendIpv6TcpReset(packet, srcPort, dstPort, clientSeq)
            }
        } else if (nextHeader == PROTO_UDP && totalLen >= 48) {
            sendIpv6IcmpPortUnreachable(packet, totalLen)
        }
    }

    private fun sendIpv6TcpReset(req: ByteArray, reqSrcPort: Int, reqDstPort: Int, clientSeq: Long) {
        val totalLen = 60 // 40 IPv6 + 20 TCP
        synchronized(writeLock) {
            if (!running.get()) return
            val pkt = txPacketBuf
            pkt[0] = 0x60
            pkt[1] = 0x00
            pkt[2] = 0x00
            pkt[3] = 0x00
            writeU16(pkt, 4, 20)
            pkt[6] = PROTO_TCP.toByte()
            pkt[7] = 64
            // Swap src <-> dst IPv6 addresses (16 bytes each)
            System.arraycopy(req, 24, pkt, 8, 16)
            System.arraycopy(req, 8, pkt, 24, 16)

            val off = 40
            writeU16(pkt, off, reqDstPort)
            writeU16(pkt, off + 2, reqSrcPort)
            writeU32(pkt, off + 4, 0L)
            writeU32(pkt, off + 8, (clientSeq + 1L) and 0xFFFFFFFFL)
            pkt[off + 12] = 0x50.toByte() // 5 * 4 = 20 bytes
            pkt[off + 13] = (FLAG_RST or FLAG_ACK).toByte()
            writeU16(pkt, off + 14, 0)
            writeU16(pkt, off + 16, 0)
            writeU16(pkt, off + 18, 0)

            val csum = computeIpv6TransportChecksum(pkt, PROTO_TCP, off, 20)
            writeU16(pkt, off + 16, csum)
            runCatching { tunOut.write(pkt, 0, totalLen) }
        }
    }

    private fun sendIpv6IcmpPortUnreachable(req: ByteArray, reqLen: Int) {
        val quotedLen = reqLen.coerceAtMost(512)
        val icmpLen = 8 + quotedLen
        val totalLen = 40 + icmpLen
        synchronized(writeLock) {
            if (!running.get() || totalLen > txPacketBuf.size) return
            val pkt = txPacketBuf
            pkt[0] = 0x60
            pkt[1] = 0x00
            pkt[2] = 0x00
            pkt[3] = 0x00
            writeU16(pkt, 4, icmpLen)
            pkt[6] = PROTO_ICMPV6.toByte()
            pkt[7] = 64
            System.arraycopy(req, 24, pkt, 8, 16)
            System.arraycopy(req, 8, pkt, 24, 16)

            val off = 40
            pkt[off] = 1 // Destination Unreachable
            pkt[off + 1] = 4 // Port Unreachable
            writeU16(pkt, off + 2, 0)
            writeU32(pkt, off + 4, 0L)
            System.arraycopy(req, 0, pkt, off + 8, quotedLen)

            val csum = computeIpv6TransportChecksum(pkt, PROTO_ICMPV6, off, icmpLen)
            writeU16(pkt, off + 2, csum)
            runCatching { tunOut.write(pkt, 0, totalLen) }
        }
    }

    private fun handleUdp(packet: ByteArray, ihl: Int, totalLen: Int, srcIp: Int, dstIp: Int) {
        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)
        val udpLen = readU16(packet, ihl + 4)
        val payloadOffset = ihl + 8
        val payloadLen = (udpLen - 8).coerceAtLeast(0).coerceAtMost(totalLen - payloadOffset)
        if (payloadLen <= 0) return

        // DNS over UDP -> check stealth ad/carrier filters first, then LRU cache, else TCP DNS-over-SOCKS5
        if (dstPort == 53 && socksPort > 0) {
            val query = packet.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            if (stealthAdBlockerEnabled || simShieldEnabled) {
                val domain = StealthAdBlocker.extractQueryDomain(query)
                if (domain != null) {
                    val carrierBlocked = simShieldEnabled && StealthAdBlocker.shouldBlockCarrierLeakDomain(domain)
                    val adBlocked = !carrierBlocked && stealthAdBlockerEnabled && StealthAdBlocker.shouldBlockAdDomain(domain)
                    if (carrierBlocked || adBlocked) {
                        val synthetic = StealthAdBlocker.buildBlockedDnsResponse(query)
                        if (synthetic != null) {
                            if (carrierBlocked) {
                                TunnelStateHolder.recordCarrierLeakBlocked(domain)
                            } else {
                                TunnelStateHolder.recordAdBlocked(domain)
                            }
                            writeUdpPacket(
                                srcIp = dstIp,
                                srcPort = dstPort,
                                dstIp = srcIp,
                                dstPort = srcPort,
                                payload = synthetic,
                            )
                            return
                        }
                    }
                }
            }
            if (enableDnsCache) {
                val cached = dnsCache.get(query)
                if (cached != null) {
                    TunnelStateHolder.recordDnsCacheHit()
                    writeUdpPacket(
                        srcIp = dstIp,
                        srcPort = dstPort,
                        dstIp = srcIp,
                        dstPort = srcPort,
                        payload = cached,
                    )
                    return
                }
            }

            val queryKey = buildDnsDedupeKey(query)
            scope.launch {
                val targetIp = ipToString(dstIp).ifBlank { dnsFallbackIp }
                val rawReply = if (queryKey != null) {
                    resolveDnsCoalesced(queryKey, targetIp, query)
                } else {
                    forwardDnsOverSocks5(targetIp, 53, query)
                        ?: forwardDnsOverSocks5(dnsFallbackIp, 53, query)
                } ?: return@launch

                // Restore caller's transaction ID in case another caller triggered the coalesced lookup
                val reply = rawReply.copyOf().also {
                    if (it.size >= 2) {
                        it[0] = query[0]
                        it[1] = query[1]
                    }
                }
                if (enableDnsCache) {
                    dnsCache.put(query, reply)
                }
                val udpPayload = if (reply.size > maxUdpPayload) {
                    buildTruncatedDnsResponse(query) ?: return@launch
                } else {
                    reply
                }
                writeUdpPacket(
                    srcIp = dstIp,
                    srcPort = dstPort,
                    dstIp = srcIp,
                    dstPort = srcPort,
                    payload = udpPayload,
                )
            }
            return
        }

        // Zero-leak guard: ONLY strict priority game UDP ports may bypass when explicitly enabled.
        if (protectUdpSocket != null && shouldBypassUdpForGame(dstPort, gameUdpDirectRelay)) {
            val payload = packet.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            val key = FlowKey(srcIp, srcPort, dstIp, dstPort)
            val session = getOrCreateUdpSession(key) ?: return
            session.send(payload)
        }
    }

    private val udpCreateLock = Any()

    private fun getOrCreateUdpSession(key: FlowKey): UdpSession? {
        udpSessions[key]?.let { return it }
        synchronized(udpCreateLock) {
            udpSessions[key]?.let { return it }
            if (udpSessions.size >= MAX_UDP_SESSIONS) return null
            val created = createUdpSession(key) ?: return null
            udpSessions[key] = created
            TunnelStateHolder.updateActiveUdpFlows(udpSessions.size)
            created.startLoops()
            return created
        }
    }

    private fun createUdpSession(key: FlowKey): UdpSession? {
        return try {
            val socket = DatagramSocket()
            if (protectUdpSocket?.invoke(socket) != true) {
                socket.close()
                return null
            }
            val isPriorityGame = isPriorityGamePort(key.dstPort)
            runCatching {
                socket.trafficClass = if (isPriorityGame) DSCP_EF_GAMING else IP_TOS_LOW_DELAY
            }
            socket.receiveBufferSize = SOCKET_BUFFER_BYTES
            socket.sendBufferSize = SOCKET_BUFFER_BYTES
            socket.soTimeout = 0
            val dstAddr = InetAddress.getByName(ipToString(key.dstIp))
            UdpSession(key, socket, dstAddr, isPriorityGame)
        } catch (_: Exception) {
            null
        }
    }

    private inner class UdpSession(
        private val key: FlowKey,
        private val socket: DatagramSocket,
        private val dstAddr: InetAddress,
        val isPriorityGame: Boolean,
    ) {
        @Volatile var lastActiveMs: Long = System.currentTimeMillis()
        private val closed = AtomicBoolean(false)
        private val sendQueue = Channel<ByteArray>(
            capacity = UDP_SEND_QUEUE_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        fun send(payload: ByteArray) {
            if (closed.get()) return
            lastActiveMs = System.currentTimeMillis()
            sendQueue.trySend(payload)
        }

        fun startLoops() {
            scope.launch {
                try {
                    for (payload in sendQueue) {
                        if (closed.get() || !running.get()) break
                        runCatching {
                            socket.send(DatagramPacket(payload, payload.size, dstAddr, key.dstPort))
                        }
                    }
                } catch (_: Exception) {
                    // closed
                }
            }

            scope.launch {
                val buf = ByteArray(2048)
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    while (!closed.get() && running.get()) {
                        socket.receive(pkt)
                        lastActiveMs = System.currentTimeMillis()
                        val data = buf.copyOfRange(0, pkt.length)
                        writeUdpPacket(
                            srcIp = key.dstIp,
                            srcPort = key.dstPort,
                            dstIp = key.srcIp,
                            dstPort = key.srcPort,
                            payload = data,
                        )
                    }
                } catch (_: Exception) {
                    // closed or evicted
                } finally {
                    close()
                }
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            sendQueue.close()
            udpSessions.remove(key)
            TunnelStateHolder.updateActiveUdpFlows(udpSessions.size)
            runCatching { socket.close() }
        }
    }

    private fun forwardDnsOverSocks5(dnsIp: String, dnsPort: Int, query: ByteArray): ByteArray? {
        return try {
            connectSocks5(dnsIp, dnsPort, timeoutMs = 2500).use { socket ->
                val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                out.writeShort(query.size)
                out.write(query)
                out.flush()
                val respLen = input.readUnsignedShort()
                if (respLen in 1..4096) {
                    val resp = ByteArray(respLen)
                    input.readFully(resp)
                    resp
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildDnsDedupeKey(query: ByteArray): String? {
        val domain = StealthAdBlocker.extractQueryDomain(query) ?: return null
        val qType = StealthAdBlocker.extractQueryType(query)
        return "$domain:$qType"
    }

    private suspend fun resolveDnsCoalesced(key: String, targetIp: String, query: ByteArray): ByteArray? {
        inFlightDns[key]?.let { existing ->
            return runCatching { existing.await() }.getOrNull()
        }
        val deferred = kotlinx.coroutines.CompletableDeferred<ByteArray?>()
        val prev = inFlightDns.putIfAbsent(key, deferred)
        if (prev != null) {
            return runCatching { prev.await() }.getOrNull()
        }
        return try {
            val res = forwardDnsOverSocks5(targetIp, 53, query)
                ?: forwardDnsOverSocks5(dnsFallbackIp, 53, query)
            deferred.complete(res)
            res
        } catch (e: Exception) {
            deferred.complete(null)
            null
        } finally {
            inFlightDns.remove(key, deferred)
        }
    }

    private fun handleTcp(packet: ByteArray, ihl: Int, totalLen: Int, srcIp: Int, dstIp: Int) {
        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)
        val seq = readU32(packet, ihl + 4)
        val ack = readU32(packet, ihl + 8)
        val dataOffset = ((packet[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffset < 20 || ihl + dataOffset > totalLen) return
        val flags = packet[ihl + 13].toInt() and 0xFF
        val rawWindow = readU16(packet, ihl + 14)
        val payloadOffset = ihl + dataOffset
        val payloadLen = totalLen - payloadOffset

        val key = FlowKey(srcIp, srcPort, dstIp, dstPort)
        val isSyn = (flags and FLAG_SYN) != 0
        val isAck = (flags and FLAG_ACK) != 0
        val isFin = (flags and FLAG_FIN) != 0
        val isRst = (flags and FLAG_RST) != 0

        if (isRst) {
            tcpSessions.remove(key)?.close(sendRst = false)
            return
        }

        val existing = tcpSessions[key]
        if (isSyn && !isAck) {
            if (existing != null) {
                existing.sendSynAck()
                return
            }
            if (tcpSessions.size >= MAX_CONCURRENT_SESSIONS) {
                sendTcpReset(dstIp, dstPort, srcIp, srcPort, 0L, (seq + 1L) and 0xFFFFFFFFL)
                return
            }
            val clientShift = parseTcpWindowScaleShift(packet, ihl + 20, ihl + dataOffset)
            val session = TcpSession(
                key = key,
                clientIsn = seq,
                clientRcvShift = clientShift ?: 0,
                clientSupportsWs = clientShift != null,
                initialClientWindow = rawWindow.coerceAtLeast(maxTcpPayload * 4),
            )
            tcpSessions[key] = session
            TunnelStateHolder.updateActiveTcpFlows(tcpSessions.size)
            session.startConnect()
            return
        }

        if (existing == null) {
            if (payloadLen > 0 || isFin) {
                val rstAck = (seq + payloadLen + if (isFin) 1L else 0L) and 0xFFFFFFFFL
                sendTcpReset(dstIp, dstPort, srcIp, srcPort, 0L, rstAck)
            }
            return
        }

        if (isAck) {
            existing.onClientAck(ack, rawWindow)
        }

        if (payloadLen > 0) {
            val data = packet.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            existing.onClientData(seq, data)
        }

        if (isFin) {
            existing.onClientFin((seq + payloadLen) and 0xFFFFFFFFL)
        }
    }

    private fun connectSocks5(dstHost: String, dstPort: Int, timeoutMs: Int = 5500): Socket {
        val socket = Socket()
        socket.tcpNoDelay = true
        runCatching { socket.trafficClass = IP_TOS_LOW_DELAY }
        socket.receiveBufferSize = SOCKET_BUFFER_BYTES
        socket.sendBufferSize = SOCKET_BUFFER_BYTES
        socket.soTimeout = timeoutMs
        socket.connect(InetSocketAddress(socksHost, socksPort), timeoutMs)

        val out = socket.getOutputStream()
        val input = socket.getInputStream()

        // Greeting: SOCKS5, 1 method, no-auth
        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greet = ByteArray(2)
        readFully(input, greet)
        if (greet[0] != 0x05.toByte() || greet[1] != 0x00.toByte()) {
            socket.close()
            throw IllegalStateException("SOCKS5 greeting rejected")
        }

        val addrBytes = InetAddress.getByName(dstHost).address
        val req = ByteArray(4 + addrBytes.size + 2)
        req[0] = 0x05
        req[1] = 0x01 // CONNECT
        req[2] = 0x00
        req[3] = if (addrBytes.size == 4) 0x01 else 0x04
        System.arraycopy(addrBytes, 0, req, 4, addrBytes.size)
        req[4 + addrBytes.size] = ((dstPort ushr 8) and 0xFF).toByte()
        req[5 + addrBytes.size] = (dstPort and 0xFF).toByte()
        out.write(req)
        out.flush()

        val respHead = ByteArray(4)
        readFully(input, respHead)
        if (respHead[0] != 0x05.toByte() || respHead[1] != 0x00.toByte()) {
            socket.close()
            throw IllegalStateException("SOCKS5 connect failed: ${respHead[1].toInt() and 0xFF}")
        }
        val skipLen = when (respHead[3].toInt() and 0xFF) {
            0x01 -> 4 + 2
            0x04 -> 16 + 2
            0x03 -> (input.read().coerceAtLeast(0)) + 2
            else -> 0
        }
        if (skipLen > 0) {
            readFully(input, ByteArray(skipLen))
        }
        socket.soTimeout = 0
        return socket
    }

    private suspend fun connectSocks5WithRetry(dstHost: String, dstPort: Int): Socket {
        val attempts = 1 + maxConnectRetries.coerceIn(0, 3)
        var lastError: Exception? = null
        for (attempt in 0 until attempts) {
            if (!running.get()) throw IllegalStateException("Bridge stopped")
            try {
                val timeoutMs = if (attempt == 0) 5500 else 4500
                return connectSocks5(dstHost, dstPort, timeoutMs = timeoutMs)
            } catch (e: Exception) {
                lastError = e
                if (attempt + 1 < attempts && running.get()) {
                    onTcpFlowRetry?.invoke()
                    val backoffMs = 80L + (attempt * 80L) + ((System.nanoTime() and 0x1FL))
                    kotlinx.coroutines.delay(backoffMs)
                }
            }
        }
        throw lastError ?: IllegalStateException("SOCKS5 pool connect failed")
    }

    private fun readFully(input: java.io.InputStream, buf: ByteArray) {
        var offset = 0
        while (offset < buf.size) {
            val n = input.read(buf, offset, buf.size - offset)
            if (n <= 0) throw IllegalStateException("Unexpected EOF")
            offset += n
        }
    }

    private inner class TcpSession(
        private val key: FlowKey,
        clientIsn: Long,
        private val clientRcvShift: Int,
        private val clientSupportsWs: Boolean,
        initialClientWindow: Int,
    ) {
        private val serverIsn = (System.nanoTime() and 0x7FFFFFFFL)
        @Volatile private var mySeq = serverIsn
        @Volatile private var clientAck = (clientIsn + 1L) and 0xFFFFFFFFL
        @Volatile private var clientRemoteAck = serverIsn
        @Volatile private var clientWindowBytes = initialClientWindow
        @Volatile private var lastAdvertisedWinBytes = if (clientSupportsWs) SCALED_MAX_WINDOW else UNSCALED_MAX_WINDOW
        @Volatile private var remoteSocket: Socket? = null
        @Volatile private var closed = false
        @Volatile private var connected = false
        @Volatile private var clientFinSent = false
        @Volatile private var pendingFinSeq: Long? = null

        private val ackLock = Object()
        private val rxLock = Any()
        private val outOfOrder = TreeMap<Long, ByteArray> { a, b -> seqDiff(a, b) }
        private val pendingWriteBytes = AtomicInteger(0)
        private val writeQueue = Channel<WriteOp>(Channel.UNLIMITED)
        private var writerJob: Job? = null

        private fun availableWindowBytes(): Int {
            val maxWin = if (clientSupportsWs) SCALED_MAX_WINDOW else UNSCALED_MAX_WINDOW
            return (maxWin - pendingWriteBytes.get()).coerceIn(0, maxWin)
        }

        private fun computeWindowHeaderValue(): Int {
            val avail = availableWindowBytes()
            lastAdvertisedWinBytes = avail
            val shift = if (clientSupportsWs) WINDOW_SCALE_SHIFT else 0
            return (avail ushr shift).coerceIn(0, 65535)
        }

        fun onClientAck(ack: Long, rawWindow: Int) {
            if (closed) return
            val scaledWin = if (clientSupportsWs) {
                (rawWindow shl clientRcvShift).coerceAtLeast(0)
            } else {
                rawWindow
            }
            var advanced = false
            synchronized(ackLock) {
                if (seqDiff(ack, clientRemoteAck) >= 0 && seqDiff(ack, mySeq) <= 0) {
                    if (ack != clientRemoteAck || scaledWin != clientWindowBytes) {
                        clientRemoteAck = ack
                        clientWindowBytes = scaledWin
                        advanced = true
                    }
                } else if (scaledWin != clientWindowBytes) {
                    clientWindowBytes = scaledWin
                    advanced = true
                }
                if (advanced) {
                    ackLock.notifyAll()
                }
            }
        }

        private fun waitForSendWindowIfNeeded() {
            var waitedTotalMs = 0L
            while (!closed && running.get()) {
                val peerAck = clientRemoteAck
                val peerWin = clientWindowBytes
                // Before handshake ACK completes, allow SYN-ACK flow without blocking
                if (peerAck == serverIsn) return
                val inFlight = seqDiff(mySeq, peerAck).coerceAtLeast(0)
                if (peerWin > 0 && inFlight < peerWin) return
                if (waitedTotalMs >= 400L) return
                synchronized(ackLock) {
                    val ackNow = clientRemoteAck
                    val winNow = clientWindowBytes
                    val inFlightNow = seqDiff(mySeq, ackNow).coerceAtLeast(0)
                    if (closed || !running.get() || (winNow > 0 && inFlightNow < winNow)) return
                    runCatching { ackLock.wait(20L) }
                }
                waitedTotalMs += 20L
            }
        }

        fun startConnect() {
            scope.launch {
                val readBuf = acquireRelayBuffer()
                try {
                    val dstHost = ipToString(key.dstIp)
                    val sock = connectSocks5WithRetry(dstHost, key.dstPort)
                    if (closed) {
                        sock.close()
                        return@launch
                    }
                    remoteSocket = sock
                    connected = true
                    onTcpFlowSuccess?.invoke()
                    sendSynAck()

                    val remoteOut = sock.getOutputStream()
                    // Single strictly ordered FIFO writer coroutine with batch flush coalescing + window-update ACK
                    writerJob = scope.launch {
                        try {
                            for (firstOp in writeQueue) {
                                if (closed || !running.get()) break
                                val maxWin = if (clientSupportsWs) SCALED_MAX_WINDOW else UNSCALED_MAX_WINDOW
                                val wasConstrained = lastAdvertisedWinBytes < (maxWin / 2)
                                var wroteData = false
                                var finOp = false
                                when (firstOp) {
                                    is WriteOp.Data -> {
                                        remoteOut.write(firstOp.bytes)
                                        pendingWriteBytes.addAndGet(-firstOp.bytes.size)
                                        wroteData = true
                                    }
                                    WriteOp.Fin -> finOp = true
                                }
                                // Coalesce all immediately queued segments before a single flush()
                                while (!closed && running.get()) {
                                    val nextOp = writeQueue.tryReceive().getOrNull() ?: break
                                    when (nextOp) {
                                        is WriteOp.Data -> {
                                            remoteOut.write(nextOp.bytes)
                                            pendingWriteBytes.addAndGet(-nextOp.bytes.size)
                                            wroteData = true
                                        }
                                        WriteOp.Fin -> finOp = true
                                    }
                                }
                                if (wroteData) {
                                    remoteOut.flush()
                                    if (!closed && !finOp && wasConstrained && availableWindowBytes() >= (maxWin * 3) / 4) {
                                        writeTcpPacketSlice(
                                            srcIp = key.dstIp,
                                            srcPort = key.dstPort,
                                            dstIp = key.srcIp,
                                            dstPort = key.srcPort,
                                            seq = mySeq,
                                            ack = clientAck,
                                            flags = FLAG_ACK,
                                            window = computeWindowHeaderValue(),
                                            payload = null,
                                            payloadOffset = 0,
                                            payloadLen = 0,
                                        )
                                    }
                                }
                                if (finOp) {
                                    // Proper TCP half-close: stop writing upstream while letting server response drain!
                                    runCatching { sock.shutdownOutput() }
                                    break
                                }
                            }
                        } catch (_: Exception) {
                            close(sendRst = true)
                        }
                    }

                    // Relay remote -> TUN in MSS-sized chunks paced against Android's TCP receive window
                    val remoteIn = sock.getInputStream()
                    while (!closed && running.get()) {
                        val n = remoteIn.read(readBuf)
                        if (n < 0) break
                        if (n == 0) continue
                        var off = 0
                        while (off < n && !closed) {
                            waitForSendWindowIfNeeded()
                            if (closed || !running.get()) break
                            val chunkLen = minOf(maxTcpPayload, n - off)
                            val isLast = (off + chunkLen) >= n
                            val seqNow = mySeq
                            mySeq = (seqNow + chunkLen) and 0xFFFFFFFFL
                            writeTcpPacketSlice(
                                srcIp = key.dstIp,
                                srcPort = key.dstPort,
                                dstIp = key.srcIp,
                                dstPort = key.srcPort,
                                seq = seqNow,
                                ack = clientAck,
                                flags = if (isLast) (FLAG_ACK or FLAG_PSH) else FLAG_ACK,
                                window = computeWindowHeaderValue(),
                                payload = readBuf,
                                payloadOffset = off,
                                payloadLen = chunkLen,
                            )
                            off += chunkLen
                        }
                    }
                    if (!closed) {
                        val finSeq = mySeq
                        mySeq = (finSeq + 1L) and 0xFFFFFFFFL
                        writeTcpPacketSlice(
                            srcIp = key.dstIp,
                            srcPort = key.dstPort,
                            dstIp = key.srcIp,
                            dstPort = key.srcPort,
                            seq = finSeq,
                            ack = clientAck,
                            flags = FLAG_FIN or FLAG_ACK,
                            window = computeWindowHeaderValue(),
                            payload = null,
                            payloadOffset = 0,
                            payloadLen = 0,
                        )
                        close(sendRst = false)
                    }
                } catch (_: Exception) {
                    if (!connected) onTcpFlowFailure?.invoke()
                    close(sendRst = true)
                } finally {
                    releaseRelayBuffer(readBuf)
                    tcpSessions.remove(key)
                    TunnelStateHolder.updateActiveTcpFlows(tcpSessions.size)
                    runCatching { remoteSocket?.close() }
                }
            }
        }

        fun sendSynAck() {
            val expectedPostSynSeq = (serverIsn + 1L) and 0xFFFFFFFFL
            if (mySeq == serverIsn) {
                mySeq = expectedPostSynSeq
            }
            writeTcpPacketSlice(
                srcIp = key.dstIp,
                srcPort = key.dstPort,
                dstIp = key.srcIp,
                dstPort = key.srcPort,
                seq = serverIsn,
                ack = clientAck,
                flags = FLAG_SYN or FLAG_ACK,
                // RFC 1323: SYN/SYN-ACK window field itself is ALWAYS unscaled (65535)
                window = UNSCALED_MAX_WINDOW,
                payload = null,
                payloadOffset = 0,
                payloadLen = 0,
                includeMssOption = true,
                includeWindowScale = clientSupportsWs,
            )
        }

        private fun enqueueClientBytes(bytes: ByteArray) {
            if (closed || bytes.isEmpty()) return
            pendingWriteBytes.addAndGet(bytes.size)
            writeQueue.trySend(WriteOp.Data(bytes))
        }

        fun onClientData(seq: Long, data: ByteArray) {
            if (closed || data.isEmpty()) return
            var ackToSend = false
            synchronized(rxLock) {
                if (closed) return
                val diff = seqDiff(seq, clientAck)
                when {
                    diff == 0 -> {
                        enqueueClientBytes(data)
                        clientAck = (clientAck + data.size) and 0xFFFFFFFFL
                        drainContiguousOutOfOrderLocked()
                        ackToSend = true
                    }
                    diff < 0 -> {
                        val overlap = -diff
                        if (overlap < data.size) {
                            val fresh = data.copyOfRange(overlap, data.size)
                            enqueueClientBytes(fresh)
                            clientAck = (clientAck + fresh.size) and 0xFFFFFFFFL
                            drainContiguousOutOfOrderLocked()
                        }
                        ackToSend = true
                    }
                    diff in 1..SCALED_MAX_WINDOW -> {
                        if (outOfOrder.size < MAX_OOO_SEGMENTS && !outOfOrder.containsKey(seq)) {
                            outOfOrder[seq] = data
                        }
                        // Duplicate ACK triggers immediate Fast Retransmit instead of 300ms+ RTO stall
                        ackToSend = true
                    }
                    else -> ackToSend = true
                }
                checkPendingFinLocked()
            }
            if (ackToSend && !closed) {
                writeTcpPacketSlice(
                    srcIp = key.dstIp,
                    srcPort = key.dstPort,
                    dstIp = key.srcIp,
                    dstPort = key.srcPort,
                    seq = mySeq,
                    ack = clientAck,
                    flags = FLAG_ACK,
                    window = computeWindowHeaderValue(),
                    payload = null,
                    payloadOffset = 0,
                    payloadLen = 0,
                )
            }
        }

        private fun drainContiguousOutOfOrderLocked() {
            while (outOfOrder.isNotEmpty()) {
                val firstKey = outOfOrder.firstKey()
                val diff = seqDiff(firstKey, clientAck)
                if (diff > 0) break
                val seg = outOfOrder.remove(firstKey) ?: break
                if (diff == 0) {
                    enqueueClientBytes(seg)
                    clientAck = (clientAck + seg.size) and 0xFFFFFFFFL
                } else {
                    val overlap = -diff
                    if (overlap < seg.size) {
                        val fresh = seg.copyOfRange(overlap, seg.size)
                        enqueueClientBytes(fresh)
                        clientAck = (clientAck + fresh.size) and 0xFFFFFFFFL
                    }
                }
            }
        }

        private fun checkPendingFinLocked() {
            val finSeq = pendingFinSeq ?: return
            if (!clientFinSent && seqDiff(finSeq, clientAck) <= 0) {
                clientFinSent = true
                pendingFinSeq = null
                clientAck = (finSeq + 1L) and 0xFFFFFFFFL
                writeQueue.trySend(WriteOp.Fin)
                writeTcpPacketSlice(
                    srcIp = key.dstIp,
                    srcPort = key.dstPort,
                    dstIp = key.srcIp,
                    dstPort = key.srcPort,
                    seq = mySeq,
                    ack = clientAck,
                    flags = FLAG_ACK,
                    window = computeWindowHeaderValue(),
                    payload = null,
                    payloadOffset = 0,
                    payloadLen = 0,
                )
            }
        }

        fun onClientFin(finEndSeq: Long) {
            if (closed) return
            synchronized(rxLock) {
                if (closed || clientFinSent) return
                pendingFinSeq = finEndSeq
                checkPendingFinLocked()
            }
        }

        fun close(sendRst: Boolean) {
            if (closed) return
            closed = true
            tcpSessions.remove(key)
            TunnelStateHolder.updateActiveTcpFlows(tcpSessions.size)
            writeQueue.close()
            writerJob?.cancel()
            synchronized(ackLock) { ackLock.notifyAll() }
            synchronized(rxLock) { outOfOrder.clear() }
            if (sendRst) {
                sendTcpReset(key.dstIp, key.dstPort, key.srcIp, key.srcPort, mySeq, clientAck)
            }
            runCatching { remoteSocket?.close() }
        }
    }

    private fun sendTcpReset(srcIp: Int, srcPort: Int, dstIp: Int, dstPort: Int, seq: Long, ack: Long) {
        writeTcpPacketSlice(srcIp, srcPort, dstIp, dstPort, seq, ack, FLAG_RST or FLAG_ACK, 0, null, 0, 0)
    }

    private fun writeUdpPacket(srcIp: Int, srcPort: Int, dstIp: Int, dstPort: Int, payload: ByteArray) {
        val ipHeaderLen = 20
        val udpHeaderLen = 8
        val totalLen = ipHeaderLen + udpHeaderLen + payload.size
        synchronized(writeLock) {
            if (!running.get()) return
            val pkt = if (totalLen <= txPacketBuf.size) txPacketBuf else ByteArray(totalLen)
            writeIpv4Header(pkt, totalLen, PROTO_UDP, srcIp, dstIp)
            writeU16(pkt, ipHeaderLen, srcPort)
            writeU16(pkt, ipHeaderLen + 2, dstPort)
            writeU16(pkt, ipHeaderLen + 4, udpHeaderLen + payload.size)
            writeU16(pkt, ipHeaderLen + 6, 0)
            System.arraycopy(payload, 0, pkt, ipHeaderLen + udpHeaderLen, payload.size)
            val udpChecksum = computeTransportChecksum(pkt, srcIp, dstIp, PROTO_UDP, ipHeaderLen, udpHeaderLen + payload.size)
            writeU16(pkt, ipHeaderLen + 6, if (udpChecksum == 0) 0xFFFF else udpChecksum)
            runCatching { tunOut.write(pkt, 0, totalLen) }
        }
    }

    private fun writeTcpPacketSlice(
        srcIp: Int,
        srcPort: Int,
        dstIp: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
        window: Int,
        payload: ByteArray?,
        payloadOffset: Int,
        payloadLen: Int,
        includeMssOption: Boolean = false,
        includeWindowScale: Boolean = false,
    ) {
        val ipHeaderLen = 20
        val tcpHeaderLen = when {
            includeMssOption && includeWindowScale -> 28 // MSS (4) + NOP (1) + WS (3)
            includeMssOption -> 24
            else -> 20
        }
        val totalLen = ipHeaderLen + tcpHeaderLen + payloadLen
        synchronized(writeLock) {
            if (!running.get()) return
            val pkt = if (totalLen <= txPacketBuf.size) txPacketBuf else ByteArray(totalLen)

            writeIpv4Header(pkt, totalLen, PROTO_TCP, srcIp, dstIp)
            writeU16(pkt, ipHeaderLen, srcPort)
            writeU16(pkt, ipHeaderLen + 2, dstPort)
            writeU32(pkt, ipHeaderLen + 4, seq)
            writeU32(pkt, ipHeaderLen + 8, ack)
            pkt[ipHeaderLen + 12] = ((tcpHeaderLen / 4) shl 4).toByte()
            pkt[ipHeaderLen + 13] = (flags and 0xFF).toByte()
            writeU16(pkt, ipHeaderLen + 14, window.coerceIn(0, 65535))
            writeU16(pkt, ipHeaderLen + 16, 0)
            writeU16(pkt, ipHeaderLen + 18, 0)
            if (includeMssOption) {
                pkt[ipHeaderLen + 20] = 0x02 // MSS
                pkt[ipHeaderLen + 21] = 0x04
                writeU16(pkt, ipHeaderLen + 22, maxTcpPayload)
                if (includeWindowScale) {
                    pkt[ipHeaderLen + 24] = 0x01 // NOP
                    pkt[ipHeaderLen + 25] = 0x03 // Window Scale
                    pkt[ipHeaderLen + 26] = 0x03
                    pkt[ipHeaderLen + 27] = WINDOW_SCALE_SHIFT.toByte()
                }
            }
            if (payload != null && payloadLen > 0) {
                System.arraycopy(payload, payloadOffset, pkt, ipHeaderLen + tcpHeaderLen, payloadLen)
            }
            val checksum = computeTransportChecksum(pkt, srcIp, dstIp, PROTO_TCP, ipHeaderLen, tcpHeaderLen + payloadLen)
            writeU16(pkt, ipHeaderLen + 16, checksum)
            runCatching { tunOut.write(pkt, 0, totalLen) }
        }
    }

    private fun writeIpv4Header(pkt: ByteArray, totalLen: Int, proto: Int, srcIp: Int, dstIp: Int) {
        pkt[0] = 0x45
        pkt[1] = IP_TOS_LOW_DELAY.toByte()
        writeU16(pkt, 2, totalLen)
        writeU16(pkt, 4, ipIdCounter.getAndIncrement() and 0xFFFF)
        writeU16(pkt, 6, 0x4000)
        pkt[8] = 64
        pkt[9] = proto.toByte()
        writeU16(pkt, 10, 0)
        writeI32(pkt, 12, srcIp)
        writeI32(pkt, 16, dstIp)
        val csum = computeChecksum(pkt, 0, 20)
        writeU16(pkt, 10, csum)
    }

    private fun computeChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) sum += (data[i].toInt() and 0xFF) shl 8
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFFL) + (sum ushr 16)
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun computeTransportChecksum(
        pkt: ByteArray,
        srcIp: Int,
        dstIp: Int,
        proto: Int,
        transportOffset: Int,
        transportLen: Int,
    ): Int {
        var sum = 0L
        sum += (srcIp ushr 16) and 0xFFFF
        sum += srcIp and 0xFFFF
        sum += (dstIp ushr 16) and 0xFFFF
        sum += dstIp and 0xFFFF
        sum += proto and 0xFF
        sum += transportLen and 0xFFFF

        var i = transportOffset
        val end = transportOffset + transportLen
        while (i + 1 < end) {
            sum += ((pkt[i].toInt() and 0xFF) shl 8) or (pkt[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) sum += (pkt[i].toInt() and 0xFF) shl 8
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFFL) + (sum ushr 16)
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun computeIpv6TransportChecksum(
        pkt: ByteArray,
        nextHeader: Int,
        transportOffset: Int,
        transportLen: Int,
    ): Int {
        var sum = 0L
        // src IPv6 (bytes 8..23) + dst IPv6 (bytes 24..39)
        var addrIdx = 8
        while (addrIdx < 40) {
            sum += ((pkt[addrIdx].toInt() and 0xFF) shl 8) or (pkt[addrIdx + 1].toInt() and 0xFF)
            addrIdx += 2
        }
        sum += (transportLen ushr 16) and 0xFFFF
        sum += transportLen and 0xFFFF
        sum += nextHeader and 0xFF

        var i = transportOffset
        val end = transportOffset + transportLen
        while (i + 1 < end) {
            sum += ((pkt[i].toInt() and 0xFF) shl 8) or (pkt[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) sum += (pkt[i].toInt() and 0xFF) shl 8
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFFL) + (sum ushr 16)
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun readU16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun readU32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or
            ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or
            (b[off + 3].toLong() and 0xFF)

    private fun readI32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun writeU16(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 8) and 0xFF).toByte()
        b[off + 1] = (v and 0xFF).toByte()
    }

    private fun writeU32(b: ByteArray, off: Int, v: Long) {
        b[off] = ((v ushr 24) and 0xFF).toByte()
        b[off + 1] = ((v ushr 16) and 0xFF).toByte()
        b[off + 2] = ((v ushr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }

    private fun writeI32(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 24) and 0xFF).toByte()
        b[off + 1] = ((v ushr 16) and 0xFF).toByte()
        b[off + 2] = ((v ushr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }

    private fun ipToString(ip: Int): String =
        "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"
}
