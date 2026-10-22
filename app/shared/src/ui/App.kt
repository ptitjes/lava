package io.github.ptitjes.lava.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import org.jetbrains.compose.reload.DevelopmentEntryPoint

@Composable
@Preview
@DevelopmentEntryPoint
public fun App(
    graph: AppGraph = remember { getPlatformAppGraph() },
) {
}
