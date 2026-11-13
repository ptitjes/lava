package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.repository.DocTypeIds

public object DefaultDocumentTypeHandlers {
    public val TEXT: TextDocumentTypeHandler = TextDocumentTypeHandler()
    public val MARKDOWN: MarkdownDocumentTypeHandler = MarkdownDocumentTypeHandler()
    public val MARKDOWN_LD: MdldDocumentTypeHandler = MdldDocumentTypeHandler()

    public val ALL: List<DocumentTypeHandler<*>> = listOf(TEXT, MARKDOWN, MARKDOWN_LD)
    public val ALL_SET: Set<DocumentTypeHandler<*>> = setOf(TEXT, MARKDOWN, MARKDOWN_LD)
    public val ALL_MAP: Map<String, DocumentTypeHandler<*>> =
        mapOf(
            DocTypeIds.TEXT to TEXT,
            DocTypeIds.MARKDOWN to MARKDOWN,
            DocTypeIds.MARKDOWN_LD to MARKDOWN_LD,
        )
}

@ContributesTo(AppScope::class)
public interface DocumentTypeGraphModule {
    @Multibinds(allowEmpty = true)
    public fun documentTypeHandlers(): Map<String, DocumentTypeHandler<*>>
}

/** Registry resolving [DocumentTypeHandler] instances for document type IDs and file extensions. */
@SingleIn(AppScope::class)
@Inject
public class DocumentTypeRegistry(
    private val typeHandlers: Map<String, DocumentTypeHandler<*>> =
        DefaultDocumentTypeHandlers.ALL_MAP,
) {
    public fun handlerFor(docType: String): DocumentTypeHandler<*> {
        return typeHandlers[docType]
            ?: typeHandlers[DocTypeIds.MARKDOWN_LD]
            ?: DefaultDocumentTypeHandlers.MARKDOWN_LD
    }

    public fun get(docTypeId: String): DocumentTypeHandler<*> = handlerFor(docTypeId)

    public fun findByExtension(extension: String): DocumentTypeHandler<*>? =
        typeHandlers.values.firstOrNull {
            it.defaultFileExtension.equals(extension, ignoreCase = true)
        }

    public val all: List<DocumentTypeHandler<*>>
        get() =
            if (typeHandlers.isNotEmpty()) typeHandlers.values.toList()
            else DefaultDocumentTypeHandlers.ALL

    public companion object {
        public val INSTANCE: DocumentTypeRegistry = DocumentTypeRegistry()
    }
}

public typealias DefaultDocumentTypeRegistry = DocumentTypeRegistry
