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
        assertEquals(1320, defaults.mtu)
        assertEquals(2, defaults.tunnelPoolSize)
        assertEquals(12, defaults.workerPoolSize)
        assertTrue(defaults.gameUdpDirectRelay)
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
}
