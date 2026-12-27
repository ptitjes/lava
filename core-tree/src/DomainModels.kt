package io.github.ptitjes.lava.core.tree

import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.StoreCbor
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

internal fun DurableStoreKeys.rootManifest(rootId: RootId): TypedStoreKey<RootManifest> =
    TypedStoreKey("roots/${rootId.value}/manifest.json", RootManifest.serializer())

internal fun DurableStoreKeys.localRootIndex(): TypedStoreKey<Set<RootId>> =
    TypedStoreKey("roots/index.json", SetSerializer(RootId.serializer()))

internal suspend fun DurableStore.readLocalRootIndex(): Set<RootId> =
    runSuspendCatching { read(DurableStoreKeys.localRootIndex()) }.getOrNull() ?: emptySet()

internal fun DurableStoreKeys.personalRootCatalog(): StoreKey = StoreKey("roots/catalog.crdt")

internal suspend fun DurableStore.readPersonalRootCatalog(): LWWMap<String, RootManifest>? =
    runSuspendCatching {
        read(DurableStoreKeys.personalRootCatalog())?.let { bytes ->
            StoreCbor.decodeFromByteArray(
                LWWMap.serializer(String.serializer(), RootManifest.serializer()),
                bytes,
            )
        }
    }
    .getOrNull()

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
