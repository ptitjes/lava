package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Keeps the active caret visible inside the unobstructed viewport bounds during typing/navigation
 * and as the viewport shrinks or bottom toolbar chrome appears (for example, while the soft
 * keyboard slides up on mobile).
 */
@Composable
internal fun EditorCaretFollowEffect(
    controller: BaseEditorController<*, *, *, *>,
    listState: LazyListState,
    layoutRegistry: VisibleBlockLayoutRegistry,
    mode: EditorMode,
    isEditorFocused: Boolean,
    caretFollowTrigger: Long,
    viewportHeightPx: Int,
    bottomInsetPx: Float,
    verticalMarginPx: Float,
) {
    val latestViewportHeight by rememberUpdatedState(viewportHeightPx)
    val latestBottomInset by rememberUpdatedState(bottomInsetPx)

    LaunchedEffect(caretFollowTrigger) {
        if (caretFollowTrigger == 0L || mode != EditorMode.Edit) return@LaunchedEffect
        layoutRegistry.scrollViewportToFollowCaret(
            listState = listState,
            rope = controller.rope.value,
            caretIndex = controller.selection.value.focus.index,
            bottomInsetPx = latestBottomInset,
            verticalMarginPx = verticalMarginPx,
        )
    }

    LaunchedEffect(isEditorFocused, mode, listState, layoutRegistry) {
        if (!isEditorFocused || mode != EditorMode.Edit) return@LaunchedEffect
        var previousViewportHeight = 0
        var previousBottomInset = 0f
        snapshotFlow { latestViewportHeight to latestBottomInset }
            .distinctUntilChanged()
            .collect { (vpHeight, currentInset) ->
                if (vpHeight <= 0) return@collect
                val viewportShrank = previousViewportHeight > 0 && vpHeight < previousViewportHeight
                val bottomInsetGrew = currentInset > previousBottomInset
                previousViewportHeight = vpHeight
                previousBottomInset = currentInset
                if (!viewportShrank && !bottomInsetGrew) return@collect
                layoutRegistry.scrollViewportToFollowCaret(
                    listState = listState,
                    rope = controller.rope.value,
                    caretIndex = controller.selection.value.focus.index,
                    bottomInsetPx = currentInset,
                    verticalMarginPx = verticalMarginPx,
                )
            }
    }
}
