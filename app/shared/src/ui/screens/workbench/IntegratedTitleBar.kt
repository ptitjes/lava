package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenu
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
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
    height: Dp = Dp.Unspecified,
    backgroundColor: Color = LavaTheme.colors.surfaceTitleBar,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (height != Dp.Unspecified) Modifier.height(height) else Modifier)
                .background(backgroundColor)
                .padding(horizontal = spacing.md),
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
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    var isUserMenuOpen by remember { mutableStateOf(false) }
    val syncColor =
        when (state.syncStatus) {
            SyncStatus.SYNCED,
            SyncStatus.CONNECTED -> colors.syncConnected
            SyncStatus.CONNECTING -> colors.syncConnecting
            SyncStatus.OFFLINE -> colors.syncOffline
        }

    // Leading section: User menu button
    Box(modifier = modifier) {
        Row(
            modifier =
                Modifier.clip(RoundedCornerShape(spacing.smallCornerRadius))
                    .clickable { isUserMenuOpen = true }
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            AvatarCircle(
                text = state.localUsername,
                size = 20.dp,
            )
            Box(
                modifier =
                    Modifier.size(7.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(syncColor),
            )
            SyncIcon(
                tint = colors.textSecondary,
                size = 14.dp,
            )
            LavaText(
                text = state.localUsername,
                style = typography.bodySmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        LavaDropdownMenu(
            expanded = isUserMenuOpen,
            onDismissRequest = { isUserMenuOpen = false },
            modifier = Modifier.background(colors.surfaceElevated),
        ) {
            item(
                onClick = {
                    isUserMenuOpen = false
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
                    isUserMenuOpen = false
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
                .height(24.dp)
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
