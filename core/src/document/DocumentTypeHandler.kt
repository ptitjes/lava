package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import kotlinx.coroutines.CoroutineScope
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room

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
    public fun applyRemotePatch(document: D, remoteBytes: ByteArray): Boolean

    public fun setupContentReplication(
        document: D,
        seam: Seam,
        scope: CoroutineScope,
        config: QuilterConfig,
    ): Quilter<*>

    public suspend fun connectDocumentReplication(
        room: Room,
        docId: DocId,
        document: D,
        scope: CoroutineScope,
    ): DocumentReplicator<*>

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
