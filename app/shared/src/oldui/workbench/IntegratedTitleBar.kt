package io.github.ptitjes.lava.oldui.workbench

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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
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
import io.github.ptitjes.lava.core.circuit.BreadcrumbKind
import io.github.ptitjes.lava.core.circuit.BreadcrumbSegment
import io.github.ptitjes.lava.core.circuit.SyncStatus
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun IntegratedTitleBar(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
    height: Dp = LavaTheme.spacing.titleBarHeightDesktop,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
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
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF5F56))
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFFBD2E))
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF27C93F))
                )
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            // Back and Forward Navigation buttons
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = state.canGoBack) {
                            state.eventSink(WorkbenchUiEvent.NavigateBack)
                        }
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "‹",
                        style = typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (state.canGoBack) colors.textPrimary else colors.textMuted.copy(alpha = 0.35f),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = state.canGoForward) {
                            state.eventSink(WorkbenchUiEvent.NavigateForward)
                        }
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "›",
                        style = typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (state.canGoForward) colors.textPrimary else colors.textMuted.copy(alpha = 0.35f),
                    )
                }
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            // Interactive Breadcrumb path
            val segments = if (state.breadcrumbSegments.isNotEmpty()) {
                state.breadcrumbSegments
            } else if (state.breadcrumbs.isNotEmpty()) {
                state.breadcrumbs.mapIndexed { idx, title ->
                    BreadcrumbSegment(
                        id = title,
                        title = title,
                        kind = if (idx == state.breadcrumbs.lastIndex) BreadcrumbKind.DOCUMENT else BreadcrumbKind.FOLDER,
                    )
                }
            } else {
                emptyList()
            }

            if (segments.isNotEmpty()) {
                segments.forEachIndexed { index, segment ->
                    if (index > 0) {
                        ChevronRightIcon(tint = colors.textMuted, size = 12.dp)
                    }

                    var isDropdownOpen by remember { mutableStateOf(false) }

                    Box {
                        val isHeading = segment.kind == BreadcrumbKind.HEADING
                        val isLast = index == segments.lastIndex
                        val hasSiblings = segment.siblings.isNotEmpty()

                        val textColor = when {
                            isHeading -> colors.accentPrimary
                            isLast -> colors.textPrimary
                            else -> colors.textSecondary
                        }

                        val displayText = if (isHeading) "# ${segment.title}" else segment.title

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable {
                                    if (hasSiblings) {
                                        isDropdownOpen = true
                                    } else {
                                        state.eventSink(WorkbenchUiEvent.NavigateToBreadcrumb(segment))
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = displayText,
                                style = typography.titleSmall,
                                fontStyle = if (isHeading) FontStyle.Italic else FontStyle.Normal,
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (hasSiblings) {
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "▾",
                                    style = typography.labelSmall,
                                    color = colors.textMuted,
                                )
                            }
                        }

                        if (hasSiblings) {
                            DropdownMenu(
                                expanded = isDropdownOpen,
                                onDismissRequest = { isDropdownOpen = false },
                            ) {
                                segment.siblings.forEach { sibling ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = sibling.title,
                                                style = typography.bodyMedium,
                                                fontWeight = if (sibling.isSelected) FontWeight.Bold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = {
                                            isDropdownOpen = false
                                            state.eventSink(WorkbenchUiEvent.SelectBreadcrumbSibling(sibling))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Lava Workbench",
                    style = typography.titleSmall,
                    color = colors.textPrimary,
                )
            }
        }

        // Center section: Quick Switcher Omnibar Trigger
        Box(
            modifier = Modifier
                .weight(1.2f, fill = false)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceContainer)
                .clickable { state.eventSink(WorkbenchUiEvent.TriggerQuickSwitcher) }
                .padding(horizontal = spacing.lg, vertical = spacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                SearchIcon(tint = colors.textSecondary, size = 14.dp)
                Text(
                    text = "Search or type a command…",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.borderSubtle)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "⌘P",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }

        // Trailing section: Sync Status Indicator & Panel Toggles
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            // Sync status badge
            val syncColor = when (state.syncStatus) {
                SyncStatus.CONNECTED, SyncStatus.SYNCED -> colors.syncConnected
                SyncStatus.CONNECTING -> colors.syncConnecting
                SyncStatus.OFFLINE -> colors.syncOffline
            }
            val syncLabel = when (state.syncStatus) {
                SyncStatus.SYNCED -> "In Sync"
                SyncStatus.CONNECTED -> "Connected"
                SyncStatus.CONNECTING -> "Syncing…"
                SyncStatus.OFFLINE -> "Offline"
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(syncColor)
                )
                Text(
                    text = syncLabel,
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }

            Spacer(modifier = Modifier.width(spacing.sm))

            // Quick copy URL button (when a document is active)
            val activeDocId = state.activeDocId
            val activeRootId = state.activeRootId
            if (activeDocId != null) {
                var isCopyMenuOpen by remember { mutableStateOf(false) }
                Box {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { isCopyMenuOpen = true }
                            .padding(4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "🔗",
                            style = typography.labelSmall,
                        )
                    }

                    DropdownMenu(
                        expanded = isCopyMenuOpen,
                        onDismissRequest = { isCopyMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Copy Canonical URL (lava:doc:…)", style = typography.bodySmall) },
                            onClick = {
                                isCopyMenuOpen = false
                                state.eventSink(
                                    WorkbenchUiEvent.CopyCanonicalUrl(
                                        docId = activeDocId,
                                        fragment = state.activeHeading,
                                    )
                                )
                            }
                        )
                        if (activeRootId != null) {
                            DropdownMenuItem(
                                text = { Text("Copy Path Alias (lava:…)", style = typography.bodySmall) },
                                onClick = {
                                    isCopyMenuOpen = false
                                    state.eventSink(
                                        WorkbenchUiEvent.CopyPathAlias(
                                            rootId = activeRootId,
                                            docId = activeDocId,
                                            fragment = state.activeHeading,
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(spacing.xs))
            }

            // Sidebar toggle button
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.eventSink(WorkbenchUiEvent.ToggleSidebar) }
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                SidebarToggleIcon(
                    tint = if (state.isSidebarVisible) colors.accentPrimary else colors.textSecondary,
                    size = 16.dp,
                )
            }

            // Inspector toggle button
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.eventSink(WorkbenchUiEvent.ToggleInspector) }
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                InspectorToggleIcon(
                    tint = if (state.isInspectorVisible) colors.accentPrimary else colors.textSecondary,
                    size = 16.dp,
                )
            }
        }
    }
}
