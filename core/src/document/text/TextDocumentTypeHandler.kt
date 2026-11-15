package io.github.ptitjes.lava.core.document.text

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.DocSyncSummary
import io.github.ptitjes.lava.core.document.DocTypeKey
import io.github.ptitjes.lava.core.document.DocumentProjectionData
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.util.crdt.fnv1a64
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.save
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.github.ptitjes.lava.core.sync.EntityBinding
import io.github.ptitjes.lava.core.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.sync.TypedEntityBinding
import kotlinx.coroutines.CoroutineScope
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.Room

@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<DocumentTypeHandler<*>>())
@DocTypeKey(DocTypeIds.TEXT)
@Inject
public class TextDocumentTypeHandler : DocumentTypeHandler<Text> {

    override val docTypeId: DocTypeId = DocTypeIds.Text
    override val defaultFileExtension: String = "txt"

    override fun createDocument(replicaId: ReplicaId): Text = Text(replicaId = replicaId)

    override suspend fun loadDocument(
        store: DurableStore,
        docId: DocId,
        replicaId: ReplicaId,
    ): Text? = loadTextDocument(store, docId, replicaId)

    override fun mergeLoadedState(target: Text, source: Text) {
        target.piece(source.currentState)
    }

    override suspend fun saveDocument(
        store: DurableStore,
        docId: DocId,
        document: Text,
    ): PersistedDocumentSnapshot = document.save(store, docId)

    override fun computeSyncSummary(document: Text): DocSyncSummary {
        val contentBytes = TextCrdt.encode(document.currentState)
        return DocSyncSummary(
            docTypeId = docTypeId,
            watermark = document.currentState.causalWatermark(),
            stateRoot = fnv1a64(contentBytes),
        )
    }

    override fun serializeToText(document: Text): String = document.currentView.text()

    override fun insertText(document: Text, offset: Int, text: String) {
        val safeOffset = offset.coerceIn(0, document.currentView.length)
        document.edit(coalesce = false) {
            insert(safeOffset, text)
        }
    }

    override fun replaceText(document: Text, offset: Int, length: Int, text: String) {
        document.edit(coalesce = false) {
            if (length > 0) {
                delete(offset..<(offset + length))
            }
            insert(offset, text)
        }
    }

    override fun createEntityBinding(
        document: Text,
        priority: Int,
        onClose: () -> Unit,
    ): EntityBinding =
        TypedEntityBinding(
            serializer = TextCrdt.serializer(),
            getState = { document.currentState },
            mergeState = { incoming ->
                val before = document.currentState
                document.piece(incoming)
                document.currentState != before
            },
            computeSummary = { state ->
                val contentBytes = TextCrdt.encode(state)
                EntitySyncSummary(
                    priority = priority,
                    watermark = state.causalWatermark(),
                    stateRoot = fnv1a64(contentBytes),
                )
            },
            onClose = onClose,
        )

    override fun applyRemotePatch(document: Text, remoteBytes: ByteArray): Boolean {
        val patch = runCatching { TextCrdt.decode(remoteBytes) }.getOrNull()
        return if (patch != null) {
            document.piece(patch)
            true
        } else {
            false
        }
    }

    override suspend fun connectDocumentReplication(
        room: Room,
        docId: DocId,
        document: Text,
        scope: CoroutineScope,
    ): DocumentReplicator<*> =
        DocumentReplicator.forText(
            docId = docId,
            document = document,
            room = room,
            scope = scope,
        )

    override fun extractProjection(
        docId: DocId,
        document: Text,
        eventQuads: List<Quad>,
    ): DocumentProjectionData =
        DocumentProjectionData(
            ftsContent = document.currentView.text(),
            quads = emptyList(),
        )

    override fun extractProjectionFromText(
        docId: DocId,
        text: String,
        eventQuads: List<Quad>,
        peerId: ReplicaId?,
    ): DocumentProjectionData =
        DocumentProjectionData(
            ftsContent = text,
            quads = emptyList(),
        )
}
