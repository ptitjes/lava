package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.ui.screens.editor.layout.VisibleBlockLayoutRegistry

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
