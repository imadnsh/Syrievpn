package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.DnsProvider
import com.example.data.LoadBalanceMode
import com.example.data.PoolHealth
import com.example.data.ProtocolMode
import com.example.data.TunnelStatus
import com.example.ui.DashboardUiState
import com.example.ui.components.Formatters
import com.example.ui.theme.ElectricSky
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalRed
import kotlin.math.roundToInt

private val MTU_OPTIONS = listOf(
    1280 to "4G Min",
    1320 to "Syria",
    1360 to "Optimal",
    1420 to "WG",
)

@Composable
fun SettingsScreen(
    state: DashboardUiState,
    onSelectProtocol: (ProtocolMode) -> Unit,
    onSelectDns: (DnsProvider) -> Unit,
    onWorkerPoolChange: (Int) -> Unit,
    onWorkerPoolChangeFinished: () -> Unit = {},
    onTunnelPoolChange: (Int) -> Unit,
    onTunnelPoolChangeFinished: () -> Unit = {},
    onSelectLoadBalanceMode: (LoadBalanceMode) -> Unit = {},
    onToggleLoadBalanceFailover: (Boolean) -> Unit = {},
    onSelectMtu: (Int) -> Unit,
    onToggleDnsCache: (Boolean) -> Unit,
    onToggleCleanOnly: (Boolean) -> Unit,
    onToggleHttpAssist: (Boolean) -> Unit,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onToggleFullProtection: (Boolean) -> Unit = {},
    onToggleStealthAdBlocker: (Boolean) -> Unit = {},
    onToggleSimShield: (Boolean) -> Unit = {},
    onApplySmartAuto: () -> Unit = {},
    onPinWidget: () -> Boolean,
    onAddQuickTile: ((String) -> Unit) -> Unit = {},
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = state.settings
    val context = LocalContext.current

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 620.dp)
                .align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Text(
                text = "Engine & Tuning",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Multipath tunnels, MTU clamping, DNS cache & widget",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(14.dp))

            // One-Tap Smart Auto Preset (Syria + Gaming)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (s.isSmartAuto) com.example.ui.theme.SignalEmerald.copy(alpha = 0.5f)
                    else com.example.ui.theme.SignalAmber.copy(alpha = 0.45f),
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "One-Tap Smart Auto (Syria & Games)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Nearest EU • Direct QUIC/OSSH • 2x pool • MTU 1320 • 1MB Window",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = {
                            onApplySmartAuto()
                            Toast.makeText(context, "Smart Auto applied — tap Connect!", Toast.LENGTH_SHORT).show()
                        },
                        enabled = !s.isSmartAuto,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = com.example.ui.theme.SignalEmerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("apply_smart_auto_button"),
                    ) {
                        Text(if (s.isSmartAuto) "On" else "Apply", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            com.example.ui.components.PrivacyShieldCard(
                state = state,
                onToggleFullProtection = onToggleFullProtection,
                onToggleStealthAdBlocker = onToggleStealthAdBlocker,
                onToggleSimShield = onToggleSimShield,
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Home Screen Widget Quick-Add Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, PulseCyan.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.AddToHomeScreen,
                            contentDescription = null,
                            tint = PulseCyan,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Home Screen Widget",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "One-tap Connect / Disconnect with live lock glow & flag",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val ok = onPinWidget()
                            val msg = if (ok) {
                                "Widget pin request sent"
                            } else {
                                "Long-press home screen → Widgets → PulseVPN"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PulseCyan,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("pin_widget_button"),
                    ) {
                        Text("Add", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Quick Settings Shade Panel Tile Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, ElectricSky.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DashboardCustomize,
                            contentDescription = null,
                            tint = ElectricSky,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Quick Settings Panel Tile",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "One-tap ON/OFF button right inside your notification shade",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Button(
                        onClick = {
                            onAddQuickTile { msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricSky,
                            contentColor = MaterialTheme.colorScheme.onSecondary,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_qs_tile_button"),
                    ) {
                        Text("Add", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Protocol Mode Section
            SectionHeader(icon = Icons.Rounded.RocketLaunch, title = "Tunnel Protocol")
            Spacer(modifier = Modifier.height(8.dp))
            ProtocolMode.entries.forEach { mode ->
                val selected = s.protocolMode == mode
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .heightIn(min = 58.dp)
                        .clickable { onSelectProtocol(mode) }
                        .testTag("proto_${mode.name.lowercase()}"),
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (selected) PulseCyan else MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selected) PulseCyan else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) PulseCyan else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = mode.badge,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // DNS Resolver Section
            SectionHeader(icon = Icons.Rounded.Dns, title = "Encrypted DNS Resolver")
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DnsProvider.entries.forEach { provider ->
                    val selected = s.dnsProvider == provider
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .clickable { onSelectDns(provider) }
                            .testTag("dns_${provider.name.lowercase()}"),
                        shape = MaterialTheme.shapes.small,
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (selected) ElectricSky else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = provider.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selected) ElectricSky else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = provider.primaryIp,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Multi-Connection Load Balancer Card
            SectionHeader(icon = Icons.Rounded.Hub, title = "Multi-Connection Load Balancer")
            Spacer(modifier = Modifier.height(8.dp))
            val m = state.metrics
            val healthColor = when (m.poolHealth) {
                PoolHealth.HEALTHY -> SignalEmerald
                PoolHealth.DEGRADED -> SignalAmber
                PoolHealth.WARMING -> ElectricSky
                PoolHealth.SINGLE -> PulseCyan
                PoolHealth.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, if (m.status == TunnelStatus.CONNECTED) healthColor.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Tunnel Pool Strategy",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = healthColor.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, healthColor.copy(alpha = 0.4f)),
                        ) {
                            Text(
                                text = if (m.status == TunnelStatus.CONNECTED) {
                                    "${m.poolHealth.label} • ${m.activeTunnelCount}/${m.targetTunnelCount}"
                                } else {
                                    "${s.tunnelPoolSize}x configured"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = healthColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LoadBalanceMode.entries.forEach { mode ->
                            val selected = s.loadBalanceMode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp)
                                    .clickable { onSelectLoadBalanceMode(mode) }
                                    .testTag("lb_mode_${mode.name.lowercase()}"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) PulseCyan else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = mode.badge,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) PulseCyan else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = mode.displayName.substringBefore(" "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = s.loadBalanceMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = PulseCyan,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Live Pool Telemetry Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PoolStatChip(
                            label = "Tunnels",
                            value = "${m.activeTunnelCount}/${if (m.status == TunnelStatus.CONNECTED) m.targetTunnelCount else s.tunnelPoolSize}",
                            modifier = Modifier.weight(1f),
                        )
                        PoolStatChip(
                            label = "TCP Flows",
                            value = "${m.activeTcpFlows} (pk ${m.peakTcpFlows})",
                            modifier = Modifier.weight(1f),
                        )
                        PoolStatChip(
                            label = "Retries",
                            value = "${m.retriedTcpFlows} / FO ${m.failoverCount}",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Fine-tune Tunnel Pool Slider (1..8)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Parallel Tunnel Count",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${s.tunnelPoolSize}x tunnels",
                            style = MaterialTheme.typography.labelLarge,
                            color = PulseCyan,
                        )
                    }
                    Slider(
                        value = s.tunnelPoolSize.toFloat(),
                        onValueChange = { onTunnelPoolChange(it.roundToInt()) },
                        onValueChangeFinished = onTunnelPoolChangeFinished,
                        valueRange = 1f..8f,
                        steps = 6,
                        colors = SliderDefaults.colors(
                            thumbColor = PulseCyan,
                            activeTrackColor = PulseCyan,
                        ),
                        modifier = Modifier.testTag("tunnel_pool_slider"),
                    )

                    SettingToggleRow(
                        title = "Auto-Retry & Pool Failover",
                        subtitle = "Retries stalled streams across healthy tunnels and rotates pool on repeated failures",
                        checked = s.loadBalanceFailover,
                        onCheckedChange = onToggleLoadBalanceFailover,
                        testTag = "toggle_lb_failover",
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Distributes concurrent connections across multiple servers to reduce per-flow throttling and recover from drops. Cannot exceed your physical ISP line speed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Turbo Speed & Filtering Card
            SectionHeader(icon = Icons.Rounded.Security, title = "Turbo Speed & Filtering")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {

                    // Adaptive MTU selector
                    Text(
                        text = "Adaptive MTU (Anti-Fragmentation)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MTU_OPTIONS.forEach { (value, label) ->
                            val selected = s.mtu == value
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectMtu(value) }
                                    .testTag("mtu_$value"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) PulseCyan else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = "$value",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) PulseCyan else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Parallel Connection Workers
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Parallel Connection Workers",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${s.workerPoolSize}x",
                            style = MaterialTheme.typography.labelLarge,
                            color = PulseCyan,
                        )
                    }
                    Slider(
                        value = s.workerPoolSize.toFloat(),
                        onValueChange = { onWorkerPoolChange(it.roundToInt()) },
                        onValueChangeFinished = onWorkerPoolChangeFinished,
                        valueRange = 4f..16f,
                        steps = 11,
                        colors = SliderDefaults.colors(
                            thumbColor = PulseCyan,
                            activeTrackColor = PulseCyan,
                        ),
                        modifier = Modifier.testTag("worker_pool_slider"),
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingToggleRow(
                        title = "In-Memory DNS Cache (256 entries)",
                        subtitle = "Instant <0.1ms replies for repeat domains (${state.metrics.dnsCacheHits} hits this session)",
                        checked = s.enableDnsCache,
                        onCheckedChange = onToggleDnsCache,
                        testTag = "toggle_dns_cache",
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingToggleRow(
                        title = "Clean Verified Entries Only",
                        subtitle = "Skip ${state.usernameBugCount} repo entries containing b'...' username format bug",
                        checked = s.onlyCleanEntries,
                        onCheckedChange = onToggleCleanOnly,
                        testTag = "toggle_clean_only",
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingToggleRow(
                        title = "HTTP Proxy Turbo Assist",
                        subtitle = "Routes browser/HTTP directly into Go core for maximum Mbps (Android 10+)",
                        checked = s.httpProxyAssist,
                        onCheckedChange = onToggleHttpAssist,
                        testTag = "toggle_http_assist",
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingToggleRow(
                        title = "Fast Auto-Reconnect",
                        subtitle = "1-second retry pause when network switches or drops",
                        checked = s.autoReconnect,
                        onCheckedChange = onToggleAutoReconnect,
                        testTag = "toggle_auto_reconnect",
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Live Tunnel Diagnostics Log
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(icon = Icons.Rounded.Terminal, title = "Tunnel Logs (${state.logs.size})")
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier.testTag("clear_logs_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear logs",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 260.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                if (state.logs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Connect VPN to view live Go tunnel-core notices.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.logs.asReversed().forEach { log ->
                            Text(
                                text = "[${Formatters.formatTime(log.timestampMs)}] ${log.tag}: ${log.message}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (log.isError) SignalRed else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Developer Attribution Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, PulseCyan.copy(alpha = 0.35f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "PulseVPN Turbo + Gaming",
                        style = MaterialTheme.typography.titleMedium,
                        color = PulseCyan,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "تطوير المهندس عماد الدين النسمة",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Multipath • Native DSCP EF UDP • AIR Router • DNS Cache",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PulseCyan,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = PulseCyan,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun PoolStatChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}
