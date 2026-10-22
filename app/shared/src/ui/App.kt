package io.github.ptitjes.lava.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsUi
import org.jetbrains.compose.reload.DevelopmentEntryPoint

@Composable
@Preview
@DevelopmentEntryPoint
public fun App(
    graph: AppGraph = remember { getPlatformAppGraph() },
) {
    NetworkDiagnosticsUi(
        modifier = Modifier.fillMaxSize(),
        state = NetworkDiagnosticsScreen.State(
            isOpen = true,
            eventSink = {},
        )
    )
}
