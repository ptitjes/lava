package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
public expect fun ToolWindowAddIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowJoinRootIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowRevealIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowExpandAllIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowCollapseAllIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowMoreIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowHideIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)

@Composable
public expect fun ToolWindowOutlineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
)
