package io.github.ptitjes.lava

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.core.circuit.EditorGridPresenter
import io.github.ptitjes.lava.core.circuit.EditorGridScreen
import io.github.ptitjes.lava.core.circuit.EditorGridUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.grid.MultiWindowEditorHost
import io.github.ptitjes.lava.ui.workbench.WorkbenchShell
import org.jetbrains.compose.reload.DevelopmentEntryPoint

@Composable
@Preview
@DevelopmentEntryPoint
public fun App(
    presenter: WorkbenchPresenter = remember {
        WorkbenchPresenter(
            WorkbenchScreen(
                initialRootId = "MainWorkspace",
                initialDocId = "Welcome.md",
            )
        )
    },
    gridPresenter: EditorGridPresenter = remember {
        EditorGridPresenter(
            initialScreen = EditorGridScreen(
                initialRootId = "MainWorkspace",
                initialDocId = "Welcome.md",
            ),
        )
    },
) {
    val scope = rememberCoroutineScope()
    val stateFlow = remember(presenter, scope) { presenter.present(scope) }
    val state by stateFlow.collectAsState()

    val gridStateFlow = remember(gridPresenter, scope) { gridPresenter.present(scope) }
    val gridState by gridStateFlow.collectAsState()

    // Sync active document selection from workbench state into grid
    LaunchedEffect(state.activeDocId, state.activeRootId) {
        val rootId = state.activeRootId
        val docId = state.activeDocId
        if (rootId != null && docId != null) {
            gridState.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = rootId,
                    docId = docId,
                    title = docId,
                    isPreview = true,
                )
            )
        }
    }

    LavaTheme {
        WorkbenchShell(
            state = state,
            editorContent = {
                MultiWindowEditorHost(state = gridState)
            }
        )
    }
}
