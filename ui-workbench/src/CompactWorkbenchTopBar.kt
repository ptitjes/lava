package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.MenuIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.screens.workbench.SettingsIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun CompactWorkbenchTopBar(
    state: WorkbenchScreen.State,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenOpenedDocumentsOverview: (() -> Unit)? = null,
    height: Dp = LavaTheme.spacing.titleBarHeightTouch,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .background(colors.surfaceTitleBar)
                .padding(horizontal = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DrawerToggleButton(onToggleDrawer = onToggleDrawer)
        Spacer(modifier = Modifier.width(spacing.xs))
        ActiveDocumentTitle(title = state.activeDocumentTitle)
        Spacer(modifier = Modifier.width(spacing.xs))
        OpenedDocumentsCountPill(
            count = state.openDocumentCount,
            onClick = onOpenOpenedDocumentsOverview,
        )
        Spacer(modifier = Modifier.width(spacing.xs))
        SettingsButton(onOpenSettings = { state.eventSink(WorkbenchScreen.Event.OpenSettings) })
    }
}

@Composable
private fun DrawerToggleButton(
    onToggleDrawer: () -> Unit,
    iconSize: Dp = 20.dp,
    buttonSize: Dp = LavaTheme.spacing.minTouchTarget,
) {
    val colors = LavaTheme.colors
    LavaIconButton(
        onClick = onToggleDrawer,
        modifier =
            Modifier.size(buttonSize).semantics {
                contentDescription = "Toggle Navigation Drawer"
            },
    ) {
        MenuIcon(tint = colors.textPrimary, size = iconSize)
    }
}

@Composable
private fun RowScope.ActiveDocumentTitle(title: String) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val docTitle = title.ifBlank { "Untitled" }

    LavaText(
        text = docTitle,
        style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.weight(1f).padding(horizontal = spacing.xs).semantics {
                contentDescription = "Active document: $docTitle"
            },
    )
}

@Composable
private fun OpenedDocumentsCountPill(count: Int, onClick: (() -> Unit)?) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceElevated)
                .clickable(enabled = onClick != null) { onClick?.invoke() }
                .padding(horizontal = spacing.sm, vertical = spacing.xxs)
                .semantics { contentDescription = "Opened documents count" },
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = "$count",
            style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun SettingsButton(
    onOpenSettings: () -> Unit,
    iconSize: Dp = 18.dp,
    buttonSize: Dp = LavaTheme.spacing.minTouchTarget,
) {
    val colors = LavaTheme.colors
    LavaIconButton(
        onClick = onOpenSettings,
        modifier =
            Modifier.size(buttonSize).semantics {
                contentDescription = "Settings"
            },
    ) {
        SettingsIcon(tint = colors.textSecondary, size = iconSize)
    }
}

/**
 * Floating top overlay islands for compact (phone) viewports, inspired by Obsidian mobile:
 * - Top-left circular island: navigation drawer toggle
 * - Top-right pill island: inspector toggle & settings
 */
@Composable
public fun CompactTopOverlayIslands(
    state: WorkbenchScreen.State,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val pillShape = RoundedCornerShape(24.dp)
    val islandButtonSize = 40.dp
    val islandIconSize = 22.dp

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.sm, vertical = spacing.xs)
                .testTag("compact_top_overlay_islands"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Top-left drawer button island
        Box(
            modifier =
                Modifier.clip(CircleShape).background(colors.surfaceElevated.copy(alpha = 0.94f)),
            contentAlignment = Alignment.Center,
        ) {
            DrawerToggleButton(
                onToggleDrawer = onToggleDrawer,
                iconSize = islandIconSize,
                buttonSize = islandButtonSize,
            )
        }

        // Top-right actions island
        Row(
            modifier =
                Modifier.clip(pillShape)
                    .background(colors.surfaceElevated.copy(alpha = 0.94f))
                    .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            LavaIconButton(
                onClick = { state.eventSink(WorkbenchScreen.Event.ToggleInspector) },
                modifier =
                    Modifier.size(islandButtonSize).semantics {
                        contentDescription = "Toggle Inspector"
                    },
            ) {
                LavaText(
                    text = "⋮",
                    style = LavaTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )
            }
            SettingsButton(
                onOpenSettings = { state.eventSink(WorkbenchScreen.Event.OpenSettings) },
                iconSize = islandIconSize,
                buttonSize = islandButtonSize,
            )
        }
    }
}

/**
 * Floating bottom navigator pill island for compact (phone) viewports, inspired by Obsidian mobile.
 * Disappears when the editor has cursor focus/selection (making room for the editing toolbar) or
 * when scrolling down.
 */
@Composable
public fun CompactBottomNavigatorIsland(
    state: WorkbenchScreen.State,
    onOpenOpenedDocumentsOverview: () -> Unit,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val pillShape = RoundedCornerShape(28.dp)
    val islandButtonSize = 40.dp
    val islandIconSize = 22.dp

    Row(
        modifier =
            modifier
                .padding(horizontal = spacing.sm, vertical = spacing.xs)
                .clip(pillShape)
                .background(colors.surfaceElevated.copy(alpha = 0.95f))
                .padding(horizontal = spacing.xs, vertical = 2.dp)
                .testTag("compact_bottom_navigator_island"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Back
        LavaIconButton(
            onClick = { state.eventSink(WorkbenchScreen.Event.NavigateBack) },
            enabled = state.canGoBack,
            modifier =
                Modifier.size(islandButtonSize).semantics {
                    contentDescription = "Navigate Back"
                },
        ) {
            LavaText(
                text = "‹",
                style = typography.titleLarge.copy(fontSize = 24.sp),
                color = if (state.canGoBack) colors.textPrimary else colors.textMuted,
            )
        }

        // Forward
        LavaIconButton(
            onClick = { state.eventSink(WorkbenchScreen.Event.NavigateForward) },
            enabled = state.canGoForward,
            modifier =
                Modifier.size(islandButtonSize).semantics {
                    contentDescription = "Navigate Forward"
                },
        ) {
            LavaText(
                text = "›",
                style = typography.titleLarge.copy(fontSize = 24.sp),
                color = if (state.canGoForward) colors.textPrimary else colors.textMuted,
            )
        }

        // Quick Switcher / Search
        LavaIconButton(
            onClick = { state.eventSink(WorkbenchScreen.Event.TriggerQuickSwitcher) },
            modifier =
                Modifier.size(islandButtonSize).semantics {
                    contentDescription = "Quick Switcher"
                },
        ) {
            SearchIcon(tint = colors.textPrimary, size = islandIconSize)
        }

        // New Document
        LavaIconButton(
            onClick = { state.eventSink(WorkbenchScreen.Event.CreateNewDocument) },
            modifier =
                Modifier.size(islandButtonSize).semantics {
                    contentDescription = "New Document"
                },
        ) {
            LavaText(
                text = "+",
                style = typography.titleLarge.copy(fontSize = 24.sp),
                color = colors.textPrimary,
            )
        }

        // Opened Documents Count Pill
        Box(
            modifier =
                Modifier.size(islandButtonSize)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenOpenedDocumentsOverview)
                    .semantics { contentDescription = "Opened documents count" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .border(1.5.dp, colors.textPrimary, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = "${state.openDocumentCount}",
                    style = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
        }

        // Drawer / Menu
        LavaIconButton(
            onClick = onToggleDrawer,
            modifier =
                Modifier.size(islandButtonSize).semantics {
                    contentDescription = "Open Menu"
                },
        ) {
            MenuIcon(tint = colors.textPrimary, size = islandIconSize)
        }
    }
}
