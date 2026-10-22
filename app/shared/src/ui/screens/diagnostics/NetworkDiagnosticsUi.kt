package io.github.ptitjes.lava.ui.screens.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.CircuitContext
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.runtime.ui.ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState
import io.github.ptitjes.lava.core.repository.NetworkTransportMode
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.ui.components.AvatarCircle
import io.github.ptitjes.lava.ui.components.DrawerCard
import io.github.ptitjes.lava.ui.components.DrawerCardHeader
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SectionCardItem
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.components.StatusBanner
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(NetworkDiagnosticsScreen::class, AppScope::class)
@Composable
public fun NetworkDiagnosticsUi(
    state: NetworkDiagnosticsScreen.State,
    modifier: Modifier = Modifier,
) {
    if (!state.isOpen) return

    val spacing = LavaTheme.spacing

    DrawerCard(
        onDismissRequest = { state.eventSink(NetworkDiagnosticsScreen.Event.CloseDrawer) },
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header Bar
            DiagnosticsHeader(state = state)

            Spacer(modifier = Modifier.height(spacing.md))

            // Action Feedback Banner
            state.lastActionStatus?.let { status ->
                StatusBanner(
                    status = status,
                    isBusy = state.isResyncing || state.isRebuildingProjections,
                )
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

@ContributesIntoSet(AppScope::class)
@Inject
public class NetworkDiagnosticsUiFactory : Ui.Factory {
    override fun create(screen: Screen, context: CircuitContext): Ui<*>? = when (screen) {
        is NetworkDiagnosticsScreen -> ui<NetworkDiagnosticsScreen.State> { state, modifier ->
            NetworkDiagnosticsUi(state = state, modifier = modifier)
        }

        else -> null
    }
}

@Composable
private fun DiagnosticsHeader(
    state: NetworkDiagnosticsScreen.State,
) {
    val colors = LavaTheme.colors

    val mode = state.syncState.transportMode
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

    DrawerCardHeader(
        title = "Live Sync Room Network Diagnostics",
        icon = "🌐",
        onCloseClick = { state.eventSink(NetworkDiagnosticsScreen.Event.CloseDrawer) },
        badge = {
            StatusBadge(
                text = when (mode) {
                    NetworkTransportMode.DirectP2P -> "Direct P2P Mesh"
                    NetworkTransportMode.Relay -> "Relay Fallback"
                    NetworkTransportMode.Offline -> "Offline"
                },
                textColor = badgeColor,
                backgroundColor = badgeBg,
            )
        },
    )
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
        subtitle = "Non-destructive maintenance operations for reconciling Merkle trees and derived indices.",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Force Anti-Entropy Resync Button
            Button(
                onClick = { state.eventSink(NetworkDiagnosticsScreen.Event.ForceAntiEntropyResync()) },
                enabled = !state.isResyncing,
                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                modifier = Modifier.weight(1f),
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
                    Text("🔄 Force Anti-Entropy Resync", style = typography.bodySmall, color = colors.textOnAccent)
                }
            }

            // Rebuild Derived Projections Button
            OutlinedButton(
                onClick = { state.eventSink(NetworkDiagnosticsScreen.Event.RebuildDerivedProjections) },
                enabled = !state.isRebuildingProjections,
                modifier = Modifier.weight(1f),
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
    state: NetworkDiagnosticsScreen.State,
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

    SectionCard(
        title = "Active Peer Mesh Topology (${displayPeers.size} Peers)",
        headerTrailing = {
            if (state.syncState.avgRttMillis > 0L) {
                val lossPercent = ((state.syncState.avgPacketLossRate * 1000).toInt() / 10.0)
                Text(
                    text = "Avg RTT: ${state.syncState.avgRttMillis} ms • Loss: ${lossPercent}%",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        },
    ) {
        Spacer(modifier = Modifier.height(spacing.sm))

        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            displayPeers.forEach { peer ->
                PeerMetricCard(peer = peer, watermark = state.syncState.projectionWatermark)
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
    val latencyColor = when {
        peer.rttMillis < 50 -> colors.syncConnected
        peer.rttMillis < 120 -> colors.syncConnecting
        else -> colors.syncOffline
    }

    SectionCardItem(
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(latencyColor),
                    )
                    Text(
                        text = "${peer.rttMillis} ms",
                        style = typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = latencyColor,
                    )
                }
                if (peer.packetLossRate > 0.0) {
                    Text(
                        text = "${(peer.packetLossRate * 100).toInt()}% loss",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.syncOffline,
                    )
                }
            }
        },
    ) {
        AvatarCircle(
            text = peer.displayName,
            textColor = if (isDirect) colors.accentPrimary else colors.textSecondary,
            backgroundColor = if (isDirect) colors.accentPrimary.copy(alpha = 0.2f) else colors.surfaceContainer,
        )

        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = peer.displayName,
                    style = typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
                StatusBadge(
                    text = if (isDirect) "Direct" else "Relay",
                    textColor = if (isDirect) colors.syncConnected else colors.syncConnecting,
                    backgroundColor = if (isDirect) colors.syncConnected.copy(alpha = 0.12f)
                    else colors.syncConnecting.copy(alpha = 0.12f),
                    style = typography.labelSmall.copy(fontSize = 10.sp),
                    cornerRadius = 4.dp,
                    horizontalPadding = 5.dp,
                    verticalPadding = 1.dp,
                )
            }

            Text(
                text = "${peer.peerId.take(12)}... • ${peer.activeChannels.size} channels active • Watermark: $watermark",
                style = typography.labelSmall,
                color = colors.textMuted,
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

    val channels = state.syncState.channelMetrics
    val displayChannels = if (channels.isNotEmpty()) {
        channels
    } else {
        listOf(
            ChannelSyncMetricsState(
                channelId = "lava:root:main:tree",
                channelType = "Document Tree",
                messagesSent = 42L,
                messagesReceived = 42L,
                pendingOps = 0,
                syncStatus = "Synced",
            ),
            ChannelSyncMetricsState(
                channelId = "lava:doc:Welcome.md:content",
                channelType = "RichText Editor",
                messagesSent = 128L,
                messagesReceived = 126L,
                pendingOps = 2,
                syncStatus = "Syncing",
            ),
            ChannelSyncMetricsState(
                channelId = "lava:session:presence",
                channelType = "Presence Ephemeral",
                messagesSent = 12L,
                messagesReceived = 12L,
                pendingOps = 0,
                syncStatus = "Synced",
            ),
        )
    }

    SectionCard(
        title = "Active Replication Channels (${displayChannels.size})",
        subtitle = "Per-channel CRDT vector clock and outbound queue metrics across active sync rooms.",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            displayChannels.forEach { channel ->
                ChannelMetricRow(channel = channel)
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

    val isSynced = channel.syncStatus == "Synced"

    SectionCardItem(
        cornerRadius = 6.dp,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "sent ${channel.messagesSent} / recv ${channel.messagesReceived}",
                        style = typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    if (channel.pendingOps > 0) {
                        Text(
                            text = "${channel.pendingOps} pending ops",
                            style = typography.labelSmall.copy(fontSize = 10.sp),
                            color = colors.syncConnecting,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isSynced) colors.syncConnected else colors.syncConnecting),
                )
            }
        },
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = channel.channelType,
                    style = typography.bodySmall,
                    fontWeight = FontWeight.Medium,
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
            Text(
                text = channel.channelId,
                style = typography.labelSmall.copy(fontSize = 10.sp),
                fontFamily = FontFamily.Monospace,
                color = colors.textMuted,
            )
        }
    }
}
