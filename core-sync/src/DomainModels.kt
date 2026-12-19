package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId

@Serializable
public data class PresenceCaret(
    val peerId: ReplicaId,
    val displayName: String,
    val offset: Int,
    val selectionStart: Int? = null,
    val selectionEnd: Int? = null,
    val colorIndex: Int = 0,
    val lastActiveTimestamp: Long = 0L,
    val pingLatencyMs: Long = 20L,
    val activeBlockId: String? = null,
    val caretAnchor: CaretAnchor? = null,
    val selectionStartAnchor: CaretAnchor? = null,
    val selectionEndAnchor: CaretAnchor? = null,
    val personaId: String? = null,
    val actingForPersonaId: String? = null,
    val actingForDisplayName: String? = null,
) {
    public fun resolveOffset(rope: TextRope<*>): Int =
        caretAnchor?.let { rope.resolveCaretAnchor(it) } ?: offset.coerceIn(0, rope.length)

    public fun resolveSelectionStart(rope: TextRope<*>): Int? =
        selectionStartAnchor?.let { rope.resolveCaretAnchor(it) }
            ?: selectionStart?.coerceIn(0, rope.length)

    public fun resolveSelectionEnd(rope: TextRope<*>): Int? =
        selectionEndAnchor?.let { rope.resolveCaretAnchor(it) }
            ?: selectionEnd?.coerceIn(0, rope.length)
}

@Serializable
public data class PresenceState(
    val docId: DocId,
    val localPeerId: ReplicaId,
    val remoteCarets: List<PresenceCaret> = emptyList(),
)

public enum class NetworkTransportMode {
    DirectP2P,
    Relay,
    Offline,
}

@Serializable
public data class CommitAttribution(
    val rootId: RootId,
    val key: RootSyncKey,
    val originReplicaId: ReplicaId,
    val authorPersonaId: String,
    val authorDisplayName: String,
    val signerDeviceDidKey: String,
    val isSigned: Boolean,
    val actingForPersonaId: String? = null,
    val actingForDisplayName: String? = null,
    val delegationId: String? = null,
    val timestampMillis: Long = 0L,
)

@Serializable
public data class PeerMetricsState(
    val peerId: ReplicaId,
    val displayName: String,
    val rttMillis: Long = 0L,
    val packetLossRate: Double = 0.0,
    val isConnected: Boolean = true,
    val transportMode: NetworkTransportMode = NetworkTransportMode.DirectP2P,
    val activeChannels: List<String> = emptyList(),
    val personaId: String? = null,
    val actingForPersonaId: String? = null,
    val actingForDisplayName: String? = null,
)

@Serializable
public data class ChannelSyncMetricsState(
    val channelId: String,
    val channelType: String = "Document",
    val messagesSent: Long = 0L,
    val messagesReceived: Long = 0L,
    val pendingOps: Int = 0,
    val syncStatus: String = "Synced",
    val lastSyncTimestamp: Long = 0L,
)

@Serializable
public sealed interface HubConnectionStatus {
    @Serializable public data object Unconfigured : HubConnectionStatus

    @Serializable public data object Idle : HubConnectionStatus

    @Serializable public data object Connecting : HubConnectionStatus

    @Serializable public data object Connected : HubConnectionStatus

    @Serializable
    public data class Error(
        public val reason: String,
    ) : HubConnectionStatus
}

@Serializable
public data class NetworkSyncState(
    val isConnected: Boolean = false,
    val connectedPeerCount: Int = 0,
    val activeRooms: List<String> = emptyList(),
    val transportMode: NetworkTransportMode = NetworkTransportMode.Offline,
    val activePlies: List<String> = emptyList(),
    val isHubConfigured: Boolean = false,
    val hubConnectionStatus: HubConnectionStatus = HubConnectionStatus.Unconfigured,
    val pendingSyncOperations: Int = 0,
    val avgRttMillis: Long = 0L,
    val avgPacketLossRate: Double = 0.0,
    val channelMetrics: List<ChannelSyncMetricsState> = emptyList(),
    val projectionWatermark: Long = 0L,
    val lastResyncTimestamp: Long = 0L,
    val lastProjectionRebuildTimestamp: Long = 0L,
)
