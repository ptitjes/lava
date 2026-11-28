package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.sync.EntityBinding
import io.github.ptitjes.lava.core.text.Document
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Unified strategy interface defining all storage, text codec, CRDT patching, replication, and
 * projection behaviors for a specific document type.
 */
public interface DocumentTypeHandler<D : Document<*, *, *>> {
    public val docTypeId: DocTypeId
    public val defaultFileExtension: String

    // 1. Lifecycle & Durable Storage
    public fun createDocument(replicaId: ReplicaId): D

    public suspend fun loadDocument(store: DurableStore, docId: DocId, replicaId: ReplicaId): D?

    public fun mergeLoadedState(target: D, source: D)

    public suspend fun saveDocument(
        store: DurableStore,
        docId: DocId,
        document: D,
    ): PersistedDocumentSnapshot

    public fun computeSyncSummary(document: D): DocSyncSummary

    // 2. Text Codec & Mutations
    public fun serializeToText(document: D): String

    public fun insertText(document: D, offset: Int, text: String)

    public fun replaceText(document: D, offset: Int, length: Int, text: String)

    // 3. Binary CRDT Patch & Replication
    public fun createEntityBinding(
        document: D,
        priority: Int = 2,
        onClose: () -> Unit = {},
    ): EntityBinding

    public fun applyRemotePatch(document: D, remoteBytes: ByteArray): Boolean

    // 4. Semantic & Search Projection
    public fun extractProjection(
        docId: DocId,
        document: D,
        eventQuads: List<Quad> = emptyList(),
    ): DocumentProjectionData

    public fun extractProjectionFromText(
        docId: DocId,
        text: String,
        eventQuads: List<Quad> = emptyList(),
        peerId: ReplicaId? = null,
    ): DocumentProjectionData
}
