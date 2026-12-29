package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import kotlinx.serialization.Serializable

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
public data class DocumentMetadata(
    public val docTypeId: String,
)

public fun DurableStoreKeys.docMeta(docId: DocId): TypedStoreKey<DocumentMetadata> =
    TypedStoreKey("docs/${docId.value}/meta.json", DocumentMetadata.serializer())

internal fun DurableStoreKeys.docSyncSummary(docId: DocId): TypedStoreKey<DocSyncSummary> =
    TypedStoreKey("docs/${docId.value}/sync-summary.cbor", DocSyncSummary.serializer())

@Serializable
public data class DocumentState(
    public val docId: DocId,
    public val rootId: RootId,
    public val title: String,
    public val text: String,
    public val lamportClock: Long = 0L,
    public val isLoaded: Boolean = true,
    public val canUndo: Boolean = false,
    public val canRedo: Boolean = false,
    public val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
)

public sealed class DocumentChangeEvent {
    public abstract val docId: DocId
    public abstract val isLocal: Boolean

    public data class ContentChanged(
        override val docId: DocId,
        public val markdownText: String,
        public val plainText: String = markdownText,
        public val rootId: RootId? = null,
        public val title: String = docId.value,
        public val causalWatermark: Int = 1,
        public val previousWatermark: CausalWatermark? = null,
        public val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        public val quads: List<Quad> = emptyList(),
        override val isLocal: Boolean = true,
    ) : DocumentChangeEvent()

    public data class TitleChanged(
        override val docId: DocId,
        public val newTitle: String,
        public val rootId: RootId? = null,
        public val markdownText: String = "",
        public val causalWatermark: Int = 1,
        public val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        override val isLocal: Boolean = true,
    ) : DocumentChangeEvent()
}
