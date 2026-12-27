package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.AddIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronLeftIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronRightIcon
import io.github.ptitjes.lava.ui.screens.workbench.MenuIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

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

internal val CompactTopIslandButtonSize = 40.dp
internal val CompactIslandIconSize = 26.dp

/**
 * Floating top overlay islands for compact (phone) viewports, inspired by Obsidian mobile:
 * - Top-left circular island: navigation drawer toggle
 * - Top-right: collapsed collaborator avatars stack (when visible) + single three-dots pill island
 */
@Composable
internal fun CompactTopOverlayIslands(
    state: WorkbenchScreen.State,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDocumentMenu: () -> Unit = { state.eventSink(WorkbenchScreen.Event.ToggleInspector) },
    onOpenPresenceSheet: () -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val islandButtonSize = CompactTopIslandButtonSize
    val islandIconSize = 26.dp
    val hPad = spacing.compactIslandHorizontalPadding
    val visibleCollaborators =
        visibleTopIslandCollaborators(
            collaborators = state.collaborators,
            localUsername = state.localUsername,
        )

    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = hPad, vertical = spacing.xs),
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

        // Top-right collapsed collaborator avatars + three vertical dots island
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            CompactCollaboratorAvatarStack(
                collaborators = visibleCollaborators,
                onClick = onOpenPresenceSheet,
            )

            Box(
                modifier =
                    Modifier.clip(CircleShape)
                        .background(colors.surfaceElevated.copy(alpha = 0.94f)),
                contentAlignment = Alignment.Center,
            ) {
                LavaIconButton(
                    onClick = onOpenDocumentMenu,
                    modifier =
                        Modifier.size(islandButtonSize).semantics {
                            contentDescription = "Document menu"
                        },
                ) {
                    LavaIcon(
                        imageVector = LavaIcons.moreVert,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private val CenteredGlyphLineHeightStyle =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    )

/**
 * Floating bottom navigator pill island for compact (phone) viewports, inspired by Obsidian mobile.
 * Disappears when the editor has cursor focus/selection (making room for the editing toolbar) or
 * when scrolling down.
 */
@Composable
internal fun CompactBottomNavigatorIsland(
    state: WorkbenchScreen.State,
    onOpenOpenedDocumentsOverview: () -> Unit,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val pillShape = RoundedCornerShape(28.dp)
    val islandButtonSize = CompactTopIslandButtonSize
    val islandIconSize = CompactIslandIconSize

    Row(
        modifier =
            modifier
                .padding(horizontal = spacing.compactIslandHorizontalPadding, vertical = spacing.xs)
                .clip(pillShape)
                .background(colors.surfaceElevated.copy(alpha = 0.95f))
                .padding(horizontal = spacing.xs, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CompactHistoryButtons(
            canGoBack = state.canGoBack,
            canGoForward = state.canGoForward,
            buttonSize = islandButtonSize,
            iconSize = islandIconSize,
            onNavigateBack = { state.eventSink(WorkbenchScreen.Event.NavigateBack) },
            onNavigateForward = { state.eventSink(WorkbenchScreen.Event.NavigateForward) },
        )
        NavigatorIconButton(
            contentDescription = "Quick Switcher",
            buttonSize = islandButtonSize,
            onClick = { state.eventSink(WorkbenchScreen.Event.TriggerQuickSwitcher) },
        ) {
            SearchIcon(tint = colors.textPrimary, size = islandIconSize)
        }
        NavigatorIconButton(
            contentDescription = "New Document",
            buttonSize = islandButtonSize,
            onClick = { state.eventSink(WorkbenchScreen.Event.CreateNewDocument) },
        ) {
            AddIcon(tint = colors.textPrimary, size = islandIconSize)
        }
        NavigatorOpenedDocumentsButton(
            count = state.openDocumentCount,
            buttonSize = islandButtonSize,
            onClick = onOpenOpenedDocumentsOverview,
        )
        NavigatorIconButton(
            contentDescription = "Open Menu",
            buttonSize = islandButtonSize,
            onClick = onToggleDrawer,
        ) {
            MenuIcon(tint = colors.textPrimary, size = islandIconSize)
        }
    }
}

@Composable
private fun CompactHistoryButtons(
    canGoBack: Boolean,
    canGoForward: Boolean,
    buttonSize: Dp,
    iconSize: Dp,
    onNavigateBack: () -> Unit,
    onNavigateForward: () -> Unit,
) {
    val colors = LavaTheme.colors
    NavigatorIconButton(
        contentDescription = "Navigate Back",
        enabled = canGoBack,
        buttonSize = buttonSize,
        onClick = onNavigateBack,
    ) {
        ChevronLeftIcon(
            tint = if (canGoBack) colors.textPrimary else colors.textMuted,
            size = iconSize,
        )
    }
    NavigatorIconButton(
        contentDescription = "Navigate Forward",
        enabled = canGoForward,
        buttonSize = buttonSize,
        onClick = onNavigateForward,
    ) {
        ChevronRightIcon(
            tint = if (canGoForward) colors.textPrimary else colors.textMuted,
            size = iconSize,
        )
    }
}

@Composable
private fun NavigatorIconButton(
    contentDescription: String,
    buttonSize: Dp,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    LavaIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier =
            Modifier.size(buttonSize).semantics {
                this.contentDescription = contentDescription
            },
        content = icon,
    )
}

@Composable
private fun NavigatorOpenedDocumentsButton(
    count: Int,
    buttonSize: Dp,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    Box(
        modifier =
            Modifier.size(buttonSize).clip(CircleShape).clickable(onClick = onClick).semantics {
                contentDescription = "Opened documents count"
            },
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
                text = "$count",
                style =
                    typography.labelMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        lineHeight = 14.sp,
                        lineHeightStyle = CenteredGlyphLineHeightStyle,
                    ),
                color = colors.textPrimary,
            )
        }
    }
}
