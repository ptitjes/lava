package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.repository.DocTypeIds

public object DefaultDocumentTypeHandlers {
    public val TEXT: TextDocumentTypeHandler = TextDocumentTypeHandler()
    public val MARKDOWN: MarkdownDocumentTypeHandler = MarkdownDocumentTypeHandler()
    public val MARKDOWN_LD: MdldDocumentTypeHandler = MdldDocumentTypeHandler()

    public val ALL: List<DocumentTypeHandler<*>> = listOf(TEXT, MARKDOWN, MARKDOWN_LD)
    public val ALL_SET: Set<DocumentTypeHandler<*>> = setOf(TEXT, MARKDOWN, MARKDOWN_LD)
}

/** Registry resolving [DocumentTypeHandler] instances for document type IDs and file extensions. */
public interface DocumentTypeRegistry {
    public fun get(docTypeId: String): DocumentTypeHandler<*>

    public fun findByExtension(extension: String): DocumentTypeHandler<*>?

    public val all: List<DocumentTypeHandler<*>>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DocumentTypeRegistry>())
@Inject
public class DefaultDocumentTypeRegistry(
    handlers: Set<DocumentTypeHandler<*>> = DefaultDocumentTypeHandlers.ALL_SET,
) : DocumentTypeRegistry {

    private val handlerMap: Map<String, DocumentTypeHandler<*>> =
        if (handlers.isEmpty()) {
            DefaultDocumentTypeHandlers.ALL.associateBy { it.docTypeId }
        } else {
            handlers.associateBy { it.docTypeId }
        }

    override fun get(docTypeId: String): DocumentTypeHandler<*> =
        handlerMap[docTypeId]
            ?: handlerMap[DocTypeIds.MARKDOWN_LD]
            ?: DefaultDocumentTypeHandlers.MARKDOWN_LD

    override fun findByExtension(extension: String): DocumentTypeHandler<*>? =
        handlerMap.values.firstOrNull {
            it.defaultFileExtension.equals(extension, ignoreCase = true)
        }

    override val all: List<DocumentTypeHandler<*>> = handlerMap.values.toList()

    public companion object {
        public val INSTANCE: DocumentTypeRegistry = DefaultDocumentTypeRegistry()
    }
}
