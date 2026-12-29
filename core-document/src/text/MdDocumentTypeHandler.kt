package io.github.ptitjes.lava.core.document.text

import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.DocSyncSummary
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocTypeKey
import io.github.ptitjes.lava.core.document.DocumentProjectionData
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.document.loadMdDocument
import io.github.ptitjes.lava.core.document.saveMd
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.sync.EntityBinding
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.SliceOutcome
import io.github.ptitjes.lava.core.foundation.sync.TypedEntityBinding
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.RichTextCrdt
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdSpan
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.DurableStore

@Suppress("TooManyFunctions")
@SingleIn(CoreScope::class)
@ContributesIntoMap(CoreScope::class, binding = binding<DocumentTypeHandler<*>>())
@DocTypeKey(DocTypeIds.MARKDOWN)
@Inject
public class MdDocumentTypeHandler : DocumentTypeHandler<MdRichText> {

    override val docTypeId: DocTypeId = DocTypeIds.Markdown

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
        val watermark = document.currentState.causalWatermark()
        return DocSyncSummary(
            docTypeId = docTypeId,
            watermark = watermark,
            stateRoot = watermark.stateRoot(),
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
                val watermark = state.causalWatermark()
                EntitySyncSummary(
                    priority = priority,
                    watermark = watermark,
                    stateRoot = watermark.stateRoot(),
                )
            },
            sliceState = { state, watermark ->
                when (val outcome = state.sliceSince(watermark)) {
                    is SliceOutcome.Delta -> outcome.slice
                    is SliceOutcome.FullState -> null
                }
            },
            compactState = { state, cut ->
                val (_, patch) = state.compact(cut.stableCut, cut.frontierMax, cut.stableCut)
                if (patch != null) {
                    document.compact(cut.stableCut, cut.frontierMax, cut.stableCut)
                    patch.delta
                } else {
                    null
                }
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
