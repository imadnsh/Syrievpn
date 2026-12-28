package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.GameProfile
import com.example.data.PoolHealth
import com.example.data.PsiphonConstants
import com.example.data.SpeedProfile
import com.example.data.TunnelStatus
import com.example.ui.DashboardUiState
import com.example.ui.components.Formatters
import com.example.ui.components.LiveThroughputSparkline
import com.example.ui.components.PulseConnectOrb
import com.example.ui.theme.ElectricSky
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalRed
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    state: DashboardUiState,
    onToggleConnect: () -> Unit,
    onOpenServers: () -> Unit,
    onOpenSpeed: () -> Unit,
    onSelectProfile: (SpeedProfile) -> Unit,
    onQuickBoostGame: (GameProfile) -> Unit = {},
    onOpenGames: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onApplySmartAuto: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val metrics = state.metrics
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(metrics.status, metrics.connectedSinceMs) {
        if (metrics.status == TunnelStatus.CONNECTED && metrics.connectedSinceMs > 0L) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    val elapsedText = if (metrics.status == TunnelStatus.CONNECTED && metrics.connectedSinceMs > 0L) {
        Formatters.formatDuration(nowMs - metrics.connectedSinceMs)
    } else ""

    val pinnedNode = remember(state.settings.pinnedServerId, state.servers) {
        state.servers.firstOrNull { it.id == state.settings.pinnedServerId }
    }
    val displayRegionCode = when {
        metrics.status == TunnelStatus.CONNECTED && metrics.activeRegion.isNotBlank() && metrics.activeRegion != "AUTO" -> metrics.activeRegion
        state.settings.selectedRegion.isNotBlank() -> state.settings.selectedRegion
        else -> ""
    }
    val selectedRegionBestMs = remember(displayRegionCode, pinnedNode, state.servers) {
        when {
            pinnedNode != null -> pinnedNode.latencyMs.takeIf { it > 0 } ?: -1
            displayRegionCode.isNotBlank() -> {
                state.servers
                    .filter { it.region.equals(displayRegionCode, true) && it.online && !it.hasUsernameBug && it.probed && it.latencyMs > 0 }
                    .minOfOrNull { it.latencyMs } ?: -1
            }
            else -> {
                state.servers
                    .filter { it.online && !it.hasUsernameBug && it.probed && it.latencyMs > 0 }
                    .minOfOrNull { it.latencyMs } ?: -1
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 620.dp)
                .align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Brand & Verified Node Pool Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                when (metrics.status) {
                                    TunnelStatus.CONNECTED -> SignalEmerald
                                    TunnelStatus.CONNECTING, TunnelStatus.RECONNECTING -> SignalAmber
                                    TunnelStatus.ERROR -> SignalRed
                                    else -> ElectricSky
                                },
                            ),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "PulseVPN",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = PulseCyan,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${state.onlineServers}/${state.totalServers} LIVE",
                            style = MaterialTheme.typography.labelMedium,
                            color = PulseCyan,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Subtitle status strip
            Text(
                text = when (metrics.status) {
                    TunnelStatus.CONNECTED -> "${metrics.activeProtocolLabel.ifBlank { state.settings.protocolMode.badge }} • ${state.settings.tunnelPoolSize}x multipath • MTU ${state.settings.mtu} • DNS hits ${metrics.dnsCacheHits}"
                    TunnelStatus.CONNECTING -> "Racing ${state.settings.workerPoolSize}x workers across ${state.cleanOnlineServers} clean nodes..."
                    TunnelStatus.RECONNECTING -> "Re-establishing fastest encrypted route..."
                    TunnelStatus.STOPPING -> "Closing tunnel cleanly..."
                    TunnelStatus.ERROR -> "Connection failed — tap orb to retry"
                    TunnelStatus.DISCONNECTED -> "${state.cleanOnlineServers} clean servers • ${state.settings.tunnelPoolSize}x multipath • MTU ${state.settings.mtu}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(enabled = !state.settings.isSmartAuto) { onApplySmartAuto() }
                    .testTag("home_smart_auto_pill"),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(50.dp),
                    color = if (state.settings.isSmartAuto) SignalEmerald.copy(alpha = 0.14f)
                    else SignalAmber.copy(alpha = 0.16f),
                    border = BorderStroke(
                        1.dp,
                        if (state.settings.isSmartAuto) SignalEmerald.copy(alpha = 0.45f)
                        else SignalAmber.copy(alpha = 0.55f),
                    ),
                ) {
                Text(
                    text = when {
                        state.settings.splitTunnelMode == com.example.data.SplitTunnelMode.SELECTED_GAMES_ONLY ->
                            "GAMES ONLY • Other apps bypass VPN (tap for Auto)"
                        state.settings.isSmartAuto ->
                            "TURBO ZERO-LEAK • Nearest EU • 2x Pool • MTU 1320"
                        else ->
                            "Custom mode • Tap to restore Smart Auto"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.settings.isSmartAuto &&
                        state.settings.splitTunnelMode != com.example.data.SplitTunnelMode.SELECTED_GAMES_ONLY
                    ) SignalEmerald else SignalAmber,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                }
            }

            // Hardware camera / virtual display alert banner (Full Protection mode)
            AnimatedVisibility(
                visible = state.settings.fullProtectionEnabled && (metrics.cameraInUseAlert || metrics.screenCaptureAlert),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = SignalRed.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, SignalRed.copy(alpha = 0.6f)),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = SignalRed,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = buildString {
                                if (metrics.cameraInUseAlert) append("ALERT: ${metrics.activeCameraLabel.ifBlank { "Camera" }} active! ")
                                if (metrics.screenCaptureAlert) append("Virtual/recording display detected!")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = SignalRed,
                        )
                    }
                }
            }

            // Error banner if needed
            AnimatedVisibility(visible = metrics.status == TunnelStatus.ERROR && metrics.errorMessage.isNotBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = metrics.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Hero Animated Connect Orb
            PulseConnectOrb(
                status = metrics.status,
                elapsedText = elapsedText,
                onClick = onToggleConnect,
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Selected Server / Region Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .clickable(onClick = onOpenServers)
                    .testTag("select_server_card"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (metrics.status == TunnelStatus.CONNECTED) PulseCyan.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = PsiphonConstants.regionFlag(displayRegionCode),
                                style = MaterialTheme.typography.headlineMedium,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    metrics.status == TunnelStatus.CONNECTED && metrics.activeServerLabel.isNotBlank() -> metrics.activeServerLabel
                                    pinnedNode != null -> "${PsiphonConstants.regionName(pinnedNode.region)} #${pinnedNode.entryIndex + 1}"
                                    else -> PsiphonConstants.regionName(displayRegionCode)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (pinnedNode != null) {
                                    "${pinnedNode.ip} • Tap to switch"
                                } else if (metrics.status == TunnelStatus.CONNECTED && displayRegionCode.isNotBlank()) {
                                    val cnt = state.regions.firstOrNull { it.code.equals(displayRegionCode, true) }?.onlineCount ?: 0
                                    "Connected • ${state.settings.tunnelPoolSize}x pool ($cnt nodes)"
                                } else if (displayRegionCode.isBlank()) {
                                    "Auto-picks fastest of ${state.cleanOnlineServers} clean servers"
                                } else {
                                    val cnt = state.regions.firstOrNull { it.code.equals(displayRegionCode, true) }?.onlineCount ?: 0
                                    "$cnt live servers in region"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selectedRegionBestMs > 0) {
                            LatencyBadge(ms = selectedRegionBestMs)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForwardIos,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Quick Speed Profile Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SpeedProfile.entries.forEach { profile ->
                    val selected = state.settings.speedProfile == profile
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clickable { onSelectProfile(profile) }
                            .testTag("profile_${profile.name.lowercase()}"),
                        shape = MaterialTheme.shapes.small,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (selected) PulseCyan else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = profile.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) PulseCyan else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                            Text(
                                text = "${profile.defaultWorkers}x workers",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Live Throughput Card + Sparkline
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = PulseCyan,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "LIVE THROUGHPUT",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "Peak ↓ ${Formatters.formatRate(metrics.peakDownBytesPerSec)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThroughputStatBlock(
                            label = "Download",
                            rate = Formatters.formatRate(metrics.downBytesPerSec),
                            total = Formatters.formatBytes(metrics.bytesReceived),
                            accent = PulseCyan,
                            isDown = true,
                            modifier = Modifier.weight(1f),
                        )
                        ThroughputStatBlock(
                            label = "Upload",
                            rate = Formatters.formatRate(metrics.upBytesPerSec),
                            total = Formatters.formatBytes(metrics.bytesSent),
                            accent = ElectricSky,
                            isDown = false,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    LiveThroughputSparkline(
                        samples = metrics.samples,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Multi-Connection Load Balancer Live Status Card
            val lbAccent = when (metrics.poolHealth) {
                PoolHealth.HEALTHY -> SignalEmerald
                PoolHealth.DEGRADED -> SignalAmber
                PoolHealth.WARMING -> ElectricSky
                PoolHealth.SINGLE -> PulseCyan
                PoolHealth.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val lbTarget = if (metrics.status == TunnelStatus.CONNECTED) metrics.targetTunnelCount else state.settings.tunnelPoolSize
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(onClick = onOpenSettings)
                    .testTag("home_load_balance_card"),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (metrics.status == TunnelStatus.CONNECTED) lbAccent.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "LOAD BALANCER • ${state.settings.loadBalanceMode.displayName.uppercase()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (metrics.status == TunnelStatus.CONNECTED) {
                                "${metrics.activeTunnelCount}/$lbTarget tunnels • ${metrics.activeTcpFlows} flows • ${metrics.retriedTcpFlows} retries"
                            } else {
                                "$lbTarget parallel tunnel(s) • Failover ${if (state.settings.loadBalanceFailover) "ON" else "OFF"} • Tap to tune"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = lbAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, lbAccent.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = if (metrics.status == TunnelStatus.CONNECTED) metrics.poolHealth.label else state.settings.loadBalanceMode.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = lbAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Quick Priority Game Boost Row (PUBG Mobile & Wild Rift)
            val priorityGames = remember(state.games) { state.games.filter { it.isFavorite } }
            if (priorityGames.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    priorityGames.take(2).forEach { game ->
                        val active = state.settings.activeGameName == game.name
                        val accent = if (game.id == "pubgm") SignalAmber else ElectricSky
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                                .clickable { onQuickBoostGame(game) }
                                .testTag("home_quick_boost_${game.id}"),
                            shape = MaterialTheme.shapes.small,
                            color = if (active) accent.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (active) accent else MaterialTheme.colorScheme.outlineVariant,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SportsEsports,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (game.id == "pubgm") "PUBG Mobile" else "Wild Rift",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (active) accent else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (active) "BOOSTED • ${game.recommendedRegion}" else "Tap • ${PsiphonConstants.regionFlag(game.recommendedRegion)} ${game.recommendedRegion} • ${game.recommendedMtu}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) SignalEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Quick Metadata Strip (Protocol, DNS, Exit IP / Speed Test shortcut)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Dns,
                            contentDescription = null,
                            tint = ElectricSky,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "DNS / MODE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "${state.settings.dnsProvider.primaryIp} • ${state.settings.protocolMode.badge}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clickable(onClick = onOpenSpeed)
                        .testTag("home_speed_shortcut"),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (metrics.exitIp.isNotBlank()) Icons.Rounded.Public else Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = PulseCyan,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (metrics.exitIp.isNotBlank()) "EXIT IP" else "SPEED TEST",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = metrics.exitIp.ifBlank { "Measure Mbps" },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "تطوير: عماد الدين النسمة • PulseVPN Gaming Engine",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            )

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun ThroughputStatBlock(
    label: String,
    rate: String,
    total: String,
    accent: Color,
    isDown: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (isDown) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = rate,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = "Total $total",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
fun LatencyBadge(ms: Int, modifier: Modifier = Modifier) {
    val color = when {
        ms < 0 -> SignalRed
        ms <= 60 -> SignalEmerald
        ms <= 160 -> SignalAmber
        else -> SignalRed
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
    ) {
        Text(
            text = if (ms > 0) "${ms}ms" else "OFF",
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
