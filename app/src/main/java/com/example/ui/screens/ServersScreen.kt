package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PsiphonConstants
import com.example.data.ServerNode
import com.example.ui.DashboardUiState
import com.example.ui.ServerFilter
import com.example.ui.theme.ElectricSky
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalRed

@Composable
fun ServersScreen(
    state: DashboardUiState,
    onSelectAutoRegion: () -> Unit,
    onSelectRegion: (String) -> Unit,
    onSelectServer: (ServerNode) -> Unit,
    onProbeAll: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (ServerFilter) -> Unit,
    onRegionFilterToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filteredServers by remember(
        state.servers,
        state.searchQuery,
        state.activeFilter,
        state.regionFilter,
    ) {
        derivedStateOf {
            val q = state.searchQuery.trim().lowercase()
            state.servers
                .filter { node ->
                    val matchesFilter = when (state.activeFilter) {
                        ServerFilter.ALL -> true
                        ServerFilter.ONLINE -> node.online
                        ServerFilter.CLEAN -> node.online && !node.hasUsernameBug
                        ServerFilter.FAST -> node.online && node.latencyMs in 1..99
                        ServerFilter.QUIC -> node.supportsQuic
                        ServerFilter.TLS -> node.supportsTls
                        ServerFilter.SHADOWSOCKS -> node.supportsShadowsocks
                    }
                    val matchesRegion = state.regionFilter.isBlank() ||
                        node.region.equals(state.regionFilter, ignoreCase = true)
                    val matchesQuery = q.isEmpty() ||
                        node.ip.contains(q) ||
                        node.region.lowercase().contains(q) ||
                        PsiphonConstants.regionName(node.region).lowercase().contains(q) ||
                        node.sshBanner.lowercase().contains(q)
                    matchesFilter && matchesRegion && matchesQuery
                }
                .sortedWith(
                    compareByDescending<ServerNode> { it.online }
                        .thenBy { it.hasUsernameBug }
                        .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE },
                )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
        ) {
            // Header + Live Probe Trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Server Diagnostics",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "${state.onlineServers} online • ${state.cleanOnlineServers} clean • ${state.offlineServers} down",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(
                    onClick = onProbeAll,
                    enabled = !state.probeProgress.isProbing,
                    modifier = Modifier.testTag("probe_servers_button"),
                ) {
                    if (state.probeProgress.isProbing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = PulseCyan,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_servers),
                            tint = PulseCyan,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            // Live probe progress bar
            AnimatedVisibility(visible = state.probeProgress.isProbing) {
                val p = state.probeProgress
                val frac = if (p.total > 0) p.completed.toFloat() / p.total.toFloat() else 0f
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = PulseCyan,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Probing ${p.completed}/${p.total} servers • ${p.onlineFound} responding...",
                        style = MaterialTheme.typography.labelSmall,
                        color = PulseCyan,
                    )
                }
            }

            // Audit summary strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AuditStatPill("TOTAL", "${state.totalServers}", ElectricSky, Modifier.weight(1f))
                AuditStatPill("ONLINE", "${state.onlineServers}", SignalEmerald, Modifier.weight(1f))
                AuditStatPill("CLEAN", "${state.cleanOnlineServers}", PulseCyan, Modifier.weight(1f))
                AuditStatPill("WARN", "${state.usernameBugCount}", SignalAmber, Modifier.weight(1f))
            }

            // Search bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .testTag("server_search_input"),
                placeholder = {
                    Text(
                        text = "Search IP, country, or SSH banner...",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.cd_search_servers),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = stringResource(R.string.cd_clear_search),
                            )
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = PulseCyan,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )

            // Filter Chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(ServerFilter.entries) { filter ->
                    val selected = state.activeFilter == filter
                    FilterChip(
                        selected = selected,
                        onClick = { onFilterChange(filter) },
                        label = {
                            Text(
                                text = filter.label,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = PulseCyan,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = PulseCyan,
                        ),
                        modifier = Modifier.testTag("filter_${filter.name.lowercase()}"),
                    )
                }
            }

            // Region Chips (26 countries)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    val isAutoSelected = state.settings.selectedRegion.isBlank() && state.settings.pinnedServerId.isBlank()
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable(onClick = onSelectAutoRegion)
                            .testTag("region_auto_chip"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isAutoSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isAutoSelected) PulseCyan else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = PulseCyan,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Fastest Auto",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isAutoSelected) PulseCyan else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                items(state.regions, key = { it.code }) { reg ->
                    val filtered = state.regionFilter.equals(reg.code, true)
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable { onRegionFilterToggle(reg.code) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (filtered) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (filtered) ElectricSky else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text = reg.flag)
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = reg.code,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${reg.onlineCount}/${reg.totalCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (reg.onlineCount > 0) SignalEmerald else SignalRed,
                                )
                            }
                        }
                    }
                }
            }

            // Optional Quick Action: connect to filtered region pool
            AnimatedVisibility(visible = state.regionFilter.isNotBlank()) {
                val r = state.regionFilter
                val summary = state.regions.firstOrNull { it.code.equals(r, true) }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .heightIn(min = 48.dp)
                        .clickable { onSelectRegion(r) },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, PulseCyan.copy(alpha = 0.6f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Use ${PsiphonConstants.regionFlag(r)} ${PsiphonConstants.regionName(r)} pool (${summary?.onlineCount ?: 0} online)",
                            style = MaterialTheme.typography.titleSmall,
                            color = PulseCyan,
                        )
                        Text(
                            text = "SELECT",
                            style = MaterialTheme.typography.labelLarge,
                            color = PulseCyan,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Server List
            if (filteredServers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No servers match the active filter",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filteredServers, key = { it.id }) { node ->
                        val isSelected = state.settings.pinnedServerId == node.id
                        ServerNodeRow(
                            node = node,
                            isSelected = isSelected,
                            onClick = { onSelectServer(node) },
                        )
                    }
                    item { Spacer(modifier = Modifier.height(12.dp)) }
                }
            }
        }
    }
}

@Composable
private fun AuditStatPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ServerNodeRow(
    node: ServerNode,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onClick)
            .testTag("server_row_${node.id}"),
        shape = MaterialTheme.shapes.small,
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (isSelected) PulseCyan else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = PsiphonConstants.regionFlag(node.region), style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = node.ip,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (node.online) SignalEmerald else SignalRed),
                            )
                            if (isSelected) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = PulseCyan,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Text(
                            text = buildString {
                                append(PsiphonConstants.regionName(node.region))
                                if (node.sshBanner.isNotBlank()) {
                                    append(" • ")
                                    append(node.sshBanner.removePrefix("SSH-2.0-"))
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                LatencyBadge(ms = if (node.online) node.latencyMs else -1)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (node.sshOpen) ProtocolTag("SSH:${node.sshPort}", SignalEmerald)
                if (node.osshOpen) ProtocolTag("OSSH:${node.osshPort}", PulseCyan)
                if (node.tlsOpen) ProtocolTag("TLS:${node.tlsPort}", ElectricSky)
                if (node.supportsQuic) ProtocolTag("QUIC", ElectricSky)
                if (node.supportsShadowsocks) ProtocolTag("SS", SignalAmber)
                if (node.hasUsernameBug) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(SignalAmber.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = SignalAmber,
                            modifier = Modifier.size(11.dp),
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "USER-FMT",
                            style = MaterialTheme.typography.labelSmall,
                            color = SignalAmber,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProtocolTag(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}
