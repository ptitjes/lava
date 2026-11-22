package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Stable
public class ToolWindowHeaderActionsState {
    public var actions: (@Composable RowScope.() -> Unit)? by mutableStateOf(null)
}

public val LocalToolWindowHeaderActions: ProvidableCompositionLocal<ToolWindowHeaderActionsState?> =
    compositionLocalOf {
        null
    }

@Composable
public fun ToolWindowActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (tint: Color) -> Unit,
) {
    val colors = LavaTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val hoverBackground =
        if (colors.isDark) colors.surfaceElevated else colors.borderSubtle
    val background = if (isHovered) hoverBackground else Color.Transparent
    val tint = if (isHovered) colors.textPrimary else colors.textMuted

    Box(
        modifier =
            modifier
                .size(22.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(background)
                .hoverable(interactionSource)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content(tint)
    }
}
