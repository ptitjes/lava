package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId

/** Canonical `DocTypeId` constants for Lava's 3-stage prose document architecture. */
public object DocTypeIds {
    public const val TEXT: String = "lava:type:text"
    public const val MARKDOWN: String = "lava:type:markdown"
    public const val MARKDOWN_LD: String = "lava:type:markdown-ld"

    public val Text: DocTypeId = DocTypeId(TEXT)
    public val Markdown: DocTypeId = DocTypeId(MARKDOWN)
    public val MarkdownLd: DocTypeId = DocTypeId(MARKDOWN_LD)
}

public typealias DocumentState = io.github.ptitjes.lava.core.document.DocumentState

public typealias DocumentChangeEvent = io.github.ptitjes.lava.core.document.DocumentChangeEvent

public typealias TreeChangeEvent = io.github.ptitjes.lava.core.tree.TreeChangeEvent

public typealias RootItemState = io.github.ptitjes.lava.core.tree.RootItemState

public typealias TreeNodeItemState = io.github.ptitjes.lava.core.tree.TreeNodeItemState

public typealias UserIdentityState = io.github.ptitjes.lava.core.identity.UserIdentityState

public typealias ContactCardState = io.github.ptitjes.lava.core.identity.ContactCardState

public typealias StoredProfileIdentity = io.github.ptitjes.lava.core.identity.StoredProfileIdentity

public typealias DeviceCertificateState =
    io.github.ptitjes.lava.core.identity.DeviceCertificateState

public typealias EnrolledDeviceState = io.github.ptitjes.lava.core.identity.EnrolledDeviceState

public typealias PairingPayloadState = io.github.ptitjes.lava.core.identity.PairingPayloadState

public typealias MemberPolicyState = io.github.ptitjes.lava.core.access.MemberPolicyState

public typealias RootAccessPolicyState = io.github.ptitjes.lava.core.access.RootAccessPolicyState

public typealias KeyRatchetState = io.github.ptitjes.lava.core.access.KeyRatchetState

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

public typealias SearchDocumentMetadata = io.github.ptitjes.lava.core.tree.SearchDocumentMetadata

public typealias SearchResultItemState = io.github.ptitjes.lava.core.tree.SearchResultItemState

public typealias OutgoingReferenceKind = io.github.ptitjes.lava.core.tree.OutgoingReferenceKind

public typealias BacklinkItemState = io.github.ptitjes.lava.core.tree.BacklinkItemState

public typealias BacklinkGroupState = io.github.ptitjes.lava.core.tree.BacklinkGroupState

public typealias OutgoingReferenceState = io.github.ptitjes.lava.core.tree.OutgoingReferenceState

public typealias SemanticAssertionItemState =
    io.github.ptitjes.lava.core.tree.SemanticAssertionItemState

public typealias SemanticAssertionGroupState =
    io.github.ptitjes.lava.core.tree.SemanticAssertionGroupState

public typealias UnlinkedMentionItemState =
    io.github.ptitjes.lava.core.tree.UnlinkedMentionItemState

public typealias ForwardConnectionState = io.github.ptitjes.lava.core.tree.ForwardConnectionState

public typealias TypedRelationshipState = io.github.ptitjes.lava.core.tree.TypedRelationshipState

public typealias EntityItemState = io.github.ptitjes.lava.core.tree.EntityItemState

public enum class NetworkTransportMode {
    DirectP2P,
    Relay,
    Offline,
}

@Serializable
public data class PeerMetricsState(
    val peerId: ReplicaId,
    val displayName: String,
    val rttMillis: Long = 0L,
    val packetLossRate: Double = 0.0,
    val isConnected: Boolean = true,
    val transportMode: NetworkTransportMode = NetworkTransportMode.DirectP2P,
    val activeChannels: List<String> = emptyList(),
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
public data class NetworkSyncState(
    val isConnected: Boolean = false,
    val connectedPeerCount: Int = 0,
    val activeRooms: List<String> = emptyList(),
    val transportMode: NetworkTransportMode = NetworkTransportMode.Offline,
    val pendingSyncOperations: Int = 0,
    val avgRttMillis: Long = 0L,
    val avgPacketLossRate: Double = 0.0,
    val channelMetrics: List<ChannelSyncMetricsState> = emptyList(),
    val projectionWatermark: Long = 0L,
    val lastResyncTimestamp: Long = 0L,
    val lastProjectionRebuildTimestamp: Long = 0L,
)

/** Converts a string to a [ReplicaId]. */
public fun String.toReplicaId(): ReplicaId = ReplicaId(this)
