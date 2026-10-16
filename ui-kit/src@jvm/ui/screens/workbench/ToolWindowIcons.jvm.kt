package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.icons.AllIconsKeys

@Composable
public actual fun ToolWindowAddIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            key = AllIconsKeys.General.Add,
            contentDescription = "New",
            modifier = Modifier.size(size),
            tint = tint,
        )
        Canvas(modifier = Modifier.size(size)) {
            val triangleSize = this.size.minDimension * 0.28f
            val path =
                Path().apply {
                    moveTo(this@Canvas.size.width, this@Canvas.size.height - triangleSize)
                    lineTo(this@Canvas.size.width, this@Canvas.size.height)
                    lineTo(this@Canvas.size.width - triangleSize, this@Canvas.size.height)
                    close()
                }
            drawPath(path = path, color = tint)
        }
    }
}

@Composable
public actual fun ToolWindowJoinRootIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.Vcs.Fetch,
        contentDescription = "Join Shared Root",
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public actual fun ToolWindowRevealIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.General.Locate,
        contentDescription = "Select Opened File",
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public actual fun ToolWindowExpandAllIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.Actions.Expandall,
        contentDescription = "Expand All",
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public actual fun ToolWindowCollapseAllIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.Actions.Collapseall,
        contentDescription = "Collapse All",
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public actual fun ToolWindowMoreIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.Actions.More,
        contentDescription = "More Options",
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public actual fun ToolWindowHideIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.General.HideToolWindow,
        contentDescription = "Hide",
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public actual fun ToolWindowOutlineIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    Icon(
        key = AllIconsKeys.Toolwindows.ToolWindowStructure,
        contentDescription = "Outline",
        modifier = modifier.size(size),
        tint = tint,
    )
}
