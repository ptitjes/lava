package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.ui.workbench.DockQuadrant
import io.github.ptitjes.lava.ui.workbench.WorkbenchWindowCoordinator

@AssistedInject
public class DetachedEditorWindowPresenter(
    private val coordinator: WorkbenchWindowCoordinator,
    @Assisted private val screen: DetachedEditorWindowScreen,
    @Suppress("unused") @Assisted private val navigator: Navigator? = null,
) : Presenter<DetachedEditorWindowScreen.State> {

    @CircuitInject(DetachedEditorWindowScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: DetachedEditorWindowScreen,
            navigator: Navigator?,
        ): DetachedEditorWindowPresenter
    }

    @Composable
    override fun present(): DetachedEditorWindowScreen.State {
        val geometry by coordinator.geometry.collectAsState()
        val window = geometry.detachedWindows.firstOrNull { it.id == screen.windowId }

        return DetachedEditorWindowScreen.State(
            window = window,
            eventSink = { event ->
                when (event) {
                    DetachedEditorWindowScreen.Event.DockToMain -> {
                        val targetLeafId = geometry.activeLeafId ?: "leaf-main"
                        coordinator.dockDetachedWindow(
                            windowId = screen.windowId,
                            targetLeafId = targetLeafId,
                            quadrant = DockQuadrant.CENTER,
                        )
                    }
                    DetachedEditorWindowScreen.Event.CloseWindow -> {
                        coordinator.closeDetachedWindow(screen.windowId)
                    }
                    is DetachedEditorWindowScreen.Event.GridEvent -> {
                        when (val gridEvent = event.event) {
                            is EditorGridScreen.Event.OpenTab ->
                                coordinator.openTab(
                                    rootId = gridEvent.rootId.toRootId(),
                                    docId = gridEvent.docId.toDocId(),
                                    title = gridEvent.title,
                                    isPreview = gridEvent.isPreview,
                                    targetLeafId = gridEvent.leafId,
                                    windowId = screen.windowId,
                                )
                            is EditorGridScreen.Event.CloseTab ->
                                coordinator.closeTab(gridEvent.tabId, windowId = screen.windowId)
                            is EditorGridScreen.Event.SelectTab ->
                                coordinator.selectTab(
                                    gridEvent.tabId,
                                    gridEvent.leafId,
                                    windowId = screen.windowId,
                                )
                            is EditorGridScreen.Event.PinTab ->
                                coordinator.pinTab(gridEvent.tabId, windowId = screen.windowId)
                            is EditorGridScreen.Event.UnpinTab ->
                                coordinator.unpinTab(gridEvent.tabId, windowId = screen.windowId)
                            is EditorGridScreen.Event.SplitPane ->
                                coordinator.splitPane(
                                    gridEvent.leafId,
                                    gridEvent.orientation,
                                    windowId = screen.windowId,
                                )
                            is EditorGridScreen.Event.SetSplitRatio ->
                                coordinator.setSplitRatio(
                                    gridEvent.splitId,
                                    gridEvent.ratio,
                                    windowId = screen.windowId,
                                )
                            is EditorGridScreen.Event.FocusPane ->
                                coordinator.focusPane(gridEvent.leafId, windowId = screen.windowId)
                            else -> Unit
                        }
                    }
                }
            },
        )
    }
}
