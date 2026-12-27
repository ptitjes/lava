package io.github.ptitjes.lava.ui.workbench.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.sync.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.github.ptitjes.lava.core.sync.NetworkTransportMode
import io.github.ptitjes.lava.core.sync.PeerMetricsState
import io.github.ptitjes.lava.ui.components.AvatarCircle
import io.github.ptitjes.lava.ui.components.DrawerCardHeader
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SectionCardItem
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.components.StatusBanner
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaProgressIndicator
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.screens.workbench.RefreshIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(NetworkDiagnosticsScreen::class, AppScope::class)
@Inject
@Composable
public fun NetworkDiagnosticsUi(
    state: NetworkDiagnosticsScreen.State,
    modifier: Modifier = Modifier,
) {
    if (!state.isOpen) return
    NetworkDiagnosticsContent(
        state = state,
        modifier = modifier,
    )
}

@Composable
private fun NetworkDiagnosticsContent(
    state: NetworkDiagnosticsScreen.State,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxSize().padding(spacing.md),
    ) {
        // Header Bar
        DiagnosticsHeader(state = state)

        Spacer(modifier = Modifier.height(spacing.md))

        // Action Feedback Banner
        state.maintenanceStatus.statusText?.let { status ->
            StatusBanner(
                status = status,
                isBusy = state.maintenanceStatus.isBusy,
            )
            Spacer(modifier = Modifier.height(spacing.md))
        }

        // Main Telemetry & Action Sections
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            // Section 1: Self-Healing Actions
            item {
                SelfHealingActionsSection(state = state)
            }

            // Section 2: Active Peer Mesh Topology & Transport Modes
            item {
                PeerMeshTopologySection(state = state)
            }

            // Section 3: Per-Channel Synchronization Telemetry
            item {
                ChannelTelemetrySection(state = state)
            }
        }
    }
}

@Composable
private fun DiagnosticsHeader(
    state: NetworkDiagnosticsScreen.State,
) {
    val colors = LavaTheme.colors

    val mode = state.syncState.transportMode
    val badgeBg =
        when (mode) {
            NetworkTransportMode.DirectP2P -> colors.syncConnected.copy(alpha = 0.15f)
            NetworkTransportMode.Relay -> colors.syncConnecting.copy(alpha = 0.15f)
            NetworkTransportMode.Offline -> colors.syncOffline.copy(alpha = 0.15f)
        }
    val badgeColor =
        when (mode) {
            NetworkTransportMode.DirectP2P -> colors.syncConnected
            NetworkTransportMode.Relay -> colors.syncConnecting
            NetworkTransportMode.Offline -> colors.syncOffline
        }

    DrawerCardHeader(
        title = "Live Sync Room Network Diagnostics",
        icon = LavaIcons.globe,
        onCloseClick = { state.eventSink(NetworkDiagnosticsScreen.Event.CloseDrawer) },
        badge = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusBadge(
                    text =
                        when (mode) {
                            NetworkTransportMode.DirectP2P -> "Direct P2P Mesh"
                            NetworkTransportMode.Relay -> "Relay Fallback"
                            NetworkTransportMode.Offline -> "Offline"
                        },
                    textColor = badgeColor,
                    backgroundColor = badgeBg,
                )
                HubStatusBadge(hubStatus = state.syncState.hubConnectionStatus)
            }
        },
    )
}

@Composable
private fun HubStatusBadge(hubStatus: HubConnectionStatus) {
    val colors = LavaTheme.colors
    when (hubStatus) {
        is HubConnectionStatus.Unconfigured -> Unit
        is HubConnectionStatus.Idle -> {
            StatusBadge(
                text = "Hub: Idle",
                textColor = colors.accentPrimary,
                backgroundColor = colors.accentPrimary.copy(alpha = 0.15f),
            )
        }
        is HubConnectionStatus.Connecting -> {
            StatusBadge(
                text = "Hub: Connecting...",
                textColor = colors.accentPrimary,
                backgroundColor = colors.accentPrimary.copy(alpha = 0.15f),
            )
        }
        is HubConnectionStatus.Connected -> {
            StatusBadge(
                text = "Hub: Connected",
                textColor = colors.syncSynced,
                backgroundColor = colors.syncSynced.copy(alpha = 0.15f),
            )
        }
        is HubConnectionStatus.Error -> {
            StatusBadge(
                text = "Hub: Error (${hubStatus.reason})",
                textColor = colors.syncOffline,
                backgroundColor = colors.syncOffline.copy(alpha = 0.15f),
            )
        }
    }
}

@Composable
private fun SelfHealingActionsSection(
    state: NetworkDiagnosticsScreen.State,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    SectionCard(
        title = "Self-Healing & Anti-Entropy Resync",
        subtitle =
            "Non-destructive maintenance operations for reconciling Merkle trees and derived indices.",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Force Anti-Entropy Resync Button
            val isResyncing =
                state.maintenanceStatus is NetworkDiagnosticsScreen.MaintenanceStatus.Resyncing
            LavaButton(
                onClick = {
                    state.eventSink(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync())
                },
                enabled = !state.maintenanceStatus.isBusy,
                modifier = Modifier.weight(1f),
            ) {
                if (isResyncing) {
                    LavaProgressIndicator(
                        modifier = Modifier.size(14.dp).padding(end = 6.dp),
                    )
                    LavaText(
                        "Resyncing Merkle Trees...",
                        style = typography.bodySmall,
                        color = colors.textOnAccent,
                    )
                } else {
                    RefreshIcon(
                        tint = colors.textOnAccent,
                        size = 14.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    LavaText(
                        "Force Anti-Entropy Resync",
                        style = typography.bodySmall,
                        color = colors.textOnAccent,
                    )
                }
            }

            // Rebuild Derived Projections Button
            val isRebuildingProjections =
                state.maintenanceStatus is
                    NetworkDiagnosticsScreen.MaintenanceStatus.RebuildingProjections
            LavaOutlinedButton(
                onClick = {
                    state.eventSink(NetworkDiagnosticsScreen.Event.RebuildDerivedProjections)
                },
                enabled = !state.maintenanceStatus.isBusy,
                modifier = Modifier.weight(1f),
            ) {
                if (isRebuildingProjections) {
                    LavaProgressIndicator(
                        modifier = Modifier.size(14.dp).padding(end = 6.dp),
                    )
                    LavaText(
                        "Rebuilding SQLite...",
                        style = typography.bodySmall,
                        color = colors.accentPrimary,
                    )
                } else {
                    LavaText(
                        "Rebuild Derived Projections",
                        style = typography.bodySmall,
                        color = colors.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PeerMeshTopologySection(
    state: NetworkDiagnosticsScreen.State,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val displayPeers = state.peerMetrics.values.toList()

    SectionCard(
        title = "Active Peer Mesh Topology (${displayPeers.size} Peers)",
        headerTrailing = {
            if (state.syncState.avgRttMillis > 0L) {
                val lossPercent = ((state.syncState.avgPacketLossRate * 1000).toInt() / 10.0)
                LavaText(
                    text = "Avg RTT: ${state.syncState.avgRttMillis} ms • Loss: ${lossPercent}%",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        },
    ) {
        if (state.syncState.activePlies.isNotEmpty()) {
            Spacer(modifier = Modifier.height(spacing.sm))
            ActivePliesRow(activePlies = state.syncState.activePlies)
        }

        if (displayPeers.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = spacing.md),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = "No active peers connected in mesh.",
                    style = typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        } else {
            Spacer(modifier = Modifier.height(spacing.sm))

            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                displayPeers.forEach { peer ->
                    PeerMetricCard(peer = peer, watermark = state.syncState.projectionWatermark)
                }
            }
        }
    }
}

@Composable
private fun PeerMetricCard(
    peer: PeerMetricsState,
    watermark: Long,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val isDirect = peer.transportMode == NetworkTransportMode.DirectP2P

    SectionCardItem(
        trailing = { PeerMetricLatency(peer = peer) },
    ) {
        AvatarCircle(
            text = peer.displayName,
            textColor = if (isDirect) colors.accentPrimary else colors.textSecondary,
            backgroundColor =
                if (isDirect) colors.accentPrimary.copy(alpha = 0.2f) else colors.surfaceContainer,
        )

        Column {
            PeerMetricHeaderRow(peer = peer, isDirect = isDirect)
            LavaText(
                text =
                    "${peer.peerId.value.take(12)}... • ${peer.activeChannels.size} channels active • Watermark: $watermark",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeerMetricHeaderRow(
    peer: PeerMetricsState,
    isDirect: Boolean,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val actingForName =
        peer.actingForDisplayName?.takeIf { it.isNotBlank() }
            ?: peer.actingForPersonaId?.takeIf { it.isNotBlank() }

    FlowRow(
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        LavaText(
            text = peer.displayName,
            style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
        if (actingForName != null) {
            StatusBadge(
                text = "acting for $actingForName",
                textColor = colors.accentPrimary,
                backgroundColor = colors.accentSelected,
                style = typography.labelSmall,
                cornerRadius = 4.dp,
                horizontalPadding = spacing.xs,
                verticalPadding = 1.dp,
            )
        }
        StatusBadge(
            text = if (isDirect) "Direct" else "Relay",
            textColor = if (isDirect) colors.syncConnected else colors.syncConnecting,
            backgroundColor =
                if (isDirect) colors.syncConnected.copy(alpha = 0.12f)
                else colors.syncConnecting.copy(alpha = 0.12f),
            style = typography.labelSmall.copy(fontSize = 10.sp),
            cornerRadius = 4.dp,
            horizontalPadding = 5.dp,
            verticalPadding = 1.dp,
        )
    }
}

@Composable
private fun PeerMetricLatency(peer: PeerMetricsState) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val latencyColor =
        when {
            peer.rttMillis < 50 -> colors.syncConnected
            peer.rttMillis < 120 -> colors.syncConnecting
            else -> colors.syncOffline
        }

    Column(horizontalAlignment = Alignment.End) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier.size(8.dp).clip(CircleShape).background(latencyColor),
            )
            LavaText(
                text = "${peer.rttMillis} ms",
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = latencyColor,
            )
        }
        if (peer.packetLossRate > 0.0) {
            LavaText(
                text = "${(peer.packetLossRate * 100).toInt()}% loss",
                style = typography.labelSmall.copy(fontSize = 10.sp),
                color = colors.syncOffline,
            )
        }
    }
}

@Composable
private fun ChannelTelemetrySection(
    state: NetworkDiagnosticsScreen.State,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val displayChannels = state.syncState.channelMetrics

    SectionCard(
        title = "Active Replication Channels (${displayChannels.size})",
        subtitle =
            "Per-channel CRDT vector clock and outbound queue metrics across active sync rooms.",
    ) {
        if (displayChannels.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = spacing.md),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = "No active replication channels.",
                    style = typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        } else {
            Spacer(modifier = Modifier.height(spacing.sm))

            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                displayChannels.forEach { channel ->
                    ChannelMetricRow(channel = channel)
                }
            }
        }
    }
}

@Composable
private fun ChannelMetricRow(
    channel: ChannelSyncMetricsState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val isSynced = channel.syncStatus.startsWith("Synced")

    SectionCardItem(
        cornerRadius = 6.dp,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    LavaText(
                        text = "sent ${channel.messagesSent} / recv ${channel.messagesReceived}",
                        style =
                            typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        color = colors.textPrimary,
                    )
                    if (channel.pendingOps > 0) {
                        LavaText(
                            text = "${channel.pendingOps} pending ops",
                            style = typography.labelSmall.copy(fontSize = 10.sp),
                            color = colors.syncConnecting,
                        )
                    }
                }

                Box(
                    modifier =
                        Modifier.size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSynced) colors.syncConnected else colors.syncConnecting,
                            ),
                )
            }
        },
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LavaText(
                    text = channel.channelType,
                    style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                )
                StatusBadge(
                    text = channel.syncStatus,
                    textColor = if (isSynced) colors.syncConnected else colors.syncConnecting,
                    backgroundColor = colors.surfaceContainer,
                    style = typography.labelSmall.copy(fontSize = 10.sp),
                    fontFamily = FontFamily.Monospace,
                    cornerRadius = 4.dp,
                    horizontalPadding = 5.dp,
                    verticalPadding = 1.dp,
                )
            }
            LavaText(
                text = channel.channelId,
                style =
                    typography.labelSmall.copy(fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                color = colors.textMuted,
            )
        }
    }
}
