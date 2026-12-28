package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SimCardAlert
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.SplitTunnelMode
import com.example.data.TunnelStatus
import com.example.ui.DashboardUiState
import com.example.ui.theme.ElectricSky
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalRed
import com.example.vpn.SimPrivacyInspector

@Composable
fun PrivacyShieldCard(
    state: DashboardUiState,
    onToggleFullProtection: (Boolean) -> Unit,
    onToggleStealthAdBlocker: (Boolean) -> Unit,
    onToggleSimShield: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val s = state.settings
    val m = state.metrics
    var simRefreshTick by remember { mutableIntStateOf(0) }

    val simReport = remember(
        simRefreshTick,
        m.status,
        s.splitTunnelMode,
        s.gameUdpDirectRelay,
        s.fullProtectionEnabled,
        s.simShieldEnabled,
    ) {
        val strictLock = s.fullProtectionEnabled || s.simShieldEnabled
        SimPrivacyInspector.inspect(
            context = context,
            vpnConnected = m.status == TunnelStatus.CONNECTED,
            fullDeviceTunnel = strictLock || s.splitTunnelMode == SplitTunnelMode.FULL_DEVICE,
            udpBypassDisabled = strictLock || !s.gameUdpDirectRelay,
            simShieldEnabled = s.simShieldEnabled,
        )
    }

    val anyEnabled = s.fullProtectionEnabled || s.stealthAdBlockerEnabled || s.simShieldEnabled

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.PrivacyTip,
                contentDescription = null,
                tint = PulseCyan,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Optional Privacy Shields",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                1.dp,
                if (anyEnabled) SignalEmerald.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "All three protections start OFF. Enable only what you want.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(14.dp))

                // 1. Full Protection (FLAG_SECURE + Hardware Watchdog + Strict Zero-Leak + OS Privacy Shortcut)
                ShieldToggleRow(
                    icon = Icons.Rounded.VideocamOff,
                    title = "1. Full Protection (Camera & Screen)",
                    subtitle = "Blocks screenshots/recording of PulseVPN (FLAG_SECURE), watches camera & virtual-display activity, and locks VPN to zero-leak mode.",
                    checked = s.fullProtectionEnabled,
                    onCheckedChange = onToggleFullProtection,
                    testTag = "toggle_full_protection",
                )

                AnimatedVisibility(visible = s.fullProtectionEnabled && (m.cameraInUseAlert || m.screenCaptureAlert)) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = SignalRed.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, SignalRed.copy(alpha = 0.6f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = SignalRed,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = buildString {
                                    if (m.cameraInUseAlert) append("Camera active: ${m.activeCameraLabel.ifBlank { "In use" }}. ")
                                    if (m.screenCaptureAlert) append("Virtual/recording display detected!")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = SignalRed,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Android blocks regular apps from killing cameras globally for other apps. Use the button below to flip the OS Camera/Mic Access hardware toggle.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { openSystemSettings(context, Settings.ACTION_PRIVACY_SETTINGS) },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, PulseCyan.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PulseCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_os_privacy_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Android Camera & Mic Toggle", style = MaterialTheme.typography.labelLarge)
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 14.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                // 2. Stealth Ad Blocker (Conservative DNS filter)
                ShieldToggleRow(
                    icon = Icons.Rounded.Block,
                    title = "2. Stealth Ad Blocker (Low-Detection)",
                    subtitle = "Blocks popunders, banners & trackers at DNS level while allowlisting logins, YouTube, ChatGPT, PUBG & Wild Rift so sites don't break.",
                    checked = s.stealthAdBlockerEnabled,
                    onCheckedChange = onToggleStealthAdBlocker,
                    testTag = "toggle_stealth_adblock",
                )
                if (s.stealthAdBlockerEnabled || m.adsBlockedCount > 0L) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${m.adsBlockedCount} ads blocked",
                                style = MaterialTheme.typography.labelMedium,
                                color = SignalEmerald,
                            )
                            Text(
                                text = m.lastBlockedDomain.ifBlank { "Waiting for DNS..." },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Keeps anti-adblock bait domains reachable to avoid warnings, though strict JS checks on some websites can still notice blocked ad requests.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 14.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                // 3. SIM & Carrier Shield (Real Exposure Audit + Strict Carrier Leak Lock + Airplane Mode Shortcut)
                ShieldToggleRow(
                    icon = Icons.Rounded.SimCardAlert,
                    title = "3. SIM & Carrier Leak Shield",
                    subtitle = "Blocks carrier/cell-ID tracker domains, seals DNS/UDP to prevent cellular bypass, and audits live SIM exposure seen by other apps.",
                    checked = s.simShieldEnabled,
                    onCheckedChange = onToggleSimShield,
                    testTag = "toggle_sim_shield",
                )

                Spacer(modifier = Modifier.height(10.dp))
                val scoreColor = when {
                    simReport.stealthScore >= 85 -> SignalEmerald
                    simReport.stealthScore >= 60 -> SignalAmber
                    else -> SignalRed
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.45f)),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "SIM Stealth Score: ${simReport.stealthScore}/100 • ${simReport.riskLabel}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = scoreColor,
                                )
                                Text(
                                    text = simReport.exposedSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (m.carrierLeaksBlocked > 0L) {
                                    Text(
                                        text = "${m.carrierLeaksBlocked} carrier/IP lookup(s) blocked",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ElectricSky,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { simRefreshTick++ },
                                modifier = Modifier.testTag("refresh_sim_audit_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh SIM exposure audit",
                                    tint = PulseCyan,
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Non-root Android does not allow any VPN app to spoof or encrypt physical SIM country/carrier metadata for other apps. Turning on Airplane Mode + Wi-Fi is the only way to hide the cellular network.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { openSystemSettings(context, Settings.ACTION_AIRPLANE_MODE_SETTINGS) },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ElectricSky.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricSky),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_airplane_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AirplanemodeActive,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Airplane Mode (Wi-Fi Only)", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ShieldToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) SignalEmerald else PulseCyan,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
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
                checkedTrackColor = SignalEmerald,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

private fun openSystemSettings(context: Context, action: String) {
    val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    val fallback = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    runCatching { context.startActivity(intent) }
        .onFailure { runCatching { context.startActivity(fallback) } }
}
