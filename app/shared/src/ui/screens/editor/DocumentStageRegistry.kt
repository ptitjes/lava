package io.github.ptitjes.lava.ui.screens.editor

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.repository.DocTypeIds

public object DefaultDocumentStageAdapters {
    public val TEXT: TextDocumentStageAdapter = TextDocumentStageAdapter()
    public val MARKDOWN: MarkdownDocumentStageAdapter = MarkdownDocumentStageAdapter()
    public val MARKDOWN_LD: MdldDocumentStageAdapter = MdldDocumentStageAdapter()

    public val ALL: List<DocumentStageAdapter> = listOf(TEXT, MARKDOWN, MARKDOWN_LD)
    public val ALL_SET: Set<DocumentStageAdapter> = setOf(TEXT, MARKDOWN, MARKDOWN_LD)
    public val ALL_MAP: Map<String, DocumentStageAdapter> =
        mapOf(
            DocTypeIds.TEXT to TEXT,
            DocTypeIds.MARKDOWN to MARKDOWN,
            DocTypeIds.MARKDOWN_LD to MARKDOWN_LD,
        )

    public fun getFor(
        docTypeId: String = DocTypeIds.MARKDOWN_LD,
        stageController: StageEditorController? = null,
    ): DocumentStageAdapter =
        when (stageController) {
            is StageEditorController.TextStage -> TEXT
            is StageEditorController.MarkdownStage -> MARKDOWN
            is StageEditorController.MdLdStage -> MARKDOWN_LD
            null ->
                when (docTypeId) {
                    DocTypeIds.TEXT -> TEXT
                    DocTypeIds.MARKDOWN -> MARKDOWN
                    else -> MARKDOWN_LD
                }
        }
}

@ContributesTo(AppScope::class)
public interface DocumentStageGraphModule {
    @Multibinds(allowEmpty = true)
    public fun documentStageAdapters(): Map<String, DocumentStageAdapter>
}

/**
 * Registry resolving [DocumentStageAdapter] instances for document type IDs and file extensions.
 */
@SingleIn(AppScope::class)
@Inject
public class DocumentStageRegistry(
    private val stageAdapters: Map<String, DocumentStageAdapter> =
        DefaultDocumentStageAdapters.ALL_MAP,
) {
    public fun adapterFor(
        docTypeId: String = DocTypeIds.MARKDOWN_LD,
        stageController: StageEditorController? = null,
    ): DocumentStageAdapter =
        when (stageController) {
            is StageEditorController.TextStage ->
                stageAdapters[DocTypeIds.TEXT] ?: DefaultDocumentStageAdapters.TEXT
            is StageEditorController.MarkdownStage ->
                stageAdapters[DocTypeIds.MARKDOWN] ?: DefaultDocumentStageAdapters.MARKDOWN
            is StageEditorController.MdLdStage ->
                stageAdapters[DocTypeIds.MARKDOWN_LD] ?: DefaultDocumentStageAdapters.MARKDOWN_LD
            null ->
                stageAdapters[docTypeId]
                    ?: stageAdapters[DocTypeIds.MARKDOWN_LD]
                    ?: DefaultDocumentStageAdapters.MARKDOWN_LD
        }

    public fun get(docTypeId: String): DocumentStageAdapter = adapterFor(docTypeId)

    public fun findByExtension(extension: String): DocumentStageAdapter? =
        stageAdapters.values.firstOrNull { it.fileExtensions.contains(extension.lowercase()) }

    public val all: List<DocumentStageAdapter>
        get() =
            if (stageAdapters.isNotEmpty()) stageAdapters.values.toList()
            else DefaultDocumentStageAdapters.ALL

    public companion object {
        public val INSTANCE: DocumentStageRegistry = DocumentStageRegistry()
    }
}

public typealias DefaultDocumentStageRegistry = DocumentStageRegistry
