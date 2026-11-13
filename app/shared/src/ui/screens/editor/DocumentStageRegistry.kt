package io.github.ptitjes.lava.ui.screens.editor

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.repository.DocTypeIds

public object DefaultDocumentStageAdapters {
    public val TEXT: TextDocumentStageAdapter = TextDocumentStageAdapter()
    public val MARKDOWN: MarkdownDocumentStageAdapter = MarkdownDocumentStageAdapter()
    public val MARKDOWN_LD: MdldDocumentStageAdapter = MdldDocumentStageAdapter()

    public val ALL: List<DocumentStageAdapter> = listOf(TEXT, MARKDOWN, MARKDOWN_LD)
    public val ALL_SET: Set<DocumentStageAdapter> = setOf(TEXT, MARKDOWN, MARKDOWN_LD)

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

public interface DocumentStageRegistry {
    public fun get(docTypeId: String): DocumentStageAdapter

    public fun findByExtension(extension: String): DocumentStageAdapter?

    public val all: List<DocumentStageAdapter>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DocumentStageRegistry>())
@Inject
public class DefaultDocumentStageRegistry(
    adapters: Set<DocumentStageAdapter> = DefaultDocumentStageAdapters.ALL_SET,
) : DocumentStageRegistry {

    private val adapterMap: Map<String, DocumentStageAdapter> =
        if (adapters.isEmpty()) {
            DefaultDocumentStageAdapters.ALL.associateBy { it.docTypeId }
        } else {
            adapters.associateBy { it.docTypeId }
        }

    override fun get(docTypeId: String): DocumentStageAdapter =
        adapterMap[docTypeId]
            ?: adapterMap[DocTypeIds.MARKDOWN_LD]
            ?: DefaultDocumentStageAdapters.MARKDOWN_LD

    override fun findByExtension(extension: String): DocumentStageAdapter? =
        adapterMap.values.firstOrNull { it.fileExtensions.contains(extension.lowercase()) }

    override val all: List<DocumentStageAdapter> = adapterMap.values.toList()

    public companion object {
        public val INSTANCE: DocumentStageRegistry = DefaultDocumentStageRegistry()
    }
}
