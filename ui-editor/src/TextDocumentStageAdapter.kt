package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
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
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.screens.tree.TreeTextDocumentIcon
import us.tractat.kuilt.crdt.ReplicaId

@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<DocumentStageAdapter>())
@DocTypeKey(DocTypeIds.TEXT)
@Inject
public class TextDocumentStageAdapter : DocumentStageAdapter {
    override val docTypeId: String = DocTypeIds.TEXT
    override val displayName: String = "New Plain Text document"
    override val defaultUntitledName: String = "Untitled"
    override val menuItemTestTag: String = "menu_item_new_txt"

    override fun createStageController(
        docId: String,
        document: Document<*, *, *>?,
        fallbackText: String,
    ): StageEditorController {
        val textDoc = document as? Text ?: Text(replicaId = ReplicaId("peer-default"))
        return StageEditorController.TextStage(TextEditorController(textDoc))
    }

    @Composable
    override fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot =
        TocSnapshot()

    @Composable
    override fun RenderStage(
        stageController: StageEditorController,
        listState: LazyListState,
        layoutRegistry: VisibleBlockLayoutRegistry,
        viewportOverlayContent: @Composable BoxScope.() -> Unit,
        trailingToolbarActions: @Composable RowScope.() -> Unit,
        modifier: Modifier,
    ) {
        val sc = stageController as? StageEditorController.TextStage ?: return
        TextEditorView(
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
        TreeTextDocumentIcon(
            modifier = modifier,
            tint = tint,
            size = 14.dp,
        )
    }
}
