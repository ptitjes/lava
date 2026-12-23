@file:Suppress("MatchingDeclarationName")

package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenu
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTooltip
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Stable
public class ToolWindowHeaderActionsState {
    public var actions: (@Composable RowScope.() -> Unit)? by mutableStateOf(null)
    public var keepActionsVisible: Boolean by mutableStateOf(false)
}

public val LocalToolWindowHeaderActions: ProvidableCompositionLocal<ToolWindowHeaderActionsState?> =
    compositionLocalOf {
        null
    }

public val LocalToolWindowActionButtonSize: ProvidableCompositionLocal<Dp?> = compositionLocalOf {
    null
}

public val LocalToolWindowActionIconSize: ProvidableCompositionLocal<Dp?> = compositionLocalOf {
    null
}

@Composable
public fun ToolWindowActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String? = null,
    content: @Composable (tint: Color) -> Unit,
) {
    val colors = LavaTheme.colors
    val buttonSize = LocalToolWindowActionButtonSize.current ?: 24.dp

    val button: @Composable () -> Unit = {
        LavaIconButton(
            onClick = onClick,
            modifier = modifier.size(buttonSize).focusProperties { canFocus = false },
        ) {
            content(colors.textSecondary)
        }
    }

    if (tooltip != null) {
        LavaTooltip(tooltip = { LavaText(tooltip) }) {
            button()
        }
    } else {
        button()
    }
}

@Composable
public fun ToolWindow(
    width: Dp,
    onClose: () -> Unit,
    headerContent: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    headerHorizontalPadding: Dp = LavaTheme.spacing.md,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    val hoverInteractionSource = remember { MutableInteractionSource() }
    val isHovered by hoverInteractionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }
    val headerActionsState = remember { ToolWindowHeaderActionsState() }
    var isMoreMenuOpen by remember { mutableStateOf(false) }
    val showActions =
        isHovered || isFocused || headerActionsState.keepActionsVisible || isMoreMenuOpen

    Row(
        modifier =
            modifier
                .fillMaxHeight()
                .width(width)
                .background(colors.surfaceSidebar)
                .hoverable(hoverInteractionSource)
                .onFocusChanged { isFocused = it.hasFocus },
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(38.dp)
                        .padding(horizontal = headerHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                headerContent()

                if (showActions) {
                    ToolWindowHeaderActions(
                        headerActionsState = headerActionsState,
                        isMoreMenuOpen = isMoreMenuOpen,
                        onMoreMenuOpenChange = { isMoreMenuOpen = it },
                        onClose = onClose,
                    )
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle),
            )

            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                CompositionLocalProvider(LocalToolWindowHeaderActions provides headerActionsState) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun ToolWindowHeaderActions(
    headerActionsState: ToolWindowHeaderActionsState,
    isMoreMenuOpen: Boolean,
    onMoreMenuOpenChange: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        headerActionsState.actions?.invoke(this)
        Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
            ToolWindowActionButton(
                onClick = { onMoreMenuOpenChange(true) },
                tooltip = "More Options",
            ) { tint ->
                ToolWindowMoreIcon(tint = tint, size = 16.dp)
            }
            LavaDropdownMenu(
                expanded = isMoreMenuOpen,
                onDismissRequest = { onMoreMenuOpenChange(false) },
                modifier = Modifier.background(colors.surfaceElevated),
            ) {}
        }
        ToolWindowActionButton(
            onClick = onClose,
            tooltip = "Hide",
        ) { tint ->
            ToolWindowHideIcon(tint = tint, size = 16.dp)
        }
    }
}
