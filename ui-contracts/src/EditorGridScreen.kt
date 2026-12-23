package io.github.ptitjes.lava.ui.contracts

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope

@CircuitSerializable(AppScope::class)
public data class EditorGridScreen(
    val initialRootId: String? = null,
    val initialDocId: String? = null,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class OpenTab(
            val rootId: String,
            val docId: String,
            val title: String,
            val leafId: String? = null,
            val isPreview: Boolean = false,
            val isPinned: Boolean = false,
            val docTypeId: String? = null,
        ) : Event

        public data class CloseTab(val tabId: String) : Event

        public data class CloseOtherTabs(val keepTabId: String) : Event

        public data object CloseAllTabs : Event

        public data class SelectTab(val leafId: String, val tabId: String) : Event

        public data class FocusPane(val leafId: String) : Event

        public data class PinTab(val tabId: String) : Event

        public data class UnpinTab(val tabId: String) : Event

        public data class SplitPane(val leafId: String, val orientation: SplitOrientation) : Event

        public data class SetSplitRatio(val splitId: String, val ratio: Float) : Event

        public data class StartTabDrag(val tab: EditorTab) : Event

        public data class UpdateTabDrag(val targetLeafId: String?, val quadrant: DockQuadrant?) :
            Event

        public data class EndTabDrag(val targetLeafId: String?, val quadrant: DockQuadrant?) : Event

        public data class TearOffTab(val tabId: String, val bounds: WindowBounds = WindowBounds()) :
            Event

        public data class CloseDetachedWindow(val windowId: String) : Event

        public data class DockDetachedWindow(
            val windowId: String,
            val targetLeafId: String,
            val quadrant: DockQuadrant = DockQuadrant.CENTER,
        ) : Event

        public data class RestoreGeometry(val geometry: WorkbenchGeometry) : Event
    }

    public data class TabDragState(
        val tab: EditorTab,
        val hoveredLeafId: String? = null,
        val quadrant: DockQuadrant? = null,
    ) {
        public val targetLeafId: String?
            get() = hoveredLeafId
    }

    public data class State(
        val rootPane: PaneNode,
        val activeLeafId: String?,
        val activeTab: EditorTab?,
        val tabDrag: TabDragState? = null,
        val detachedWindows: List<DetachedWindow> = emptyList(),
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}

/**
 * Circuit screen for an independent detached editor window backed by [WorkbenchWindowCoordinator].
 */
@CircuitSerializable(AppScope::class)
public data class DetachedEditorWindowScreen(val windowId: String) : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class GridEvent(val event: EditorGridScreen.Event) : Event

        public data object DockToMain : Event

        public data object CloseWindow : Event
    }

    public data class State(
        val window: DetachedWindow?,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
