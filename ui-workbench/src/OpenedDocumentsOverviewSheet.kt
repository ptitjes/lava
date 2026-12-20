package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeTextDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.PinIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** Modal bottom sheet presenting a flat overview of all opened editor tabs across BSP leaves. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun OpenedDocumentsOverviewSheet(
    tabs: List<EditorTab>,
    activeTabId: String?,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onCloseOtherTabs: (keepTabId: String) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewDocument: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activeDocId: String? = null,
    activeRootId: String? = null,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val effectiveTabs =
        remember(tabs, activeDocId, activeRootId) {
            if (tabs.isEmpty() && activeDocId != null && activeRootId != null) {
                listOf(
                    EditorTab(
                        id = "tab-active",
                        rootId = RootId(activeRootId),
                        docId = DocId(activeDocId),
                        title = activeDocId,
                    ),
                )
            } else {
                tabs
            }
        }

    val sortedTabs =
        remember(effectiveTabs) {
            effectiveTabs.sortedByDescending { it.isPinned }
        }

    val currentActiveTab =
        remember(effectiveTabs, activeTabId, activeDocId, activeRootId) {
            effectiveTabs.firstOrNull { it.id == activeTabId }
                ?: effectiveTabs.firstOrNull {
                    it.docId.value == activeDocId && it.rootId.value == activeRootId
                }
                ?: effectiveTabs.firstOrNull()
        }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { contentDescription = "Opened Documents Overview" },
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .align(Alignment.CenterHorizontally)
                    .navigationBarsPadding()
                    .padding(bottom = spacing.md),
        ) {
            // Header with Title and Global Actions
            Row(
                modifier =
                    Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LavaText(
                    text = "Opened Documents (${effectiveTabs.size})",
                    style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )

                LavaButton(
                    onClick = onNewDocument,
                ) {
                    LavaText("+ New Document", style = typography.labelMedium)
                }
            }

            // Secondary Action Row (Close Others / Close All)
            if (effectiveTabs.isNotEmpty()) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(horizontal = spacing.md, vertical = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (currentActiveTab != null && effectiveTabs.size > 1) {
                        LavaOutlinedButton(
                            onClick = { onCloseOtherTabs(currentActiveTab.id) },
                        ) {
                            LavaText("Close Others", style = typography.labelSmall)
                        }
                    }

                    LavaOutlinedButton(
                        onClick = onCloseAllTabs,
                    ) {
                        LavaText("Close All", style = typography.labelSmall)
                    }
                }
            }

            HorizontalDivider(
                color = colors.borderSubtle,
                modifier = Modifier.padding(vertical = spacing.xs),
            )

            // Flat list of open tabs
            if (sortedTabs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    LavaText(
                        text = "No open documents",
                        style = typography.bodyMedium,
                        color = colors.textMuted,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(sortedTabs, key = { it.id }) { tab ->
                        val isActive = tab.id == currentActiveTab?.id
                        OpenedDocumentRow(
                            tab = tab,
                            isActive = isActive,
                            onSelect = { onSelectTab(tab) },
                            onClose = { onCloseTab(tab) },
                            onTogglePin = { onTogglePinTab(tab) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenedDocumentRow(
    tab: EditorTab,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val rowShape = RoundedCornerShape(8.dp)
    val background = if (isActive) colors.accentSelected else Color.Transparent

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = spacing.md, vertical = spacing.xxs)
                .clip(rowShape)
                .background(background, rowShape)
                .clickable { onSelect() }
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        // Document Icon
        val iconTint = if (isActive) colors.textPrimary else colors.textSecondary
        when {
            tab.title.endsWith(".mdld", ignoreCase = true) ->
                TreeMarkdownLdDocumentIcon(tint = iconTint, size = 18.dp)
            tab.title.endsWith(".md", ignoreCase = true) ->
                TreeMarkdownDocumentIcon(tint = iconTint, size = 18.dp)
            tab.title.endsWith(".txt", ignoreCase = true) ->
                TreeTextDocumentIcon(tint = iconTint, size = 18.dp)
            else -> TreeDocumentIcon(tint = iconTint, size = 18.dp)
        }

        // Title and Indicators
        Column(modifier = Modifier.weight(1f)) {
            LavaText(
                text = tab.title,
                style =
                    typography.bodyMedium.copy(
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        fontStyle = if (tab.isPreview) FontStyle.Italic else FontStyle.Normal,
                    ),
                color = if (isActive) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (tab.isPreview) {
                LavaText(
                    text = "Preview",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }

        // Pin Button
        LavaIconButton(
            onClick = onTogglePin,
            modifier = Modifier.size(28.dp),
        ) {
            PinIcon(
                tint = if (tab.isPinned) colors.accentPrimary else colors.textMuted,
                size = 16.dp,
            )
        }

        // Close Button
        LavaIconButton(
            onClick = onClose,
            modifier = Modifier.size(28.dp),
        ) {
            CloseIcon(tint = colors.textSecondary, size = 14.dp)
        }
    }
}
