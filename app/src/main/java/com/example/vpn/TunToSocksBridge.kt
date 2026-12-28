package com.example.vpn

import android.os.ParcelFileDescriptor
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Turbo pure-Kotlin IPv4 TUN-to-SOCKS5 + Native Gaming UDP Bridge (v3).
 *
 * Optimizations inspired by GearUP Booster, WireGuard, Mullvad, and high-speed tun2socks:
 * - Native protected UDP-over-UDP fast-path with DSCP EF (0xB8) QoS — ZERO TCP-over-TCP lag for games!
 * - Dedicated high-priority reader thread (reduced scheduling jitter)
 * - Recycled buffer pool (minimizes GC pauses on heavy downloads/uploads)
 * - 256KB TCP/UDP socket buffers + TCP_NODELAY + IPTOS_LOWDELAY
 * - Adaptive MTU & MSS clamping to eliminate mobile packet fragmentation
 * - 256-entry in-memory TTL DNS cache upgrading misses to leak-free TCP DNS-over-SOCKS5
 */
class TunToSocksBridge(
    private val tunFd: ParcelFileDescriptor,
    private val socksHost: String = "127.0.0.1",
    private val socksPort: Int,
    private val dnsFallbackIp: String = "1.1.1.1",
    private val mtu: Int = 1360,
    private val enableDnsCache: Boolean = true,
    private val gameUdpDirectRelay: Boolean = true,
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
    private val tcpSessions = ConcurrentHashMap<FlowKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<FlowKey, UdpSession>()
    private val ipIdCounter = AtomicInteger(1)
    private val dnsCache = DnsResponseCache(maxEntries = 256)
    private val payloadBufferPool = ConcurrentLinkedQueue<ByteArray>()
    private var readerThread: Thread? = null
    private lateinit var tunOut: FileOutputStream

    private val clampedMtu = mtu.coerceIn(1280, 1500)
    private val maxTcpPayload = (clampedMtu - 40).coerceIn(1200, 1460)

    companion object {
        private const val SOCKET_BUFFER_BYTES = 256 * 1024 // 256KB BDP window
        private const val IP_TOS_LOW_DELAY = 0x10
        private const val DSCP_EF_GAMING = 0xB8 // Expedited Forwarding for real-time game UDP
        private const val PROTO_TCP = 6
        private const val PROTO_UDP = 17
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
        private const val RELAY_CHUNK_SIZE = 16 * 1024

        /**
         * Identifies real-time UDP port ranges for priority games (PUBG Mobile & Wild Rift).
         * Matches receive DSCP EF (0xB8) QoS marking, ordered FIFO delivery, and 120s NAT keepalive.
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
         * Dropping those UDP packets forces browsers and apps like ChatGPT to fall back
         * cleanly to encrypted TCP inside the Psiphon tunnel with 0% IP leak.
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
    }

    private data class FlowKey(
        val srcIp: Int,
        val srcPort: Int,
        val dstIp: Int,
        val dstPort: Int,
    )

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
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_MORE_FAVORABLE * 4) }
            val buffer = ByteArray(clampedMtu.coerceAtLeast(1500))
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
        TunnelStateHolder.updateActiveUdpFlows(0)
        TunnelStateHolder.updateActiveTcpFlows(0)
        dnsCache.clear()
        payloadBufferPool.clear()
        scope.cancel()
    }

    private fun handlePacket(packet: ByteArray, length: Int) {
        val version = (packet[0].toInt() ushr 4) and 0x0F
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

            scope.launch {
                val targetIp = ipToString(dstIp).ifBlank { dnsFallbackIp }
                val reply = forwardDnsOverSocks5(targetIp, 53, query)
                    ?: forwardDnsOverSocks5(dnsFallbackIp, 53, query)
                    ?: return@launch
                if (enableDnsCache) {
                    dnsCache.put(query, reply)
                }
                writeUdpPacket(
                    srcIp = dstIp,
                    srcPort = dstPort,
                    dstIp = srcIp,
                    dstPort = srcPort,
                    payload = reply,
                )
            }
            return
        }

        // Zero-leak guard: ONLY strict priority game UDP ports may bypass via protected socket.
        // QUIC/443, HTTP/80, WebRTC/STUN, and all other non-game UDP are dropped so apps
        // (ChatGPT, Chrome, YouTube, etc.) stay 100% locked inside the encrypted TCP tunnel.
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
        // Bounded FIFO channel guarantees strict packet order (no bullet/skillshot reordering)
        // and drops oldest stale packets instead of adding bufferbloat lag.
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
            // Single FIFO sender coroutine per game UDP flow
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

            // Receiver coroutine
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
            connectSocks5(dnsIp, dnsPort, timeoutMs = 4000).use { socket ->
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

    private fun handleTcp(packet: ByteArray, ihl: Int, totalLen: Int, srcIp: Int, dstIp: Int) {
        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)
        val seq = readU32(packet, ihl + 4)
        val dataOffset = ((packet[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffset < 20 || ihl + dataOffset > totalLen) return
        val flags = packet[ihl + 13].toInt() and 0xFF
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
                sendTcpReset(dstIp, dstPort, srcIp, srcPort, 0L, seq + 1)
                return
            }
            val session = TcpSession(key, clientIsn = seq)
            tcpSessions[key] = session
            TunnelStateHolder.updateActiveTcpFlows(tcpSessions.size)
            session.startConnect()
            return
        }

        if (existing == null) {
            if (payloadLen > 0 || isFin) {
                sendTcpReset(dstIp, dstPort, srcIp, srcPort, 0L, seq + payloadLen + if (isFin) 1 else 0)
            }
            return
        }

        if (payloadLen > 0) {
            val data = packet.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            existing.onClientData(seq, data)
        }

        if (isFin) {
            existing.onClientFin(seq + payloadLen)
        }
    }

    private fun connectSocks5(dstHost: String, dstPort: Int, timeoutMs: Int = 7000): Socket {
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

    /**
     * Retries transient SOCKS5 upstream failures so psiphon-tunnel-core can transparently
     * route the retried stream onto another healthy tunnel in the multi-connection pool.
     */
    private suspend fun connectSocks5WithRetry(dstHost: String, dstPort: Int): Socket {
        val attempts = 1 + maxConnectRetries.coerceIn(0, 3)
        var lastError: Exception? = null
        for (attempt in 0 until attempts) {
            if (!running.get()) throw IllegalStateException("Bridge stopped")
            try {
                val timeoutMs = if (attempt == 0) 6500 else 5000
                return connectSocks5(dstHost, dstPort, timeoutMs = timeoutMs)
            } catch (e: Exception) {
                lastError = e
                if (attempt + 1 < attempts && running.get()) {
                    onTcpFlowRetry?.invoke()
                    val backoffMs = 120L + (attempt * 100L) + ((System.nanoTime() and 0x3FL))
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
    ) {
        private val serverIsn = (System.nanoTime() and 0x7FFFFFFFL)
        @Volatile private var mySeq = serverIsn
        @Volatile private var clientAck = (clientIsn + 1L) and 0xFFFFFFFFL
        @Volatile private var remoteSocket: Socket? = null
        @Volatile private var closed = false
        @Volatile private var connected = false
        private val pendingClientBytes = ArrayDeque<ByteArray>()
        private val pendingLock = Any()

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
                    synchronized(pendingLock) {
                        while (pendingClientBytes.isNotEmpty()) {
                            remoteOut.write(pendingClientBytes.removeFirst())
                        }
                        remoteOut.flush()
                    }

                    // Relay remote -> TUN in MSS-sized chunks using pooled buffer
                    val remoteIn = sock.getInputStream()
                    while (!closed && running.get()) {
                        val n = remoteIn.read(readBuf)
                        if (n < 0) break
                        if (n == 0) continue
                        var off = 0
                        while (off < n && !closed) {
                            val chunkLen = minOf(maxTcpPayload, n - off)
                            val isLast = (off + chunkLen) >= n
                            writeTcpPacketSlice(
                                srcIp = key.dstIp,
                                srcPort = key.dstPort,
                                dstIp = key.srcIp,
                                dstPort = key.srcPort,
                                seq = mySeq,
                                ack = clientAck,
                                flags = if (isLast) (FLAG_ACK or FLAG_PSH) else FLAG_ACK,
                                payload = readBuf,
                                payloadOffset = off,
                                payloadLen = chunkLen,
                            )
                            mySeq = (mySeq + chunkLen) and 0xFFFFFFFFL
                            off += chunkLen
                        }
                    }
                    if (!closed) {
                        writeTcpPacketSlice(
                            srcIp = key.dstIp,
                            srcPort = key.dstPort,
                            dstIp = key.srcIp,
                            dstPort = key.srcPort,
                            seq = mySeq,
                            ack = clientAck,
                            flags = FLAG_FIN or FLAG_ACK,
                            payload = null,
                            payloadOffset = 0,
                            payloadLen = 0,
                        )
                        mySeq = (mySeq + 1L) and 0xFFFFFFFFL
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
            writeTcpPacketSlice(
                srcIp = key.dstIp,
                srcPort = key.dstPort,
                dstIp = key.srcIp,
                dstPort = key.srcPort,
                seq = serverIsn,
                ack = clientAck,
                flags = FLAG_SYN or FLAG_ACK,
                payload = null,
                payloadOffset = 0,
                payloadLen = 0,
                includeMssOption = true,
            )
            mySeq = (serverIsn + 1L) and 0xFFFFFFFFL
        }

        fun onClientData(seq: Long, data: ByteArray) {
            if (closed) return
            val expected = clientAck
            if (seq != expected) {
                writeTcpPacketSlice(
                    srcIp = key.dstIp,
                    srcPort = key.dstPort,
                    dstIp = key.srcIp,
                    dstPort = key.srcPort,
                    seq = mySeq,
                    ack = clientAck,
                    flags = FLAG_ACK,
                    payload = null,
                    payloadOffset = 0,
                    payloadLen = 0,
                )
                return
            }
            clientAck = (clientAck + data.size) and 0xFFFFFFFFL
            writeTcpPacketSlice(
                srcIp = key.dstIp,
                srcPort = key.dstPort,
                dstIp = key.srcIp,
                dstPort = key.srcPort,
                seq = mySeq,
                ack = clientAck,
                flags = FLAG_ACK,
                payload = null,
                payloadOffset = 0,
                payloadLen = 0,
            )

            scope.launch {
                try {
                    val sock = remoteSocket
                    if (connected && sock != null) {
                        val out = sock.getOutputStream()
                        synchronized(pendingLock) {
                            out.write(data)
                            out.flush()
                        }
                    } else {
                        synchronized(pendingLock) {
                            pendingClientBytes.addLast(data)
                        }
                    }
                } catch (_: Exception) {
                    close(sendRst = true)
                }
            }
        }

        fun onClientFin(finEndSeq: Long) {
            if (closed) return
            clientAck = (finEndSeq + 1L) and 0xFFFFFFFFL
            writeTcpPacketSlice(
                srcIp = key.dstIp,
                srcPort = key.dstPort,
                dstIp = key.srcIp,
                dstPort = key.srcPort,
                seq = mySeq,
                ack = clientAck,
                flags = FLAG_ACK,
                payload = null,
                payloadOffset = 0,
                payloadLen = 0,
            )
            runCatching { remoteSocket?.shutdownOutput() }
            close(sendRst = false)
        }

        fun close(sendRst: Boolean) {
            if (closed) return
            closed = true
            tcpSessions.remove(key)
            TunnelStateHolder.updateActiveTcpFlows(tcpSessions.size)
            if (sendRst) {
                sendTcpReset(key.dstIp, key.dstPort, key.srcIp, key.srcPort, mySeq, clientAck)
            }
            runCatching { remoteSocket?.close() }
        }
    }

    private fun sendTcpReset(srcIp: Int, srcPort: Int, dstIp: Int, dstPort: Int, seq: Long, ack: Long) {
        writeTcpPacketSlice(srcIp, srcPort, dstIp, dstPort, seq, ack, FLAG_RST or FLAG_ACK, null, 0, 0)
    }

    private fun writeUdpPacket(srcIp: Int, srcPort: Int, dstIp: Int, dstPort: Int, payload: ByteArray) {
        val ipHeaderLen = 20
        val udpHeaderLen = 8
        val totalLen = ipHeaderLen + udpHeaderLen + payload.size
        val pkt = ByteArray(totalLen)
        writeIpv4Header(pkt, totalLen, PROTO_UDP, srcIp, dstIp)
        writeU16(pkt, ipHeaderLen, srcPort)
        writeU16(pkt, ipHeaderLen + 2, dstPort)
        writeU16(pkt, ipHeaderLen + 4, udpHeaderLen + payload.size)
        writeU16(pkt, ipHeaderLen + 6, 0)
        System.arraycopy(payload, 0, pkt, ipHeaderLen + udpHeaderLen, payload.size)
        val udpChecksum = computeTransportChecksum(pkt, srcIp, dstIp, PROTO_UDP, ipHeaderLen, udpHeaderLen + payload.size)
        writeU16(pkt, ipHeaderLen + 6, if (udpChecksum == 0) 0xFFFF else udpChecksum)
        writeToTun(pkt)
    }

    private fun writeTcpPacketSlice(
        srcIp: Int,
        srcPort: Int,
        dstIp: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
        payload: ByteArray?,
        payloadOffset: Int,
        payloadLen: Int,
        includeMssOption: Boolean = false,
    ) {
        val ipHeaderLen = 20
        val tcpHeaderLen = if (includeMssOption) 24 else 20
        val totalLen = ipHeaderLen + tcpHeaderLen + payloadLen
        val pkt = ByteArray(totalLen)

        writeIpv4Header(pkt, totalLen, PROTO_TCP, srcIp, dstIp)
        writeU16(pkt, ipHeaderLen, srcPort)
        writeU16(pkt, ipHeaderLen + 2, dstPort)
        writeU32(pkt, ipHeaderLen + 4, seq)
        writeU32(pkt, ipHeaderLen + 8, ack)
        pkt[ipHeaderLen + 12] = ((tcpHeaderLen / 4) shl 4).toByte()
        pkt[ipHeaderLen + 13] = (flags and 0xFF).toByte()
        writeU16(pkt, ipHeaderLen + 14, 65535)
        writeU16(pkt, ipHeaderLen + 16, 0)
        writeU16(pkt, ipHeaderLen + 18, 0)
        if (includeMssOption) {
            pkt[ipHeaderLen + 20] = 0x02 // MSS
            pkt[ipHeaderLen + 21] = 0x04
            writeU16(pkt, ipHeaderLen + 22, maxTcpPayload)
        }
        if (payload != null && payloadLen > 0) {
            System.arraycopy(payload, payloadOffset, pkt, ipHeaderLen + tcpHeaderLen, payloadLen)
        }
        val checksum = computeTransportChecksum(pkt, srcIp, dstIp, PROTO_TCP, ipHeaderLen, tcpHeaderLen + payloadLen)
        writeU16(pkt, ipHeaderLen + 16, checksum)
        writeToTun(pkt)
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

    private fun writeToTun(packet: ByteArray) {
        if (!running.get()) return
        synchronized(writeLock) {
            runCatching { tunOut.write(packet) }
        }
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
