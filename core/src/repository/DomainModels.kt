package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.tree.RootManifest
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

@Serializable
public data class DocumentState(
    val docId: DocId,
    val rootId: RootId,
    val title: String,
    val text: String,
    val lamportClock: Long = 0L,
    val isLoaded: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
)

public sealed class DocumentChangeEvent {
    public abstract val docId: DocId
    public abstract val isLocal: Boolean

    public data class ContentChanged(
        override val docId: DocId,
        val markdownText: String,
        val plainText: String = markdownText,
        val rootId: RootId? = null,
        val title: String = docId.value,
        val causalWatermark: Int = 1,
        val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        val quads: List<Quad> = emptyList(),
        override val isLocal: Boolean = true,
    ) : DocumentChangeEvent()

    public data class TitleChanged(
        override val docId: DocId,
        val newTitle: String,
        val rootId: RootId? = null,
        val markdownText: String = "",
        val causalWatermark: Int = 1,
        val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        override val isLocal: Boolean = true,
    ) : DocumentChangeEvent()
}

public sealed class TreeChangeEvent {
    public abstract val rootId: RootId

    public data class RootOpened(
        override val rootId: RootId,
        val manifest: RootManifest,
        val nodes: List<TreeNodeItemState>,
    ) : TreeChangeEvent()

    public data class RootRenamed(
        override val rootId: RootId,
        val newName: String,
    ) : TreeChangeEvent()

    public data class NodeMutated(
        override val rootId: RootId,
        val nodeId: String,
        val docId: DocId?,
        val title: String?,
        val causalWatermark: Int,
        val isLocal: Boolean = true,
    ) : TreeChangeEvent()

    public data class NodeDeleted(
        override val rootId: RootId,
        val nodeId: String,
        val parentId: String?,
        val docId: DocId?,
    ) : TreeChangeEvent()

    public data class DocRefCreated(
        override val rootId: RootId,
        val nodeId: String,
        val docId: DocId,
        val title: String,
    ) : TreeChangeEvent()

    public data class PinChanged(
        override val rootId: RootId,
        val nodeId: String,
        val isPinned: Boolean,
    ) : TreeChangeEvent()

    public data class RootsChanged(
        override val rootId: RootId = RootId(""),
        val roots: List<RootItemState>,
    ) : TreeChangeEvent()
}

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

@Serializable
public data class RootItemState(
    val rootId: RootId,
    val name: String,
    val createdAt: Long = 0L,
    val isShared: Boolean = false,
    val role: AccessRole = AccessRole.Owner,
    val isPinned: Boolean = false,
)

@Serializable
public sealed class TreeNodeItemState {
    public abstract val nodeId: String
    public abstract val rootId: RootId
    public abstract val parentId: String?
    public abstract val name: String
    public abstract val sortOrder: Double
    public abstract val isPinned: Boolean

    @Serializable
    public data class Folder(
        override val nodeId: String,
        override val rootId: RootId,
        override val parentId: String?,
        override val name: String,
        override val sortOrder: Double,
        override val isPinned: Boolean = false,
        val childCount: Int = 0,
    ) : TreeNodeItemState()

    @Serializable
    public data class DocRef(
        override val nodeId: String,
        override val rootId: RootId,
        override val parentId: String?,
        override val name: String,
        override val sortOrder: Double,
        override val isPinned: Boolean = false,
        val docId: DocId,
        val docTypeId: DocTypeId,
    ) : TreeNodeItemState()

    @Serializable
    public data class DocAlias(
        override val nodeId: String,
        override val rootId: RootId,
        override val parentId: String?,
        override val name: String,
        override val sortOrder: Double,
        override val isPinned: Boolean = false,
        val docId: DocId,
        val docTypeId: DocTypeId,
        val isBroken: Boolean = false,
        val targetPath: String? = null,
    ) : TreeNodeItemState()
}

@Serializable
public data class UserIdentityState(
    val userId: String,
    val masterPublicKeyHex: String,
    val deviceSigningPublicKeyHex: String? = null,
    val deviceEncryptionPublicKeyHex: String? = null,
)

@Serializable
public data class ContactCardState(
    val userId: String,
    val displayName: String,
    val masterPublicKeyHex: String,
    val encryptionPublicKeyHex: String = "",
    val rendezvousHint: String? = null,
    val verifiedAt: Long = 0L,
)

@Serializable
public data class StoredProfileIdentity(
    val peerId: ReplicaId,
    val masterPrivateKeyHex: String,
    val masterPublicKeyHex: String,
    val deviceSigningPrivateKeyHex: String,
    val deviceSigningPublicKeyHex: String,
    val deviceEncryptionPrivateKeyHex: String,
    val deviceEncryptionPublicKeyHex: String,
    val deviceCertificate: DeviceCertificate,
    val personalSyncSecretHex: String? = null,
)

@Serializable
public data class DeviceCertificateState(
    val userId: String,
    val deviceSigningPublicKeyHex: String,
    val deviceEncryptionPublicKeyHex: String,
    val signatureHex: String,
    val issuedAt: Long = 0L,
    val deviceName: String? = null,
)

@Serializable
public data class EnrolledDeviceState(
    val deviceId: String,
    val deviceName: String,
    val deviceSigningPublicKeyHex: String,
    val deviceEncryptionPublicKeyHex: String,
    val enrolledAt: Long = 0L,
    val isRevoked: Boolean = false,
    val isCurrentDevice: Boolean = false,
    val signatureHex: String? = null,
)

@Serializable
public data class PairingPayloadState(
    val rendezvousToken: String,
    val masterPublicKeyHex: String,
    val sasCode: String,
    val expiresAt: Long,
    val pairingUri: String = "",
    val ephemeralPublicKeyHex: String = "",
    val deviceFingerprint: String = "",
    val deviceSigningPublicKeyHex: String = "",
    val deviceEncryptionPublicKeyHex: String = "",
)

@Serializable
public data class MemberPolicyState(
    val userId: String,
    val role: AccessRole,
    val addedAt: Long,
    val isRevoked: Boolean = false,
)

@Serializable
public data class RootAccessPolicyState(
    val rootId: RootId,
    val epoch: Long = 0L,
    val members: List<MemberPolicyState> = emptyList(),
)

@Serializable
public data class KeyRatchetState(
    val newEpoch: Long,
    val previousEpoch: Long,
    val revokedUserId: String,
    val encapsulatedMembers: List<String> = emptyList(),
)

@Serializable
public data class SearchDocumentMetadata(
    val docId: DocId,
    val rootId: RootId,
    val title: String,
    val path: String = "",
    val isPinned: Boolean = false,
    val lastModified: Long = 0L,
    val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
)

@Serializable
public data class SearchResultItemState(
    val docId: DocId,
    val rootId: RootId,
    val title: String,
    val snippet: String,
    val score: Double = 1.0,
    val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
    val path: String = "",
    val isPinned: Boolean = false,
    val lastModified: Long = 0L,
)

public enum class OutgoingReferenceKind {
    DOCUMENT,
    CANONICAL_URL,
    WEB_LINK,
    ENTITY,
}

@Serializable
public data class BacklinkItemState(
    val sourceDocId: DocId,
    val sourceTitle: String,
    val predicate: String,
    val snippet: String,
    val blockId: String? = null,
    val line: Int = 1,
    val targetIri: String? = null,
)

@Serializable
public data class BacklinkGroupState(
    val sourceDocId: DocId,
    val sourceTitle: String,
    val isExpanded: Boolean = true,
    val items: List<BacklinkItemState> = emptyList(),
)

@Serializable
public data class OutgoingReferenceState(
    val target: String,
    val kind: OutgoingReferenceKind,
    val label: String,
    val predicate: String? = null,
    val line: Int = 1,
)

@Serializable
public data class SemanticAssertionItemState(
    val subject: String,
    val predicate: String,
    val obj: String,
    val graph: String = "",
    val isSubject: Boolean = true,
    val subjectLabel: String? = null,
    val objectLabel: String? = null,
)

@Serializable
public data class SemanticAssertionGroupState(
    val predicate: String,
    val predicateLabel: String,
    val assertions: List<SemanticAssertionItemState> = emptyList(),
)

@Serializable
public data class UnlinkedMentionItemState(
    val sourceDocId: DocId,
    val sourceTitle: String,
    val snippet: String,
    val matchedText: String,
    val line: Int = 1,
    val charOffset: Int = 0,
)

@Serializable
public data class ForwardConnectionState(
    val targetIri: String,
    val predicate: String,
    val label: String? = null,
)

@Serializable
public data class TypedRelationshipState(
    val subjectIri: String,
    val typeIri: String,
    val typeLabel: String? = null,
)

@Serializable
public data class EntityItemState(
    val iri: String,
    val label: String,
    val type: String? = null,
    val comment: String? = null,
    val docId: DocId? = null,
)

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
