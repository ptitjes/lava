package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.canvas.LocalRemoteCarets
import io.github.ptitjes.lava.ui.editor.canvas.ResolvedRemoteCaret
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.time.Clock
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
internal fun DocumentEditorView(
    state: DocumentEditorScreen.State,
    modifier: Modifier = Modifier,
) {
    val layoutRegistry = remember(state.docId) { VisibleBlockLayoutRegistry() }
    val latestState by rememberUpdatedState(state)

    val presenceTrailingActions: @Composable RowScope.() -> Unit = remember {
        {
            val current = latestState
            if (current.collaborators.isNotEmpty()) {
                CollaboratorHeaderRoster(
                    collaborators = current.collaborators,
                    isPopoverOpen = current.isRosterPopoverOpen,
                    eventSink = current.eventSink,
                )
            }
        }
    }

    val rope = state.stageController.baseController.rope.value
    val resolvedRemoteCarets =
        remember(rope, state.remoteCarets, state.presenceDensity) {
            if (
                state.presenceDensity != PresenceDensity.FullAwareness ||
                    state.remoteCarets.isEmpty()
            ) {
                emptyList()
            } else {
                val now = Clock.System.now().toEpochMilliseconds()
                state.remoteCarets.mapNotNull { c ->
                    val lifecycle =
                        PresenceLifecycleCalculator.computeState(c.lastActiveTimestamp, now)
                    if (lifecycle == PresenceLifecycleState.Disconnected) return@mapNotNull null
                    ResolvedRemoteCaret(
                        caret = c,
                        resolvedOffset = c.resolveOffset(rope),
                        selectionStart = c.resolveSelectionStart(rope),
                        selectionEnd = c.resolveSelectionEnd(rope),
                        opacity = lifecycle.opacity,
                    )
                }
            }
        }
    val latestResolvedRemoteCarets by rememberUpdatedState(resolvedRemoteCarets)
    val latestRope by rememberUpdatedState(rope)

    val presenceViewportOverlay: @Composable BoxScope.() -> Unit =
        remember(layoutRegistry) {
            {
                val current = latestState
                val currentResolved = latestResolvedRemoteCarets
                val currentRope = latestRope
                if (currentResolved.isNotEmpty()) {
                    val caretRects =
                        remember(layoutRegistry.layoutRevision, currentResolved, currentRope) {
                            val map = HashMap<ReplicaId, Rect>()
                            for (resolved in currentResolved) {
                                val rect =
                                    layoutRegistry.cursorRectInViewport(
                                        currentRope,
                                        resolved.resolvedOffset,
                                    )
                                if (rect != null) {
                                    map[resolved.caret.peerId] = rect
                                }
                            }
                            map
                        }
                    PresenceOverlay(
                        carets = current.remoteCarets,
                        caretRects = caretRects,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (current.scrollbarMarkers.isNotEmpty()) {
                    val onMarkerClick: (String) -> Unit = remember {
                        { peerOrBlock ->
                            val s = latestState
                            val peer =
                                s.collaborators
                                    .firstOrNull {
                                        it.activeBlockId == peerOrBlock ||
                                            it.peerId.value == peerOrBlock
                                    }
                                    ?.peerId ?: ReplicaId(peerOrBlock)
                            s.eventSink(JumpToCollaborator(peer))
                        }
                    }
                    ScrollbarAwarenessTrack(
                        markers = current.scrollbarMarkers,
                        modifier =
                            Modifier.align(Alignment.CenterEnd)
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
                                )
                                .padding(end = 2.dp),
                        onMarkerClick = onMarkerClick,
                    )
                }
            }
        }

    if (!state.isLoaded) {
        Box(modifier = modifier.fillMaxSize().background(LavaTheme.colors.surface))
        return
    }

    CompositionLocalProvider(LocalRemoteCarets provides resolvedRemoteCarets) {
        key(state.docId) {
            val listState =
                rememberLazyListState(
                    initialFirstVisibleItemIndex =
                        state.initialScrollPosition.firstVisibleItemIndex,
                    initialFirstVisibleItemScrollOffset =
                        state.initialScrollPosition.firstVisibleItemScrollOffset,
                )
            val latestEventSink by rememberUpdatedState(state.eventSink)
            DisposableEffect(state.docId, listState) {
                onDispose {
                    latestEventSink(
                        DocumentEditorScreen.Event.UpdateScrollPosition(
                            firstVisibleItemIndex = listState.firstVisibleItemIndex,
                            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                        ),
                    )
                }
            }
            state.stageAdapter?.RenderStage(
                stageController = state.stageController,
                listState = listState,
                layoutRegistry = layoutRegistry,
                viewportOverlayContent = presenceViewportOverlay,
                trailingToolbarActions = presenceTrailingActions,
                modifier = modifier,
            )
        }
    }
}
