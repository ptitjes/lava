package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.di.CoreScope
import io.github.ptitjes.lava.core.document.text.MdDocumentTypeHandler
import io.github.ptitjes.lava.core.document.text.MdLdDocumentTypeHandler
import io.github.ptitjes.lava.core.document.text.TextDocumentTypeHandler
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds

@ContributesTo(CoreScope::class)
public interface DocumentTypeGraphModule {
    @Multibinds(allowEmpty = true)
    public fun documentTypeHandlers(): Map<String, DocumentTypeHandler<*>>
}

/** Registry resolving [DocumentTypeHandler] instances for document type IDs and file extensions. */
@SingleIn(CoreScope::class)
@Inject
public class DocumentTypeRegistry(
    private val typeHandlers: Map<String, DocumentTypeHandler<*>> = ALL_HANDLERS,
) {
    public fun handlerFor(docTypeId: DocTypeId): DocumentTypeHandler<*> =
        handlerFor(docTypeId.value)

    public fun handlerFor(docType: String): DocumentTypeHandler<*> =
        typeHandlers[docType]
            ?: typeHandlers[DocTypeIds.MARKDOWN_LD]
            ?: error("No document type handler found for docType: $docType")

    public fun findByExtension(extension: String): DocumentTypeHandler<*>? =
        typeHandlers.values.firstOrNull {
            it.defaultFileExtension.equals(extension, ignoreCase = true)
        }

    public val all: List<DocumentTypeHandler<*>>
        get() = typeHandlers.values.toList()

    public companion object {
        private val ALL_HANDLERS: Map<String, DocumentTypeHandler<*>> =
            mapOf(
                DocTypeIds.TEXT to TextDocumentTypeHandler(),
                DocTypeIds.MARKDOWN to MdDocumentTypeHandler(),
                DocTypeIds.MARKDOWN_LD to MdLdDocumentTypeHandler(),
            )

        public val INSTANCE: DocumentTypeRegistry = DocumentTypeRegistry()
    }
}
