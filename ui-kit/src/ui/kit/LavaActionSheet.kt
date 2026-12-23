package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun LavaActionSheet(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    content: LavaMenuScope.() -> Unit,
) {
    val capabilities = LocalLavaUiCapabilities.current
    if (!capabilities.isTouchPlatform) {
        DesktopActionSheetDropdown(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            title = title,
            subtitle = subtitle,
            content = content,
        )
    } else if (expanded) {
        val entries = collectMenuEntries(content)
        TouchActionSheetModal(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            title = title,
            subtitle = subtitle,
            entries = entries,
        )
    }
}

@Composable
private fun DesktopActionSheetDropdown(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    title: String?,
    subtitle: String?,
    content: LavaMenuScope.() -> Unit,
) {
    LavaDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        if (title != null || subtitle != null) {
            item(enabled = false, onClick = {}) {
                Column {
                    if (title != null) {
                        LavaText(
                            text = title,
                            style = LavaTheme.typography.titleSmall,
                            color = LavaTheme.colors.textPrimary,
                        )
                    }
                    if (subtitle != null) {
                        LavaText(
                            text = subtitle,
                            style = LavaTheme.typography.bodySmall,
                            color = LavaTheme.colors.textMuted,
                        )
                    }
                }
            }
            separator()
        }
        content()
    }
}

private fun collectMenuEntries(content: LavaMenuScope.() -> Unit): List<MaterialMenuEntry> =
    buildList {
        val scope =
            object : LavaMenuScope {
                override fun item(
                    modifier: Modifier,
                    enabled: Boolean,
                    destructive: Boolean,
                    onClick: () -> Unit,
                    content: @Composable () -> Unit,
                ) {
                    add(MaterialMenuEntry.Item(modifier, enabled, destructive, onClick, content))
                }

                override fun selectableItem(
                    selected: Boolean,
                    modifier: Modifier,
                    enabled: Boolean,
                    onClick: () -> Unit,
                    content: @Composable () -> Unit,
                ) {
                    add(
                        MaterialMenuEntry.SelectableItem(
                            selected,
                            modifier,
                            enabled,
                            onClick,
                            content,
                        ),
                    )
                }

                override fun separator() {
                    add(MaterialMenuEntry.Separator)
                }
            }
        scope.content()
    }

private fun groupMenuEntries(entries: List<MaterialMenuEntry>): List<List<MaterialMenuEntry>> =
    buildList {
        var current = mutableListOf<MaterialMenuEntry>()
        for (entry in entries) {
            if (entry is MaterialMenuEntry.Separator) {
                if (current.isNotEmpty()) {
                    add(current)
                    current = mutableListOf()
                }
            } else {
                current.add(entry)
            }
        }
        if (current.isNotEmpty()) {
            add(current)
        }
    }

@Composable
private fun TouchActionSheetModal(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    title: String?,
    subtitle: String?,
    entries: List<MaterialMenuEntry>,
) {
    val spacing = LavaTheme.spacing
    val groups = groupMenuEntries(entries)

    LavaModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        LavaBottomSheetContent {
            if (groups.isEmpty()) {
                LavaBottomSheetHeader(title = title, subtitle = subtitle)
            } else {
                groups.forEachIndexed { groupIndex, groupEntries ->
                    if (groupIndex == 0 && (title != null || subtitle != null)) {
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                            LavaBottomSheetHeader(title = title, subtitle = subtitle)
                            ActionSheetGroupCard(entries = groupEntries)
                        }
                    } else {
                        ActionSheetGroupCard(entries = groupEntries)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionSheetGroupCard(entries: List<MaterialMenuEntry>) {
    LavaBottomSheetGroupCard {
        entries.forEachIndexed { index, entry ->
            ActionSheetEntryRow(entry = entry)
            if (index < entries.lastIndex) {
                LavaBottomSheetDivider()
            }
        }
    }
}

@Composable
private fun ActionSheetEntryRow(entry: MaterialMenuEntry) {
    when (entry) {
        is MaterialMenuEntry.Item -> ActionSheetItemRow(entry)
        is MaterialMenuEntry.SelectableItem -> ActionSheetSelectableItemRow(entry)
        MaterialMenuEntry.Separator -> Unit
    }
}

@Composable
private fun ActionSheetItemRow(entry: MaterialMenuEntry.Item) {
    val colors = LavaTheme.colors
    val itemColor =
        when {
            !entry.enabled -> colors.textMuted.copy(alpha = 0.5f)
            entry.destructive -> colors.error
            else -> colors.textPrimary
        }
    ActionSheetRowSurface(
        modifier = entry.modifier,
        enabled = entry.enabled,
        containerColor = Color.Transparent,
        contentColor = itemColor,
        onClick = entry.onClick,
        content = entry.content,
    )
}

@Composable
private fun ActionSheetSelectableItemRow(entry: MaterialMenuEntry.SelectableItem) {
    val colors = LavaTheme.colors
    val containerColor =
        if (entry.selected && entry.enabled) colors.accentPrimary.copy(alpha = 0.08f)
        else Color.Transparent
    val itemColor =
        when {
            !entry.enabled -> colors.textMuted.copy(alpha = 0.5f)
            entry.selected -> colors.accentPrimary
            else -> colors.textPrimary
        }
    ActionSheetRowSurface(
        modifier = entry.modifier,
        enabled = entry.enabled,
        containerColor = containerColor,
        contentColor = itemColor,
        onClick = entry.onClick,
        content = entry.content,
    )
}

@Composable
private fun ActionSheetRowSurface(
    modifier: Modifier,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    Surface(
        onClick = onClick,
        modifier =
            Modifier.fillMaxWidth()
                .defaultMinSize(minHeight = LavaBottomSheetDefaults.RowMinHeight)
                .then(modifier),
        enabled = enabled,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .defaultMinSize(minHeight = LavaBottomSheetDefaults.RowMinHeight)
                    .padding(horizontal = spacing.xl, vertical = spacing.md),
            contentAlignment = Alignment.CenterStart,
        ) {
            CompositionLocalProvider(LocalTextStyle provides typography.bodyLarge) {
                content()
            }
        }
    }
}
