package io.github.ptitjes.lava

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.theme.LavaTheme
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
) {
    val scope = rememberCoroutineScope()
    val stateFlow = remember(presenter, scope) { presenter.present(scope) }
    val state by stateFlow.collectAsState()

    LavaTheme {
        WorkbenchShell(state = state)
    }
}
