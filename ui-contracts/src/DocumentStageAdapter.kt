package io.github.ptitjes.lava.ui.contracts

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.text.Document

/** Sealed stage-specific controller wrapper exposed in [DocumentEditorScreen.State]. */
public sealed interface StageEditorController {
    public val baseController: BaseEditorController<*, *, *, *>

    public data class TextStage(
        public val controller: TextEditorController,
    ) : StageEditorController {
        override val baseController: BaseEditorController<*, *, *, *>
            get() = controller
    }

    public data class MarkdownStage(
        public val controller: MdEditorController,
    ) : StageEditorController {
        override val baseController: BaseEditorController<*, *, *, *>
            get() = controller
    }

    public data class MdLdStage(
        public val controller: MdLdEditorController,
    ) : StageEditorController {
        override val baseController: BaseEditorController<*, *, *, *>
            get() = controller
    }
}

/** Table of contents snapshot representing headings and active TOC hierarchy. */
public data class TocSnapshot(
    val toc: List<TocEntry> = emptyList(),
    val tocTree: List<TocNode> = emptyList(),
    val activeTocEntry: TocEntry? = null,
)

/**
 * UI adapter providing polymorphic stage controller instantiation, Table of Contents extraction,
 * Composable stage rendering, and menu descriptor metadata for a specific document type.
 */
public interface DocumentStageAdapter {
    public val docTypeId: String
    public val defaultFileExtension: String
    public val displayName: String
    public val defaultUntitledName: String
    public val menuItemTestTag: String
    public val fileExtensions: Set<String>

    public fun createStageController(
        docId: String,
        document: Document<*, *, *>?,
        fallbackText: String,
    ): StageEditorController

    @Composable public fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot

    @Composable
    public fun RenderStage(
        stageController: StageEditorController,
        layoutRegistry: VisibleBlockLayoutRegistry,
        viewportOverlayContent: @Composable BoxScope.() -> Unit,
        trailingToolbarActions: @Composable RowScope.() -> Unit,
        modifier: Modifier,
    )

    @Composable
    public fun RenderIcon(
        tint: Color,
        modifier: Modifier,
    )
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
    private val stageAdapters: Map<String, DocumentStageAdapter> = emptyMap(),
) {
    public fun adapterForOrNull(docTypeId: DocTypeId): DocumentStageAdapter? =
        adapterForOrNull(docTypeId.value)

    public fun adapterForOrNull(
        docTypeId: String = DocTypeIds.MarkdownLd.value,
    ): DocumentStageAdapter? =
        stageAdapters[docTypeId] ?: stageAdapters[DocTypeIds.MarkdownLd.value]

    public fun adapterFor(docTypeId: DocTypeId): DocumentStageAdapter = adapterFor(docTypeId.value)

    public fun adapterFor(docTypeId: String = DocTypeIds.MarkdownLd.value): DocumentStageAdapter =
        adapterForOrNull(docTypeId)
            ?: error("No document stage adapter found for docTypeId: $docTypeId")

    public fun findByExtension(extension: String): DocumentStageAdapter? =
        stageAdapters.values.firstOrNull { it.fileExtensions.contains(extension.lowercase()) }

    public val all: List<DocumentStageAdapter>
        get() = stageAdapters.values.toList()
}
