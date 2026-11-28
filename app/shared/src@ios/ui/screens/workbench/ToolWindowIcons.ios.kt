package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import io.github.ptitjes.lava.ui.screens.tree.TreeAddIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeShareIcon

@Composable
public actual fun ToolWindowAddIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    TreeAddIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowJoinRootIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    TreeShareIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowRevealIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    SearchIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowExpandAllIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    ChevronDownIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowCollapseAllIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    ChevronRightIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowMoreIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    MoreHorizontalIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowHideIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    CloseIcon(tint = tint, modifier = modifier, size = size)
}

@Composable
public actual fun ToolWindowOutlineIcon(
    tint: Color,
    modifier: Modifier,
    size: Dp,
) {
    OutlineIcon(tint = tint, modifier = modifier, size = size)
}
