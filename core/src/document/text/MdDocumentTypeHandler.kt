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
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.util.crdt.fnv1a64
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.storage.loadMdDocument
import io.github.ptitjes.lava.core.storage.saveMd
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.github.ptitjes.lava.core.sync.EntityBinding
import io.github.ptitjes.lava.core.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.sync.TypedEntityBinding
import kotlinx.coroutines.CoroutineScope
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.Room

@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<DocumentTypeHandler<*>>())
@DocTypeKey(DocTypeIds.MARKDOWN)
@Inject
public class MdDocumentTypeHandler : DocumentTypeHandler<MdRichText> {

    override val docTypeId: DocTypeId = DocTypeIds.Markdown
    override val defaultFileExtension: String = "md"

    override fun createDocument(replicaId: ReplicaId): MdRichText =
        MdRichText(replicaId = replicaId)

    override suspend fun loadDocument(
        store: DurableStore,
        docId: DocId,
        replicaId: ReplicaId,
    ): MdRichText? = loadMdDocument(store, docId, replicaId)

    override fun mergeLoadedState(target: MdRichText, source: MdRichText) {
        target.piece(source.currentState)
    }

    override suspend fun saveDocument(
        store: DurableStore,
        docId: DocId,
        document: MdRichText,
    ): PersistedDocumentSnapshot = document.saveMd(store, docId)

    override fun computeSyncSummary(document: MdRichText): DocSyncSummary {
        val contentBytes =
            RichTextCrdt.encode(document.currentState, MdBlock.serializer(), MdSpan.serializer())
        return DocSyncSummary(
            docTypeId = docTypeId,
            watermark = document.currentState.causalWatermark(),
            stateRoot = fnv1a64(contentBytes),
        )
    }

    override fun serializeToText(document: MdRichText): String =
        MarkdownCodec.serialize(document.currentView)

    override fun insertText(document: MdRichText, offset: Int, text: String) {
        val safeOffset = offset.coerceIn(0, document.currentView.length)
        document.edit(coalesce = false) {
            insert(safeOffset, text)
        }
    }

    override fun replaceText(document: MdRichText, offset: Int, length: Int, text: String) {
        document.edit(coalesce = false) {
            if (length > 0) {
                delete(offset..<(offset + length))
            }
            insert(offset, text)
        }
    }

    override fun createEntityBinding(
        document: MdRichText,
        priority: Int,
        onClose: () -> Unit,
    ): EntityBinding =
        TypedEntityBinding(
            serializer = RichTextCrdt.serializer(MdBlock.serializer(), MdSpan.serializer()),
            getState = { document.currentState },
            mergeState = { incoming ->
                val before = document.currentState
                document.piece(incoming)
                document.currentState != before
            },
            computeSummary = { state ->
                val contentBytes =
                    RichTextCrdt.encode(state, MdBlock.serializer(), MdSpan.serializer())
                EntitySyncSummary(
                    priority = priority,
                    watermark = state.causalWatermark(),
                    stateRoot = fnv1a64(contentBytes),
                )
            },
            onClose = onClose,
        )

    override fun applyRemotePatch(document: MdRichText, remoteBytes: ByteArray): Boolean {
        val patch = runCatching {
            RichTextCrdt.decode(remoteBytes, MdBlock.serializer(), MdSpan.serializer())
        }
            .getOrNull()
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
        document: MdRichText,
        scope: CoroutineScope,
    ): DocumentReplicator<*> =
        DocumentReplicator.forRichText(
            docId = docId,
            richText = document,
            room = room,
            blockSerializer = MdBlock.serializer(),
            spanSerializer = MdSpan.serializer(),
            scope = scope,
        )

    override fun extractProjection(
        docId: DocId,
        document: MdRichText,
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
