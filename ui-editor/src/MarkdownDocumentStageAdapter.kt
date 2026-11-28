package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocTypeKey
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon

@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<DocumentStageAdapter>())
@DocTypeKey(DocTypeIds.MARKDOWN)
@Inject
public class MarkdownDocumentStageAdapter : DocumentStageAdapter {
    override val docTypeId: String = DocTypeIds.MARKDOWN
    override val defaultFileExtension: String = "md"
    override val displayName: String = "New Markdown document"
    override val defaultUntitledName: String = "Untitled.md"
    override val menuItemTestTag: String = "menu_item_new_md"
    override val fileExtensions: Set<String> = setOf("md", "markdown")

    override fun createStageController(
        docId: String,
        document: Document<*, *, *>?,
        fallbackText: String,
    ): StageEditorController {
        @Suppress("UNCHECKED_CAST")
        val mdDoc =
            (document as? MdRichText)
                ?: if (fallbackText.isNotBlank()) {
                    MarkdownCodec.parse("peer-default", fallbackText)
                } else {
                    MdRichText(replicaId = "peer-default")
                }
        return StageEditorController.MarkdownStage(MdEditorController(mdDoc))
    }

    @Composable
    override fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot {
        val sc = stageController as? StageEditorController.MarkdownStage ?: return TocSnapshot()
        val toc by sc.controller.toc.collectAsState()
        val tocTree by sc.controller.tocTree.collectAsState()
        val activeTocEntry by sc.controller.activeTocEntry.collectAsState()
        return TocSnapshot(toc = toc, tocTree = tocTree, activeTocEntry = activeTocEntry)
    }

    @Composable
    override fun RenderStage(
        stageController: StageEditorController,
        layoutRegistry: VisibleBlockLayoutRegistry,
        viewportOverlayContent: @Composable BoxScope.() -> Unit,
        trailingToolbarActions: @Composable RowScope.() -> Unit,
        modifier: Modifier,
    ) {
        val sc = stageController as? StageEditorController.MarkdownStage ?: return
        MdEditorView(
            controller = sc.controller,
            layoutRegistry = layoutRegistry,
            viewportOverlayContent = viewportOverlayContent,
            trailingToolbarActions = trailingToolbarActions,
            modifier = modifier,
        )
    }

    @Composable
    override fun RenderIcon(
        tint: Color,
        modifier: Modifier,
    ) {
        TreeMarkdownDocumentIcon(
            modifier = modifier,
            tint = tint,
            size = 14.dp,
        )
    }
}
