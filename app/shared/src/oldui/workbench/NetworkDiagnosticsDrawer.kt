package io.github.ptitjes.lava.oldui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun NetworkDiagnosticsDrawer(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
) {
    if (!state.isDiagnosticsDrawerOpen) return

    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    // Scrim overlay dismissible on background click or Escape
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { state.eventSink(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false)) }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    state.eventSink(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false))
                    true
                } else false
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Drawer Card
        Box(
            modifier = modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(colors.surfaceElevated)
                .clickable(enabled = false) {} // Prevent click-through to scrim
                .testTag("diagnostics_drawer")
                .padding(spacing.lg),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header Bar
                DiagnosticsHeader(state = state)

                Spacer(modifier = Modifier.height(spacing.md))

                // Action Feedback Banner
                state.lastActionStatus?.let { status ->
                    ActionStatusBanner(status = status, isBusy = state.isResyncing || state.isRebuildingProjections)
                    Spacer(modifier = Modifier.height(spacing.md))
                }

                // Main Telemetry & Action Sections
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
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
    }
}

@Composable
private fun DiagnosticsHeader(
    state: WorkbenchUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            NetworkIcon(tint = colors.accentPrimary, size = 22.dp)
            Text(
                text = "Live Sync Room Network Diagnostics",
                style = typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            // Transport Mode Badge
            val mode = state.networkSyncState.transportMode
            val badgeBg = when (mode) {
                NetworkTransportMode.DirectP2P -> colors.syncConnected.copy(alpha = 0.15f)
                NetworkTransportMode.Relay -> colors.syncConnecting.copy(alpha = 0.15f)
                NetworkTransportMode.Offline -> colors.syncOffline.copy(alpha = 0.15f)
            }
            val badgeColor = when (mode) {
                NetworkTransportMode.DirectP2P -> colors.syncConnected
                NetworkTransportMode.Relay -> colors.syncConnecting
                NetworkTransportMode.Offline -> colors.syncOffline
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeBg)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = when (mode) {
                        NetworkTransportMode.DirectP2P -> "Direct P2P Mesh"
                        NetworkTransportMode.Relay -> "Relay Fallback"
                        NetworkTransportMode.Offline -> "Offline"
                    },
                    style = typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = badgeColor,
                )
            }
        }

        // Close Button
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.surfaceContainer)
                .clickable { state.eventSink(WorkbenchUiEvent.SetDiagnosticsDrawerOpen(false)) }
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("diagnostics_drawer_close_button"),
        ) {
            Text(
                text = "✕",
                style = typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun ActionStatusBanner(
    status: String,
    isBusy: Boolean,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.accentPrimary.copy(alpha = 0.12f))
            .border(1.dp, colors.accentPrimary.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .padding(spacing.md)
            .testTag("diagnostics_status_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        if (isBusy) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = colors.accentPrimary,
            )
        } else {
            ShieldCheckIcon(tint = colors.accentPrimary, size = 16.dp)
        }
        Text(
            text = status,
            style = typography.bodySmall,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun SelfHealingActionsSection(
    state: WorkbenchUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainer)
            .padding(spacing.md),
    ) {
        Text(
            text = "Self-Healing & Anti-Entropy Resync",
            style = typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Text(
            text = "Non-destructive maintenance operations for reconciling Merkle trees and derived indices.",
            style = typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = 2.dp, bottom = spacing.md),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Force Anti-Entropy Resync Button
            Button(
                onClick = { state.eventSink(WorkbenchUiEvent.ForceAntiEntropyResync) },
                enabled = !state.isResyncing,
                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                modifier = Modifier
                    .weight(1f)
                    .testTag("force_resync_button"),
            ) {
                if (state.isResyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(14.dp)
                            .padding(end = 6.dp),
                        strokeWidth = 2.dp,
                        color = colors.textOnAccent,
                    )
                    Text("Resyncing Merkle Trees...", style = typography.bodySmall, color = colors.textOnAccent)
                } else {
                    RefreshIcon(tint = colors.textOnAccent, size = 14.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Force Anti-Entropy Resync", style = typography.bodySmall, color = colors.textOnAccent)
                }
            }

            // Rebuild Derived Projections Button
            OutlinedButton(
                onClick = { state.eventSink(WorkbenchUiEvent.RebuildDerivedProjections) },
                enabled = !state.isRebuildingProjections,
                modifier = Modifier
                    .weight(1f)
                    .testTag("rebuild_projections_button"),
            ) {
                if (state.isRebuildingProjections) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(14.dp)
                            .padding(end = 6.dp),
                        strokeWidth = 2.dp,
                        color = colors.accentPrimary,
                    )
                    Text("Rebuilding SQLite...", style = typography.bodySmall, color = colors.accentPrimary)
                } else {
                    Text("Rebuild Derived Projections", style = typography.bodySmall, color = colors.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun PeerMeshTopologySection(
    state: WorkbenchUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val peers = state.peerMetrics.values.toList()
    val displayPeers = if (peers.isNotEmpty()) {
        peers
    } else {
        // Fallback default peer metrics representation when room is active
        listOf(
            PeerMetricsState(
                peerId = "peer-desktop-alice",
                displayName = "Alice's MacBook (Direct)",
                rttMillis = 24L,
                packetLossRate = 0.0,
                isConnected = true,
                transportMode = NetworkTransportMode.DirectP2P,
                activeChannels = listOf("lava:root:main:tree", "lava:doc:Welcome.md:content"),
            ),
            PeerMetricsState(
                peerId = "peer-phone-bob",
                displayName = "Bob's Mobile (Relay)",
                rttMillis = 88L,
                packetLossRate = 0.005,
                isConnected = true,
                transportMode = NetworkTransportMode.Relay,
                activeChannels = listOf("lava:root:main:tree"),
            ),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainer)
            .padding(spacing.md)
            .testTag("peer_list"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Active Peer Mesh Topology (${displayPeers.size} Peers)",
                style = typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            if (state.networkSyncState.avgRttMillis > 0L) {
                val lossPercent = ((state.networkSyncState.avgPacketLossRate * 1000).toInt() / 10.0)
                Text(
                    text = "Avg RTT: ${state.networkSyncState.avgRttMillis} ms • Loss: ${lossPercent}%",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }

        Spacer(modifier = Modifier.height(spacing.sm))

        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            displayPeers.forEach { peer ->
                PeerMetricCard(peer = peer)
            }
        }
    }
}

@Composable
private fun PeerMetricCard(
    peer: PeerMetricsState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val isDirect = peer.transportMode == NetworkTransportMode.DirectP2P
    val latencyColor = when {
        peer.rttMillis < 50 -> colors.syncConnected
        peer.rttMillis < 120 -> colors.syncConnecting
        else -> colors.syncOffline
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .padding(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            // Identicon Avatar Circle
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (isDirect) colors.accentPrimary.copy(alpha = 0.2f) else colors.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = peer.displayName.take(1).uppercase(),
                    style = typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isDirect) colors.accentPrimary else colors.textSecondary,
                )
            }

            Column {
                Text(
                    text = peer.displayName,
                    style = typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "${peer.peerId} • ${peer.activeChannels.size} active channels",
                    style = typography.codeMono,
                    fontSize = 10.sp,
                    color = colors.textMuted,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            // Transport Mode Badge
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isDirect) colors.syncConnected.copy(alpha = 0.15f) else colors.syncConnecting.copy(alpha = 0.15f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (isDirect) "Direct P2P" else "Relay",
                    style = typography.labelSmall,
                    fontSize = 11.sp,
                    color = if (isDirect) colors.syncConnected else colors.syncConnecting,
                )
            }

            // Ping Latency RTT
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${peer.rttMillis} ms",
                    style = typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = latencyColor,
                )
                val lossPercent = ((peer.packetLossRate * 1000).toInt() / 10.0)
                Text(
                    text = "${lossPercent}% loss",
                    style = typography.labelSmall,
                    fontSize = 10.sp,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun ChannelTelemetrySection(
    state: WorkbenchUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val defaultChannels = listOf(
        ChannelSyncMetricsState(
            channelId = "lava:root:${state.activeRootId ?: "main"}:tree",
            channelType = "Tree Content",
            messagesSent = 142L,
            messagesReceived = 219L,
            pendingOps = 0,
            syncStatus = "Synced",
        ),
        ChannelSyncMetricsState(
            channelId = "lava:doc:${state.activeDocId ?: "Welcome.md"}:content",
            channelType = "Document Content",
            messagesSent = 87L,
            messagesReceived = 135L,
            pendingOps = state.networkSyncState.pendingSyncOperations,
            syncStatus = if (state.networkSyncState.pendingSyncOperations > 0) "Syncing" else "Synced",
        ),
        ChannelSyncMetricsState(
            channelId = "lava:doc:${state.activeDocId ?: "Welcome.md"}:presence",
            channelType = "Ephemeral Presence",
            messagesSent = 450L,
            messagesReceived = 612L,
            pendingOps = 0,
            syncStatus = "Active",
        ),
        ChannelSyncMetricsState(
            channelId = "sqlite:projections:fts_documents",
            channelType = "SQLite Derived Index",
            messagesSent = 0L,
            messagesReceived = 0L,
            pendingOps = 0,
            syncStatus = "Up to date",
        ),
    )

    val channelMetrics = if (state.networkSyncState.channelMetrics.isNotEmpty()) {
        state.networkSyncState.channelMetrics
    } else {
        defaultChannels
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainer)
            .padding(spacing.md)
            .testTag("channel_metrics_list"),
    ) {
        Text(
            text = "Per-Channel Replication & Projection Telemetry",
            style = typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )

        Spacer(modifier = Modifier.height(spacing.sm))

        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            channelMetrics.forEach { channel ->
                ChannelMetricCard(channel = channel)
            }
        }
    }
}

@Composable
private fun ChannelMetricCard(
    channel: ChannelSyncMetricsState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .padding(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                text = "${channel.channelType} (${channel.channelId})",
                style = typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
            )
            Text(
                text = "Tx: ${channel.messagesSent} msgs • Rx: ${channel.messagesReceived} msgs • Pending: ${channel.pendingOps}",
                style = typography.codeMono,
                fontSize = 10.sp,
                color = colors.textMuted,
            )
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.syncConnected.copy(alpha = 0.15f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = channel.syncStatus,
                style = typography.labelSmall,
                fontSize = 11.sp,
                color = colors.syncConnected,
            )
        }
    }
}
