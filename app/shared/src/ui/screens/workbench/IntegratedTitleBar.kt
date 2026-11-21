package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenu
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenuItem
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun IntegratedTitleBar(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.titleBarHeightDesktop,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .background(colors.surfaceTitleBar)
                .padding(horizontal = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Leading section: Window decoration, Back/Forward & Breadcrumb navigation
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            // Window Traffic Lights / Logo placeholder
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFFF5F56)),
                )
                Box(
                    modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFFFBD2E)),
                )
                Box(
                    modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF27C93F)),
                )
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            // Back and Forward Navigation buttons
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier.size(22.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(enabled = state.canGoBack) {
                                state.eventSink(WorkbenchScreen.Event.NavigateBack)
                            }
                            .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LavaText(
                        text = "‹",
                        style = typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color =
                            if (state.canGoBack) colors.textPrimary
                            else colors.textMuted.copy(alpha = 0.35f),
                    )
                }

                Box(
                    modifier =
                        Modifier.size(22.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(enabled = state.canGoForward) {
                                state.eventSink(WorkbenchScreen.Event.NavigateForward)
                            }
                            .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LavaText(
                        text = "›",
                        style = typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color =
                            if (state.canGoForward) colors.textPrimary
                            else colors.textMuted.copy(alpha = 0.35f),
                    )
                }
            }

            Spacer(modifier = Modifier.width(spacing.xxs))

            // Breadcrumb path segments
            if (state.breadcrumbSegments.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    state.breadcrumbSegments.forEachIndexed { index, segment ->
                        BreadcrumbSegmentItem(
                            segment = segment,
                            isLast = index == state.breadcrumbSegments.lastIndex,
                            onSelect = {
                                state.eventSink(WorkbenchScreen.Event.NavigateToBreadcrumb(segment))
                            },
                            onSelectSibling = { sibling ->
                                state.eventSink(
                                    WorkbenchScreen.Event.SelectBreadcrumbSibling(sibling),
                                )
                            },
                        )
                        if (index < state.breadcrumbSegments.lastIndex) {
                            LavaText(
                                text = "/",
                                style = typography.bodySmall,
                                color = colors.textMuted.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            } else if (state.activeDocumentTitle.isNotBlank()) {
                LavaText(
                    text = state.activeDocumentTitle,
                    style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Center section: Omnibar / Quick Switcher trigger
        Box(
            modifier =
                Modifier.width(280.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceElevated)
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
                            if (state.activeDocId != null) "Search or jump..."
                            else "Quick Switcher...",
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

        // Trailing section: Secondary Panel Toggle & Sync Status indicator
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            // Sidebar Toggle
            Box(
                modifier =
                    Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable {
                        state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                    },
                contentAlignment = Alignment.Center,
            ) {
                SidebarToggleIcon(
                    tint = if (state.isSidebarVisible) colors.accentPrimary else colors.textMuted,
                    size = 14.dp,
                )
            }

            // Secondary Inspector Toggle
            Box(
                modifier =
                    Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable {
                        state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                    },
                contentAlignment = Alignment.Center,
            ) {
                InspectorToggleIcon(
                    tint = if (state.isInspectorVisible) colors.accentPrimary else colors.textMuted,
                    size = 14.dp,
                )
            }
        }
    }
}

@Composable
private fun BreadcrumbSegmentItem(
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
                    typography.bodySmall.copy(
                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                        fontStyle =
                            if (segment.kind == BreadcrumbKind.HEADING) FontStyle.Italic
                            else FontStyle.Normal,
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
            LavaDropdownMenu(
                expanded = isMenuOpen,
                onDismissRequest = { isMenuOpen = false },
                modifier = Modifier.background(colors.surfaceElevated),
            ) {
                segment.siblings.forEach { sibling ->
                    LavaDropdownMenuItem(
                        text = {
                            LavaText(
                                text = sibling.title,
                                style =
                                    typography.bodySmall.copy(
                                        fontWeight =
                                            if (sibling.isSelected) FontWeight.Bold
                                            else FontWeight.Normal,
                                    ),
                                color =
                                    if (sibling.isSelected) colors.accentPrimary
                                    else colors.textPrimary,
                            )
                        },
                        onClick = {
                            isMenuOpen = false
                            onSelectSibling(sibling)
                        },
                    )
                }
            }
        }
    }
}
