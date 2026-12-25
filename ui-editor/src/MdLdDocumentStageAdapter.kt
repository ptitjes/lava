package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListState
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
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon

@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<DocumentStageAdapter>())
@DocTypeKey(DocTypeIds.MARKDOWN_LD)
@Inject
public class MdLdDocumentStageAdapter : DocumentStageAdapter {
    override val docTypeId: String = DocTypeIds.MARKDOWN_LD
    override val displayName: String = "New Markdown-LD document"
    override val defaultUntitledName: String = "Untitled"
    override val menuItemTestTag: String = "menu_item_new_mdld"

    override fun createStageController(
        docId: String,
        document: Document<*, *, *>?,
        fallbackText: String,
    ): StageEditorController {
        @Suppress("UNCHECKED_CAST")
        val mdldDoc =
            (document as? MdLdRichText)
                ?: if (fallbackText.isNotBlank()) {
                    MDLDCodec.parse("peer-default", fallbackText)
                } else {
                    MdLdRichText(replicaId = "peer-default")
                }
        return StageEditorController.MdLdStage(MdLdEditorController(mdldDoc, docId))
    }

    @Composable
    override fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot {
        val sc = stageController as? StageEditorController.MdLdStage ?: return TocSnapshot()
        val toc by sc.controller.toc.collectAsState()
        val tocTree by sc.controller.tocTree.collectAsState()
        val activeTocEntry by sc.controller.activeTocEntry.collectAsState()
        return TocSnapshot(toc = toc, tocTree = tocTree, activeTocEntry = activeTocEntry)
    }

    @Composable
    override fun RenderStage(
        stageController: StageEditorController,
        listState: LazyListState,
        layoutRegistry: VisibleBlockLayoutRegistry,
        viewportOverlayContent: @Composable BoxScope.() -> Unit,
        trailingToolbarActions: @Composable RowScope.() -> Unit,
        modifier: Modifier,
    ) {
        val sc = stageController as? StageEditorController.MdLdStage ?: return
        MdLdEditorView(
            controller = sc.controller,
            listState = listState,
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
        TreeMarkdownLdDocumentIcon(
            modifier = modifier,
            tint = tint,
            size = 14.dp,
        )
    }
}
