package io.github.ptitjes.lava.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.overlay.ContentWithOverlays
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme
import org.jetbrains.compose.reload.DevelopmentEntryPoint

@Composable
@Preview
@DevelopmentEntryPoint
public fun App(
    graph: AppGraph = remember { getPlatformAppGraph() },
    modifier: Modifier = Modifier,
) {
    LavaTheme {
        CircuitCompositionLocals(circuit = graph.circuit) {
            ContentWithOverlays(modifier = modifier) {
                CircuitContent(
                    screen = WorkbenchScreen(),
                )
            }
        }
    }
}
