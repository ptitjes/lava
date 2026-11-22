package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun PrimarySidebar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val hoverInteractionSource = remember { MutableInteractionSource() }
    val isHovered by hoverInteractionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }
    val showActions = isHovered || isFocused
    val headerActionsState = remember { ToolWindowHeaderActionsState() }

    Row(
        modifier =
            modifier
                .fillMaxHeight()
                .width(state.sidebarWidthDp.dp)
                .background(colors.surfaceSidebar)
                .hoverable(hoverInteractionSource)
                .onFocusChanged { isFocused = it.hasFocus },
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            // Header
            val title =
                when (state.activeActivity) {
                    ActivityItem.EXPLORER -> "EXPLORER"
                    ActivityItem.SEARCH -> "SEARCH"
                    ActivityItem.KEYRING -> "KEYRING & PEERS"
                    ActivityItem.BACKLINKS -> "BACKLINKS"
                    ActivityItem.SETTINGS -> "SETTINGS"
                }

            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp).padding(horizontal = spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LavaText(
                    text = title,
                    style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                )
                if (showActions) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        headerActionsState.actions?.invoke(this)
                        ToolWindowActionButton(
                            onClick = { state.eventSink(WorkbenchScreen.Event.ToggleSidebar) },
                        ) { tint ->
                            CloseIcon(tint = tint, size = 12.dp)
                        }
                    }
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle),
            )

            // Body
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                CompositionLocalProvider(LocalToolWindowHeaderActions provides headerActionsState) {
                    if (content != null) {
                        content()
                    } else {
                        DefaultSidebarContent(state = state)
                    }
                }
            }
        }
    }
}

@Composable
private fun DefaultSidebarContent(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxSize().padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        when (state.activeActivity) {
            ActivityItem.EXPLORER -> {
                LavaText(
                    text = "ROOTS",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    modifier =
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.accentMuted)
                            .padding(horizontal = spacing.sm, vertical = spacing.xs),
                ) {
                    ExplorerIcon(tint = colors.accentPrimary, size = 14.dp)
                    LavaText(
                        text = state.activeRootId ?: "Default Root",
                        style = typography.bodySmall,
                        color = colors.textPrimary,
                    )
                }
                state.activeDocId?.let { docId ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        modifier =
                            Modifier.fillMaxWidth().padding(start = spacing.lg, top = spacing.xxs),
                    ) {
                        ChevronRightIcon(tint = colors.textMuted, size = 10.dp)
                        LavaText(
                            text = docId,
                            style = typography.bodySmall,
                            color = colors.accentPrimary,
                        )
                    }
                }
            }
            ActivityItem.SEARCH -> {
                LavaText(
                    text = "Find in Root",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            ActivityItem.KEYRING -> {
                LavaText(
                    text = "Local Peer & Trusted Keys",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            ActivityItem.BACKLINKS -> {
                LavaText(
                    text = "Linked References",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            ActivityItem.SETTINGS -> {
                LavaText(
                    text = "Workbench Preferences",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
