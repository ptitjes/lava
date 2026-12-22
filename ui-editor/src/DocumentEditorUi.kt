package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.ToggleIncognito
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Top-level Circuit UI composable for collaborative prose document editing.
 *
 * Dispatches to Stage 1 ([TextEditorView]), Stage 2 ([MdEditorView]), or Stage 3 ([MdLdEditorView])
 * according to [DocumentEditorScreen.State.stageController].
 */
@CircuitInject(DocumentEditorScreen::class, AppScope::class)
@Inject
@Composable
public fun DocumentEditorUi(
    state: DocumentEditorScreen.State,
    modifier: Modifier = Modifier,
) {
    DocumentEditorView(
        state = state,
        modifier = modifier,
    )
}

@Composable
public fun DocumentEditorView(
    state: DocumentEditorScreen.State,
    modifier: Modifier = Modifier,
) {
    val layoutRegistry = remember(state.docId) { VisibleBlockLayoutRegistry() }

    val presenceTrailingActions: @Composable RowScope.() -> Unit = {
        PresenceDensityToolbar(
            currentDensity = state.presenceDensity,
            isIncognito = state.isIncognito,
            onDensityChange = { state.eventSink(SetPresenceDensity(it)) },
            onIncognitoToggle = { state.eventSink(ToggleIncognito(it)) },
        )

        if (state.collaborators.isNotEmpty()) {
            CollaboratorHeaderRoster(
                collaborators = state.collaborators,
                isPopoverOpen = state.isRosterPopoverOpen,
                eventSink = state.eventSink,
            )
        }
    }

    val presenceViewportOverlay: @Composable BoxScope.() -> Unit = {
        val rope = state.stageController.baseController.rope.value
        if (
            state.presenceDensity == PresenceDensity.FullAwareness &&
                state.remoteCarets.isNotEmpty()
        ) {
            val caretRects =
                remember(layoutRegistry.layoutRevision, rope, state.remoteCarets) {
                    val map = HashMap<ReplicaId, Rect>()
                    for (c in state.remoteCarets) {
                        val idx = c.resolveOffset(rope)
                        val rect = layoutRegistry.cursorRectInViewport(rope, idx)
                        if (rect != null) {
                            map[c.peerId] = rect
                        }
                    }
                    map
                }
            val caretPositions =
                remember(caretRects) {
                    caretRects.mapValues { (_, rect) -> rect.topLeft }
                }
            val selectionBounds =
                remember(layoutRegistry.layoutRevision, rope, state.remoteCarets) {
                    val map = HashMap<ReplicaId, List<Pair<Offset, Size>>>()
                    for (c in state.remoteCarets) {
                        val s = c.resolveSelectionStart(rope)
                        val e = c.resolveSelectionEnd(rope)
                        if (s != null && e != null && s != e) {
                            map[c.peerId] = layoutRegistry.selectionRectsInViewport(rope, s, e)
                        }
                    }
                    map
                }
            PresenceOverlay(
                carets = state.remoteCarets,
                caretPositions = caretPositions,
                caretRects = caretRects,
                selectionBounds = selectionBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (state.scrollbarMarkers.isNotEmpty()) {
            ScrollbarAwarenessTrack(
                markers = state.scrollbarMarkers,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
                onMarkerClick = { peerOrBlock ->
                    val peer =
                        state.collaborators
                            .firstOrNull {
                                it.activeBlockId == peerOrBlock || it.peerId.value == peerOrBlock
                            }
                            ?.peerId ?: ReplicaId(peerOrBlock)
                    state.eventSink(JumpToCollaborator(peer))
                },
            )
        }
    }

    if (!state.isLoaded) {
        Box(modifier = modifier.fillMaxSize().background(LavaTheme.colors.surface))
        return
    }

    state.stageAdapter?.RenderStage(
        stageController = state.stageController,
        layoutRegistry = layoutRegistry,
        viewportOverlayContent = presenceViewportOverlay,
        trailingToolbarActions = presenceTrailingActions,
        modifier = modifier,
    )
}

@Composable
public fun GutterPresenceDot(
    colorSlot: Int,
    modifier: Modifier = Modifier,
) {
    val isDark = LavaTheme.colors.isDark
    val color = CollaboratorThemeColors.colorForSlot(colorSlot, isDark)
    Box(
        modifier = modifier.size(6.dp).background(color, CircleShape),
    )
}
