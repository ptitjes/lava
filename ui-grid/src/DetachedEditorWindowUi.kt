@file:Suppress("LongMethod", "CyclomaticComplexMethod", "TooManyFunctions", "LongParameterList")

package io.github.ptitjes.lava.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.contracts.DetachedEditorWindowScreen
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.TearOffIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(DetachedEditorWindowScreen::class, AppScope::class)
@Composable
public fun DetachedEditorWindowUi(
    state: DetachedEditorWindowScreen.State,
    modifier: Modifier = Modifier,
) {
    val window = state.window
    if (window == null) {
        Box(modifier = modifier.fillMaxSize())
        return
    }

    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(modifier = modifier.fillMaxSize().background(colors.surfaceContainer)) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .height(spacing.titleBarHeightDesktop)
                    .background(colors.surfaceElevated)
                    .padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaText(
                text = window.title,
                style = typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
            )

            Spacer(modifier = Modifier.weight(1f))

            Box(
                modifier =
                    Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).clickable {
                        state.eventSink(DetachedEditorWindowScreen.Event.DockToMain)
                    },
                contentAlignment = Alignment.Center,
            ) {
                TearOffIcon(tint = colors.textSecondary, size = 12.dp)
            }

            Box(
                modifier =
                    Modifier.padding(start = spacing.xs)
                        .size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable {
                            state.eventSink(DetachedEditorWindowScreen.Event.CloseWindow)
                        },
                contentAlignment = Alignment.Center,
            ) {
                CloseIcon(tint = colors.textSecondary, size = 11.dp)
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            EditorGridView(
                node = window.rootPane,
                draggedTab = null,
                hoveredLeafId = null,
                draggedTabQuadrant = null,
                eventSink = { gridEvent ->
                    state.eventSink(DetachedEditorWindowScreen.Event.GridEvent(gridEvent))
                },
                editorContent = null,
            )
        }
    }
}
