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
import io.github.ptitjes.lava.core.document.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.document.util.crdt.fnv1a64
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.storage.loadMdLdDocument
import io.github.ptitjes.lava.core.storage.saveMdLd
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.github.ptitjes.lava.core.sync.EntityBinding
import io.github.ptitjes.lava.core.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.sync.TypedEntityBinding
import kotlinx.coroutines.CoroutineScope
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.Room

@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<DocumentTypeHandler<*>>())
@DocTypeKey(DocTypeIds.MARKDOWN_LD)
@Inject
public class MdLdDocumentTypeHandler : DocumentTypeHandler<MdLdRichText> {

    override val docTypeId: DocTypeId = DocTypeIds.MarkdownLd
    override val defaultFileExtension: String = "mdld"

    override fun createDocument(replicaId: ReplicaId): MdLdRichText =
        MdLdRichText(replicaId = replicaId)

    override suspend fun loadDocument(
        store: DurableStore,
        docId: DocId,
        replicaId: ReplicaId,
    ): MdLdRichText? = loadMdLdDocument(store, docId, replicaId)

    override fun mergeLoadedState(target: MdLdRichText, source: MdLdRichText) {
        target.piece(source.currentState)
    }

    override suspend fun saveDocument(
        store: DurableStore,
        docId: DocId,
        document: MdLdRichText,
    ): PersistedDocumentSnapshot = document.saveMdLd(store, docId)

    override fun computeSyncSummary(document: MdLdRichText): DocSyncSummary {
        val contentBytes =
            RichTextCrdt.encode(
                document.currentState,
                MdLdBlock.serializer(),
                MdLdSpan.serializer(),
            )
        return DocSyncSummary(
            docTypeId = docTypeId,
            watermark = document.currentState.causalWatermark(),
            stateRoot = fnv1a64(contentBytes),
        )
    }

    override fun serializeToText(document: MdLdRichText): String =
        MDLDCodec.serialize(document.currentView)

    override fun insertText(document: MdLdRichText, offset: Int, text: String) {
        val safeOffset = offset.coerceIn(0, document.currentView.length)
        document.edit(coalesce = false) {
            if (text.contains('{') && text.contains('}')) {
                if (
                    text.startsWith(" ") &&
                        safeOffset > 0 &&
                        document.currentView.text().getOrNull(safeOffset - 1) != ' '
                ) {
                    insert(safeOffset, " ")
                    insertMdLd(safeOffset + 1, text.trimStart())
                } else {
                    insertMdLd(safeOffset, text)
                }
            } else {
                insert(safeOffset, text)
            }
        }
    }

    override fun replaceText(document: MdLdRichText, offset: Int, length: Int, text: String) {
        document.edit(coalesce = false) {
            if (length > 0) {
                delete(offset..<(offset + length))
            }
            if (text.contains('{') && text.contains('}')) {
                insertMdLd(offset, text)
            } else {
                insert(offset, text)
            }
        }
    }

    override fun createEntityBinding(
        document: MdLdRichText,
        priority: Int,
        onClose: () -> Unit,
    ): EntityBinding =
        TypedEntityBinding(
            serializer = RichTextCrdt.serializer(MdLdBlock.serializer(), MdLdSpan.serializer()),
            getState = { document.currentState },
            mergeState = { incoming ->
                val before = document.currentState
                document.piece(incoming)
                document.currentState != before
            },
            computeSummary = { state ->
                val contentBytes =
                    RichTextCrdt.encode(state, MdLdBlock.serializer(), MdLdSpan.serializer())
                EntitySyncSummary(
                    priority = priority,
                    watermark = state.causalWatermark(),
                    stateRoot = fnv1a64(contentBytes),
                )
            },
            onClose = onClose,
        )

    override fun applyRemotePatch(document: MdLdRichText, remoteBytes: ByteArray): Boolean {
        val patch = runCatching {
            RichTextCrdt.decode(remoteBytes, MdLdBlock.serializer(), MdLdSpan.serializer())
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
        document: MdLdRichText,
        scope: CoroutineScope,
    ): DocumentReplicator<*> =
        DocumentReplicator.forRichText(
            docId = docId,
            richText = document,
            room = room,
            blockSerializer = MdLdBlock.serializer(),
            spanSerializer = MdLdSpan.serializer(),
            scope = scope,
        )

    override fun extractProjection(
        docId: DocId,
        document: MdLdRichText,
        eventQuads: List<Quad>,
    ): DocumentProjectionData {
        val rope = document.currentView
        val qs =
            if (eventQuads.isNotEmpty()) eventQuads
            else QuadExtractor.extractQuads(rope, docId.value)
        val meta = extractPrimaryMetadataFromRope(rope)
        return meta.copy(quads = qs)
    }

    override fun extractProjectionFromText(
        docId: DocId,
        text: String,
        eventQuads: List<Quad>,
        peerId: ReplicaId?,
    ): DocumentProjectionData {
        if (eventQuads.isNotEmpty()) {
            val firstSubj = eventQuads.firstOrNull()?.subject
            val firstType = eventQuads.firstOrNull { it.predicate == QuadExtractor.RDF_TYPE }?.obj
            return DocumentProjectionData(
                ftsContent = text,
                quads = eventQuads,
                primarySubject = firstSubj,
                primaryType = firstType,
            )
        } else {
            val parsed = MDLDCodec.parse(peerId ?: ReplicaId("peer-default"), text)
            val rope = parsed.currentView
            val qs = QuadExtractor.extractQuads(rope, docId.value)
            val meta = extractPrimaryMetadataFromRope(rope)
            return meta.copy(quads = qs)
        }
    }

    private fun extractPrimaryMetadataFromRope(rope: MdLdRichTextRope): DocumentProjectionData {
        var primarySubject: String? = null
        var primaryType: String? = null
        var primaryLabel: String? = null
        var primaryComment: String? = null

        fun inspectPayload(payload: MdLdPayload) {
            if (primarySubject == null && payload.iri.isNotBlank()) primarySubject = payload.iri
            if (primaryType == null && payload.classes.isNotEmpty())
                primaryType = payload.classes.first()
            if (primaryLabel == null && payload.label.isNotBlank()) primaryLabel = payload.label
            if (primaryComment == null && payload.comment.isNotBlank())
                primaryComment = payload.comment
        }

        for (block in rope.blocks) {
            block.attributes.ld?.let(::inspectPayload)
        }
        for (span in rope.spans) {
            val sem = span.payload as? MdLdSpan.Semantic ?: continue
            inspectPayload(sem.payload)
        }
        return DocumentProjectionData(
            ftsContent = rope.text(),
            quads = emptyList(),
            primarySubject = primarySubject,
            primaryType = primaryType,
            primaryLabel = primaryLabel,
            primaryComment = primaryComment,
        )
    }
}
