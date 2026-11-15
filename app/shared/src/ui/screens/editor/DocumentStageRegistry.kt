package io.github.ptitjes.lava.ui.screens.editor

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds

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
    private val stageAdapters: Map<String, DocumentStageAdapter> = ALL_ADAPTERS,
) {
    public fun adapterFor(docTypeId: DocTypeId): DocumentStageAdapter = adapterFor(docTypeId.value)

    public fun adapterFor(docTypeId: String = DocTypeIds.MARKDOWN_LD): DocumentStageAdapter =
        stageAdapters[docTypeId]
            ?: stageAdapters[DocTypeIds.MARKDOWN_LD]
            ?: error("No document stage adapter found for docTypeId: $docTypeId")

    public fun findByExtension(extension: String): DocumentStageAdapter? =
        stageAdapters.values.firstOrNull { it.fileExtensions.contains(extension.lowercase()) }

    public val all: List<DocumentStageAdapter>
        get() = stageAdapters.values.toList()

    public companion object {
        private val ALL_ADAPTERS: Map<String, DocumentStageAdapter> =
            mapOf(
                DocTypeIds.TEXT to TextDocumentStageAdapter(),
                DocTypeIds.MARKDOWN to MarkdownDocumentStageAdapter(),
                DocTypeIds.MARKDOWN_LD to MdLdDocumentStageAdapter(),
            )

        public val INSTANCE: DocumentStageRegistry = DocumentStageRegistry()
    }
}
