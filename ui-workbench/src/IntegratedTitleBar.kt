package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.components.AvatarCircle
import io.github.ptitjes.lava.ui.contracts.BreadcrumbKind
import io.github.ptitjes.lava.ui.contracts.BreadcrumbSegment
import io.github.ptitjes.lava.ui.contracts.BreadcrumbSibling
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenu
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaIndicatorLed
import io.github.ptitjes.lava.ui.kit.LavaSelectableIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.screens.workbench.LavaLogoIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.screens.workbench.SettingsIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun IntegratedTitleBar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.titleBarHeightDesktop,
) {
    WorkbenchTopBarContent(
        state = state,
        modifier = modifier,
        height = height,
    )
}

@Composable
public fun WorkbenchTopBarContent(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.titleBarHeightDesktop,
) {
    val spacing = LavaTheme.spacing

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = height)
                .height(height)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
    ) {
        WorkbenchTopBarLeading(
            state = state,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        WorkbenchTopBarOmnibar(
            state = state,
            modifier = Modifier.align(Alignment.Center),
        )
        WorkbenchTopBarTrailing(
            state = state,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
public fun WorkbenchTopBarLeading(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        LavaLogoIcon(
            modifier = Modifier.padding(start = spacing.xs),
            size = 20.dp,
        )

        // Leading section: User menu button
        UserMenu(state)
    }
}

@Composable
private fun UserMenu(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    var isUserMenuOpen by remember { mutableStateOf(false) }
    val displayName = state.localUsername.trim().ifBlank { "Local User" }
    val statusColor = syncStatusLedColor(state.syncStatus)

    fun closeMenu() {
        isUserMenuOpen = false
    }

    LavaSelectableIconButton(
        modifier = modifier.padding(spacing.sm),
        selected = isUserMenuOpen,
        onClick = { isUserMenuOpen = !isUserMenuOpen },
    ) {
        Row(
            modifier =
                Modifier.clip(RoundedCornerShape(spacing.smallCornerRadius))
                    .clickable { isUserMenuOpen = true }
                    .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                AvatarCircle(
                    modifier = Modifier.align(Alignment.Center).padding(vertical = spacing.xxs),
                    text = displayName,
                    style = typography.labelMedium,
                    backgroundColor = colors.accentPrimary,
                    textColor = colors.textPrimary,
                    size = 20.dp,
                    fontWeight = FontWeight.ExtraBold,
                )

                LavaIndicatorLed(
                    modifier = Modifier.align(Alignment.TopEnd),
                    color = statusColor,
                )
            }

            Spacer(modifier = Modifier.width(spacing.md))

            LavaText(
                text = displayName,
                style = typography.bodyMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.width(spacing.xxs))

            ChevronDownIcon(
                tint = colors.textPrimary,
                size = 18.dp,
            )
        }

        UserDropdownMenu(
            isUserMenuOpen = isUserMenuOpen,
            state = state,
            displayName = displayName,
            onCloseMenu = ::closeMenu,
        )
    }
}

@Composable
private fun UserDropdownMenu(
    isUserMenuOpen: Boolean,
    state: WorkbenchScreen.State,
    displayName: String,
    onCloseMenu: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val statusColor = syncStatusLedColor(state.syncStatus)
    val statusText = syncStatusLabel(state.syncStatus)

    LavaDropdownMenu(
        expanded = isUserMenuOpen,
        onDismissRequest = { onCloseMenu() },
        modifier = Modifier.background(colors.surfaceElevated),
    ) {
        item(
            onClick = {
                onCloseMenu()
                state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
            },
        ) {
            UserMenuStatusHeader(
                displayName = displayName,
                statusColor = statusColor,
                statusText = statusText,
            )
        }
        separator()
        item(
            onClick = {
                onCloseMenu()
                state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
            },
        ) {
            LavaText(
                text = "Network Diagnostics",
                style = typography.bodySmall,
                color = colors.textPrimary,
            )
        }
        item(
            onClick = {
                onCloseMenu()
                state.eventSink(WorkbenchScreen.Event.OpenSettings)
            },
        ) {
            LavaText(
                text = "Settings",
                style = typography.bodySmall,
                color = colors.textPrimary,
            )
        }
    }
}

@Composable
private fun UserMenuStatusHeader(
    displayName: String,
    statusColor: Color,
    statusText: String,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        LavaText(
            text = displayName,
            style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            LavaIndicatorLed(color = statusColor)
            LavaText(
                text = statusText,
                style = typography.labelSmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
public fun WorkbenchTopBarOmnibar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    // Center section: Omnibar / Quick Switcher trigger
    Box(
        modifier =
            modifier
                .width(280.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceSidebar)
                .clickable { state.eventSink(WorkbenchScreen.Event.TriggerQuickSwitcher) }
                .padding(horizontal = spacing.sm),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                SearchIcon(tint = colors.textMuted, size = 12.dp)
                LavaText(
                    text =
                        if (state.activeDocId != null) "Search or jump..." else "Quick Switcher...",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }

            // Keyboard Shortcut pill
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(3.dp))
                        .background(colors.surface)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                LavaText(
                    text = "⌘K",
                    style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
public fun WorkbenchTopBarTrailing(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LavaIconButton(
            onClick = { state.eventSink(WorkbenchScreen.Event.OpenSettings) },
            modifier = Modifier.size(28.dp).semantics { contentDescription = "Settings" },
        ) {
            SettingsIcon(tint = colors.textSecondary, size = 20.dp)
        }
    }
}

@Composable
internal fun BreadcrumbSegmentItem(
    segment: BreadcrumbSegment,
    isLast: Boolean,
    onSelect: () -> Unit,
    onSelectSibling: (BreadcrumbSibling) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    var isMenuOpen by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Row(
            modifier =
                Modifier.clip(RoundedCornerShape(4.dp))
                    .clickable {
                        if (segment.siblings.isNotEmpty()) {
                            isMenuOpen = true
                        } else {
                            onSelect()
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            LavaText(
                text = segment.title,
                style =
                    typography.labelSmall.copy(
                        fontWeight = FontWeight.Normal,
                        fontStyle =
                            if (segment.kind == BreadcrumbKind.HEADING)
                                androidx.compose.ui.text.font.FontStyle.Italic
                            else androidx.compose.ui.text.font.FontStyle.Normal,
                    ),
                color = if (isLast) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (segment.siblings.isNotEmpty()) {
                ChevronDownIcon(tint = colors.textMuted, size = 8.dp)
            }
        }

        if (segment.siblings.isNotEmpty()) {
            BreadcrumbSiblingMenu(
                expanded = isMenuOpen,
                siblings = segment.siblings,
                onDismissRequest = { isMenuOpen = false },
                onSelectSibling = { sibling ->
                    isMenuOpen = false
                    onSelectSibling(sibling)
                },
            )
        }
    }
}

@Composable
private fun BreadcrumbSiblingMenu(
    expanded: Boolean,
    siblings: List<BreadcrumbSibling>,
    onDismissRequest: () -> Unit,
    onSelectSibling: (BreadcrumbSibling) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    LavaDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.background(colors.surfaceElevated),
    ) {
        siblings.forEach { sibling ->
            selectableItem(
                selected = sibling.isSelected,
                onClick = { onSelectSibling(sibling) },
            ) {
                LavaText(
                    text = sibling.title,
                    style =
                        typography.bodySmall.copy(
                            fontWeight =
                                if (sibling.isSelected) FontWeight.Bold else FontWeight.Normal,
                        ),
                    color = if (sibling.isSelected) colors.accentPrimary else colors.textPrimary,
                )
            }
        }
    }
}
