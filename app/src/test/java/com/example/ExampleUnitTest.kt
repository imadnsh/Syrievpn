package com.example

import com.example.data.AirNodeResult
import com.example.data.GameCatalog
import com.example.data.PsiphonConstants
import com.example.ui.components.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun airScore_penalizesJitterAndLoss() {
        val stable = AirNodeResult.computeScore(avgMs = 15.0, jitterMs = 0.5, lossCount = 0)
        val jittery = AirNodeResult.computeScore(avgMs = 12.0, jitterMs = 6.0, lossCount = 0)
        val lossy = AirNodeResult.computeScore(avgMs = 5.0, jitterMs = 0.2, lossCount = 1)

        assertEquals(16.0, stable, 0.0001)
        assertEquals(24.0, jittery, 0.0001)
        assertEquals(55.4, lossy, 0.0001)
        assertTrue("Stable node must outrank jittery node", stable < jittery)
        assertTrue("Jittery node must outrank lossy node", jittery < lossy)
    }

    @Test
    fun gameCatalog_profilesAreValidAndUnique() {
        val games = GameCatalog.ALL
        assertEquals(14, games.size)

        val ids = games.map { it.id }.toSet()
        assertEquals("Game profile IDs must be unique", games.size, ids.size)

        for (game in games) {
            assertTrue("Missing name for ${game.id}", game.name.isNotBlank())
            assertTrue("Missing packages for ${game.id}", game.packageNames.isNotEmpty())
            assertTrue("Blank package in ${game.id}", game.packageNames.all { it.isNotBlank() })
            assertTrue("Missing UDP ports for ${game.id}", game.udpPorts.isNotBlank())
            assertTrue(
                "MTU out of range for ${game.id}: ${game.recommendedMtu}",
                game.recommendedMtu in 1280..1500,
            )
            assertTrue(
                "Unknown region ${game.recommendedRegion} for ${game.id}",
                PsiphonConstants.REGIONS.containsKey(game.recommendedRegion),
            )
        }
    }

    @Test
    fun formatters_formatRatesBytesDurationAndMbps() {
        assertEquals("512 B/s", Formatters.formatRate(512L))
        assertEquals("50 KB/s", Formatters.formatRate(51_200L))
        assertEquals("2.00 Mbps", Formatters.formatRate(250_000L))
        assertEquals("25.0 Mbps", Formatters.formatRate(3_125_000L))

        assertEquals("500 B", Formatters.formatBytes(500L))
        assertEquals("2 KB", Formatters.formatBytes(2_048L))
        assertEquals("1.5 MB", Formatters.formatBytes(1_572_864L))
        assertEquals("2.00 GB", Formatters.formatBytes(2_147_483_648L))

        assertEquals("00:00:00", Formatters.formatDuration(-500L))
        assertEquals("01:02:03", Formatters.formatDuration(3_723_000L))

        assertEquals("125", Formatters.formatMbps(125.4))
        assertEquals("42.5", Formatters.formatMbps(42.54))
        assertEquals("3.14", Formatters.formatMbps(3.1415))
    }

    @Test
    fun priorityGames_includePubgAndWildRiftWithValidRegions() {
        val favorites = GameCatalog.ALL.filter { it.isFavorite }
        assertEquals(setOf("pubgm", "wildrift"), favorites.map { it.id }.toSet())

        for (game in favorites) {
            assertTrue("Missing server regions for ${game.id}", game.serverRegions.size >= 3)
            assertTrue("Missing tuning note for ${game.id}", game.tuningNote.isNotBlank())
            for (region in game.serverRegions) {
                assertTrue(
                    "Invalid server region $region for ${game.id}",
                    PsiphonConstants.REGIONS.containsKey(region),
                )
            }
        }

        val pubg = favorites.first { it.id == "pubgm" }
        val wildRift = favorites.first { it.id == "wildrift" }
        assertTrue(pubg.packageNames.contains("com.tencent.ig"))
        assertTrue(pubg.packageNames.contains("com.vng.pubgmobile"))
        assertTrue(wildRift.packageNames.contains("com.riotgames.league.wildrift"))
        assertTrue(wildRift.packageNames.contains("com.riotgames.league.wildriftvn"))
    }

    @Test
    fun udpBridge_classifiesPubgAndWildRiftPriorityPorts() {
        // PUBG Mobile
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(7500))
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(10012))
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(17500))
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(20001))

        // Wild Rift
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(2099))
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(5000))
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(5222))
        assertTrue(com.example.vpn.TunToSocksBridge.isPriorityGamePort(8080))

        // Non-game traffic
        assertFalse(com.example.vpn.TunToSocksBridge.isPriorityGamePort(53))
        assertFalse(com.example.vpn.TunToSocksBridge.isPriorityGamePort(80))
        assertFalse(com.example.vpn.TunToSocksBridge.isPriorityGamePort(443))
        assertFalse(com.example.vpn.TunToSocksBridge.isPriorityGamePort(49152))
    }

    @Test
    fun smartAutoDefaults_tunedForSyriaAndGaming() {
        val defaults = com.example.data.VpnSettings()
        assertTrue(defaults.isSmartAuto)
        assertEquals("", defaults.selectedRegion)
        assertEquals(com.example.data.ProtocolMode.AUTO_TURBO, defaults.protocolMode)
        assertEquals(com.example.data.SpeedProfile.BALANCED, defaults.speedProfile)
        assertEquals(1320, defaults.mtu)
        assertEquals(2, defaults.tunnelPoolSize)
        assertEquals(10, defaults.workerPoolSize)
        assertEquals(com.example.data.LoadBalanceMode.BALANCED, defaults.loadBalanceMode)
        assertFalse(defaults.gameUdpDirectRelay)
        assertTrue(defaults.enableDnsCache)
        assertTrue(defaults.onlyCleanEntries)
        assertTrue(defaults.autoReconnect)

        val customized = defaults.copy(mtu = 1420)
        assertFalse(customized.isSmartAuto)
    }

    @Test
    fun allProtocolModes_useOnlyValidPsiphonProtocols() {
        val valid = com.example.vpn.PulseVpnService.VALID_TUNNEL_PROTOCOLS
        for (mode in com.example.data.ProtocolMode.entries) {
            for (proto in mode.protocols) {
                assertTrue(
                    "Invalid protocol '$proto' in ProtocolMode.${mode.name}",
                    proto in valid,
                )
            }
        }
        assertEquals(listOf("QUIC-OSSH"), com.example.data.ProtocolMode.QUIC_UDP.protocols)
        assertEquals(listOf("TLS-OSSH"), com.example.data.ProtocolMode.TLS_STEALTH.protocols)
        assertFalse(com.example.data.ProtocolMode.QUIC_UDP.protocols.contains("QUICv1"))
    }

    @Test
    fun zeroLeakUdpGuard_blocksQuicStunAndAllowsOnlyGamePorts() {
        // Must NEVER leak browsers, ChatGPT (QUIC/443), DNS, NTP, or WebRTC/STUN
        val blockedPorts = listOf(53, 80, 123, 443, 3478, 5349, 19302, 19305, 19309, 49152)
        for (port in blockedPorts) {
            assertFalse(
                "Port $port must NEVER bypass VPN tunnel",
                com.example.vpn.TunToSocksBridge.shouldBypassUdpForGame(port, allowGameUdpBypass = true),
            )
        }

        // Priority game ports bypass ONLY when toggle is ON
        assertTrue(com.example.vpn.TunToSocksBridge.shouldBypassUdpForGame(10012, allowGameUdpBypass = true))
        assertTrue(com.example.vpn.TunToSocksBridge.shouldBypassUdpForGame(5000, allowGameUdpBypass = true))
        assertFalse(com.example.vpn.TunToSocksBridge.shouldBypassUdpForGame(10012, allowGameUdpBypass = false))
        assertFalse(com.example.vpn.TunToSocksBridge.shouldBypassUdpForGame(5000, allowGameUdpBypass = false))
    }

    @Test
    fun loadBalancePolicy_computesConfigAcrossModesAndBounds() {
        val single = com.example.vpn.LoadBalancePolicy.computePsiphonPoolConfig(
            com.example.data.VpnSettings(tunnelPoolSize = 1, workerPoolSize = 4, loadBalanceFailover = true),
        )
        assertEquals(1, single.tunnelPoolSize)
        assertEquals(4, single.workerPoolSize)
        assertEquals(3000, single.serverAffinityGraceMs)
        assertEquals(1, single.maxConnectRetries)

        val spread = com.example.vpn.LoadBalancePolicy.computePsiphonPoolConfig(
            com.example.data.VpnSettings(tunnelPoolSize = 4, workerPoolSize = 6, loadBalanceFailover = true),
        )
        assertEquals(4, spread.tunnelPoolSize)
        assertEquals(8, spread.workerPoolSize) // raised to at least 2x tunnels
        assertEquals(16, spread.workerPoolMaxSize)
        assertEquals(500, spread.serverAffinityGraceMs)
        assertEquals(2, spread.maxConnectRetries)

        val clampedNoFailover = com.example.vpn.LoadBalancePolicy.computePsiphonPoolConfig(
            com.example.data.VpnSettings(tunnelPoolSize = 99, workerPoolSize = 1, loadBalanceFailover = false),
        )
        assertEquals(8, clampedNoFailover.tunnelPoolSize)
        assertEquals(16, clampedNoFailover.workerPoolSize)
        assertEquals(0, clampedNoFailover.maxConnectRetries)

        assertEquals(com.example.data.LoadBalanceMode.SINGLE, com.example.data.LoadBalanceMode.fromPoolSize(1))
        assertEquals(com.example.data.LoadBalanceMode.BALANCED, com.example.data.LoadBalanceMode.fromPoolSize(2))
        assertEquals(com.example.data.LoadBalanceMode.SPREAD, com.example.data.LoadBalanceMode.fromPoolSize(4))
        assertEquals(com.example.data.LoadBalanceMode.TURBO_POOL, com.example.data.LoadBalanceMode.fromPoolSize(6))
    }

    @Test
    fun loadBalancePolicy_parsesActiveTunnelCountNotices() {
        assertEquals(3, com.example.vpn.LoadBalancePolicy.parseActiveTunnelCount("""Tunnels: {"count":3}"""))
        assertEquals(
            4,
            com.example.vpn.LoadBalancePolicy.parseActiveTunnelCount(
                """{"noticeType":"Tunnels","data":{"count":4}}""",
            ),
        )
        assertEquals(2, com.example.vpn.LoadBalancePolicy.parseActiveTunnelCount("establishedTunnelsCount=2"))
        assertEquals(null, com.example.vpn.LoadBalancePolicy.parseActiveTunnelCount("ConnectedServerRegion: BE"))
        assertEquals(null, com.example.vpn.LoadBalancePolicy.parseActiveTunnelCount("""ExitingTunnels: {"count":0}"""))
        assertEquals(null, com.example.vpn.LoadBalancePolicy.parseActiveTunnelCount(""))
    }

    @Test
    fun loadBalancePolicy_gradesPoolHealthAndReconnectCooldown() {
        assertEquals(
            com.example.data.PoolHealth.OFFLINE,
            com.example.vpn.LoadBalancePolicy.computePoolHealth(false, 4, 4, 0),
        )
        assertEquals(
            com.example.data.PoolHealth.SINGLE,
            com.example.vpn.LoadBalancePolicy.computePoolHealth(true, 1, 1, 0),
        )
        assertEquals(
            com.example.data.PoolHealth.WARMING,
            com.example.vpn.LoadBalancePolicy.computePoolHealth(true, 4, 2, 0),
        )
        assertEquals(
            com.example.data.PoolHealth.HEALTHY,
            com.example.vpn.LoadBalancePolicy.computePoolHealth(true, 4, 4, 1),
        )
        assertEquals(
            com.example.data.PoolHealth.DEGRADED,
            com.example.vpn.LoadBalancePolicy.computePoolHealth(true, 4, 4, 3),
        )

        assertFalse(com.example.vpn.LoadBalancePolicy.shouldTriggerPoolReconnect(false, 10, 60_000L))
        assertFalse(com.example.vpn.LoadBalancePolicy.shouldTriggerPoolReconnect(true, 5, 60_000L))
        assertFalse(com.example.vpn.LoadBalancePolicy.shouldTriggerPoolReconnect(true, 6, 10_000L))
        assertTrue(com.example.vpn.LoadBalancePolicy.shouldTriggerPoolReconnect(true, 6, 25_000L))
    }

    @Test
    fun privacyShields_allThreeDefaultOff() {
        val defaults = com.example.data.VpnSettings()
        assertFalse(defaults.fullProtectionEnabled)
        assertFalse(defaults.stealthAdBlockerEnabled)
        assertFalse(defaults.simShieldEnabled)
        assertTrue(defaults.isSmartAuto)
    }

    @Test
    fun stealthAdBlocker_blocksAdsAndProtectsGamesChatGptAndAntiAdblock() {
        // Pure ads / popunders / trackers blocked
        assertTrue(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("ads.doubleclick.net"))
        assertTrue(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("popads.net"))
        assertTrue(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("sub.exoclick.com"))
        assertTrue(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("cdn.taboola.com"))

        // Essential apps, games, logins, videos & anti-adblock bait domains NEVER blocked
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("chatgpt.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("api.openai.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("auth.riotgames.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("edge.pvp.net"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("client.rgpub.io"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("pubgmobile.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("rr1---sn.googlevideo.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("googlesyndication.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("fundingchoicesmessages.google.com"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockAdDomain("example.com"))

        // Carrier/IP lookup trackers blocked only by carrier filter
        assertTrue(com.example.vpn.StealthAdBlocker.shouldBlockCarrierLeakDomain("api.ipify.org"))
        assertTrue(com.example.vpn.StealthAdBlocker.shouldBlockCarrierLeakDomain("opencellid.org"))
        assertFalse(com.example.vpn.StealthAdBlocker.shouldBlockCarrierLeakDomain("chatgpt.com"))
    }

    @Test
    fun stealthAdBlocker_parsesDnsQueryAndBuildsSyntheticReplies() {
        fun buildQuery(domain: String, qType: Int): ByteArray {
            val out = mutableListOf<Byte>()
            // TxID 0x1234, RD=1, QDCOUNT=1
            out.addAll(listOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00).map { it.toByte() })
            for (label in domain.split('.')) {
                out.add(label.length.toByte())
                out.addAll(label.toByteArray(Charsets.US_ASCII).toList())
            }
            out.add(0x00)
            out.add(((qType ushr 8) and 0xFF).toByte())
            out.add((qType and 0xFF).toByte())
            out.add(0x00)
            out.add(0x01) // IN
            return out.toByteArray()
        }

        val aQuery = buildQuery("ads.doubleclick.net", 1)
        assertEquals("ads.doubleclick.net", com.example.vpn.StealthAdBlocker.extractQueryDomain(aQuery))
        assertEquals(1, com.example.vpn.StealthAdBlocker.extractQueryType(aQuery))
        val aResp = com.example.vpn.StealthAdBlocker.buildBlockedDnsResponse(aQuery)!!
        assertEquals(0x12.toByte(), aResp[0])
        assertEquals(0x34.toByte(), aResp[1])
        assertEquals(1, aResp[7].toInt() and 0xFF) // ANCOUNT = 1
        assertEquals(0, aResp[aResp.size - 1].toInt() and 0xFF) // 0.0.0.0
        assertEquals(0, aResp[aResp.size - 4].toInt() and 0xFF)

        val aaaaQuery = buildQuery("ads.doubleclick.net", 28)
        val aaaaResp = com.example.vpn.StealthAdBlocker.buildBlockedDnsResponse(aaaaQuery)!!
        assertEquals(0, aaaaResp[7].toInt() and 0xFF) // NODATA (ANCOUNT = 0)
    }

    @Test
    fun simPrivacyInspector_computesHonestStealthScore() {
        val exposed = com.example.vpn.SimPrivacyInspector.computeStealthScore(
            simPresent = true,
            airplaneModeOn = false,
            vpnConnected = false,
            fullDeviceTunnel = false,
            udpBypassDisabled = false,
            simShieldEnabled = false,
        )
        val protectedWithSim = com.example.vpn.SimPrivacyInspector.computeStealthScore(
            simPresent = true,
            airplaneModeOn = false,
            vpnConnected = true,
            fullDeviceTunnel = true,
            udpBypassDisabled = true,
            simShieldEnabled = true,
        )
        val airplaneWifiNoSim = com.example.vpn.SimPrivacyInspector.computeStealthScore(
            simPresent = false,
            airplaneModeOn = true,
            vpnConnected = true,
            fullDeviceTunnel = true,
            udpBypassDisabled = true,
            simShieldEnabled = true,
        )
        assertEquals(0, exposed)
        assertEquals(70, protectedWithSim) // honest: never 100 while physical SIM is present
        assertEquals(100, airplaneWifiNoSim)
    }

    @Test
    fun quickSettingsTile_mapsStatesAndClickActionsWithoutUnavailableLock() {
        // Must remain clickable (STATE_ACTIVE) during CONNECTING/RECONNECTING so user can cancel
        assertEquals(
            android.service.quicksettings.Tile.STATE_ACTIVE,
            com.example.vpn.QuickTilePolicy.tileStateFor(com.example.data.TunnelStatus.CONNECTED),
        )
        assertEquals(
            android.service.quicksettings.Tile.STATE_ACTIVE,
            com.example.vpn.QuickTilePolicy.tileStateFor(com.example.data.TunnelStatus.CONNECTING),
        )
        assertEquals(
            android.service.quicksettings.Tile.STATE_ACTIVE,
            com.example.vpn.QuickTilePolicy.tileStateFor(com.example.data.TunnelStatus.RECONNECTING),
        )
        assertEquals(
            android.service.quicksettings.Tile.STATE_INACTIVE,
            com.example.vpn.QuickTilePolicy.tileStateFor(com.example.data.TunnelStatus.DISCONNECTED),
        )
        assertEquals(
            android.service.quicksettings.Tile.STATE_INACTIVE,
            com.example.vpn.QuickTilePolicy.tileStateFor(com.example.data.TunnelStatus.ERROR),
        )

        // Clicks toggle immediately
        assertEquals(
            com.example.vpn.QuickTileClickAction.CONNECT,
            com.example.vpn.QuickTilePolicy.actionForClick(com.example.data.TunnelStatus.DISCONNECTED),
        )
        assertEquals(
            com.example.vpn.QuickTileClickAction.CONNECT,
            com.example.vpn.QuickTilePolicy.actionForClick(com.example.data.TunnelStatus.ERROR),
        )
        assertEquals(
            com.example.vpn.QuickTileClickAction.DISCONNECT,
            com.example.vpn.QuickTilePolicy.actionForClick(com.example.data.TunnelStatus.CONNECTED),
        )
        assertEquals(
            com.example.vpn.QuickTileClickAction.DISCONNECT,
            com.example.vpn.QuickTilePolicy.actionForClick(com.example.data.TunnelStatus.CONNECTING),
        )
        assertEquals(
            com.example.vpn.QuickTileClickAction.DISCONNECT,
            com.example.vpn.QuickTilePolicy.actionForClick(com.example.data.TunnelStatus.RECONNECTING),
        )
        assertEquals(
            com.example.vpn.QuickTileClickAction.IGNORE,
            com.example.vpn.QuickTilePolicy.actionForClick(com.example.data.TunnelStatus.STOPPING),
        )
    }

    @Test
    fun tunBridge_handlesSeqWrapWindowScaleShiftAndTruncatedDns() {
        assertEquals(0, com.example.vpn.TunToSocksBridge.seqDiff(100L, 100L))
        assertEquals(32, com.example.vpn.TunToSocksBridge.seqDiff(0x00000010L, 0xFFFFFFF0L))
        assertEquals(-32, com.example.vpn.TunToSocksBridge.seqDiff(0xFFFFFFF0L, 0x00000010L))

        val synWithWs = byteArrayOf(
            0x02, 0x04, 0x05, 0xB4.toByte(), // MSS = 1460
            0x01,                             // NOP
            0x03, 0x03, 0x07,                 // Window Scale = 7
        )
        assertTrue(com.example.vpn.TunToSocksBridge.hasTcpWindowScaleOption(synWithWs, 0, synWithWs.size))
        assertEquals(7, com.example.vpn.TunToSocksBridge.parseTcpWindowScaleShift(synWithWs, 0, synWithWs.size))

        val synWithHighWs = byteArrayOf(0x03, 0x03, 0x12) // 18 clamped to RFC 1323 max 14
        assertEquals(14, com.example.vpn.TunToSocksBridge.parseTcpWindowScaleShift(synWithHighWs, 0, synWithHighWs.size))

        val synWithoutWs = byteArrayOf(
            0x02, 0x04, 0x05, 0xB4.toByte(), // MSS only
            0x00,                             // EOL
        )
        assertFalse(com.example.vpn.TunToSocksBridge.hasTcpWindowScaleOption(synWithoutWs, 0, synWithoutWs.size))
        assertEquals(null, com.example.vpn.TunToSocksBridge.parseTcpWindowScaleShift(synWithoutWs, 0, synWithoutWs.size))

        // Build DNS query for example.com type TXT (16) and verify TC=1 fallback response
        val query = byteArrayOf(
            0xAB.toByte(), 0xCD.toByte(), 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x07, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            0x03, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0x00,
            0x00, 0x10, 0x00, 0x01,
        )
        val tcReply = com.example.vpn.TunToSocksBridge.buildTruncatedDnsResponse(query)!!
        assertEquals(query.size, tcReply.size)
        assertEquals(0xAB.toByte(), tcReply[0])
        assertEquals(0xCD.toByte(), tcReply[1])
        assertEquals(0x83.toByte(), tcReply[2]) // QR=1, TC=1, RD=1 preserved
        assertEquals(0, tcReply[7].toInt() and 0xFF) // ANCOUNT = 0
    }

    @Test
    fun tunnelStateHolder_accumulatesIncrementalDeltasAndDecaysIdleRates() {
        val holder = com.example.vpn.TunnelStateHolder
        holder.setStatus(com.example.data.TunnelStatus.DISCONNECTED)
        holder.setStatus(com.example.data.TunnelStatus.CONNECTING)
        holder.setStatus(com.example.data.TunnelStatus.CONNECTED)

        // Incremental deltas from multiple multipath tunnels must sum cleanly, never subtract or overwrite
        holder.recordBytesTransferred(sent = 1_000L, received = 4_000L, nowMs = 10_000L)
        assertEquals(1_000L, holder.metrics.value.bytesSent)
        assertEquals(4_000L, holder.metrics.value.bytesReceived)
        assertEquals(1_000L, holder.metrics.value.upBytesPerSec)
        assertEquals(4_000L, holder.metrics.value.downBytesPerSec)

        // Mid-window incremental report updates totals without losing earlier upload/download bytes
        holder.recordBytesTransferred(sent = 500L, received = 2_000L, nowMs = 10_500L)
        assertEquals(1_500L, holder.metrics.value.bytesSent)
        assertEquals(6_000L, holder.metrics.value.bytesReceived)

        // Smaller delta in second interval still adds to session totals (never becomes 0 B total)
        holder.recordBytesTransferred(sent = 250L, received = 1_000L, nowMs = 11_000L)
        assertEquals(1_750L, holder.metrics.value.bytesSent)
        assertEquals(7_000L, holder.metrics.value.bytesReceived)
        assertEquals(750L, holder.metrics.value.upBytesPerSec)
        assertEquals(3_000L, holder.metrics.value.downBytesPerSec)

        // Idle window tick decays live rate to 0 B/s while preserving session totals
        holder.sampleBandwidthWindow(nowMs = 12_000L)
        assertEquals(0L, holder.metrics.value.upBytesPerSec)
        assertEquals(0L, holder.metrics.value.downBytesPerSec)
        assertEquals(1_750L, holder.metrics.value.bytesSent)
        assertEquals(7_000L, holder.metrics.value.bytesReceived)
        assertEquals(4_000L, holder.metrics.value.peakDownBytesPerSec)

        // RECONNECTING preserves totals, DISCONNECTED resets cleanly
        holder.setStatus(com.example.data.TunnelStatus.RECONNECTING)
        assertEquals(1_750L, holder.metrics.value.bytesSent)
        assertEquals(7_000L, holder.metrics.value.bytesReceived)

        holder.setStatus(com.example.data.TunnelStatus.DISCONNECTED)
        assertEquals(0L, holder.metrics.value.bytesSent)
        assertEquals(0L, holder.metrics.value.bytesReceived)
        assertEquals(0L, holder.metrics.value.downBytesPerSec)
        assertEquals(0L, holder.metrics.value.upBytesPerSec)
    }

    @Test
    fun serverRepository_ranksSyriaNearestEuHubsBeforeUkAndUs() {
        val itTier = com.example.data.ServerRepository.regionDistanceTierForSyria("IT")
        val deTier = com.example.data.ServerRepository.regionDistanceTierForSyria("DE")
        val gbTier = com.example.data.ServerRepository.regionDistanceTierForSyria("GB")
        val usTier = com.example.data.ServerRepository.regionDistanceTierForSyria("US")

        assertTrue(itTier < deTier)
        assertTrue(deTier < gbTier)
        assertTrue(gbTier < usTier)
    }
}
