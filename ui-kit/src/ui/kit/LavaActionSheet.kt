package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TouchActionSheetModal(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    title: String?,
    subtitle: String?,
    entries: List<MaterialMenuEntry>,
) {
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        containerColor = LavaTheme.colors.surfaceElevated,
        contentColor = LavaTheme.colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = 480.dp)
                    .align(Alignment.CenterHorizontally)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(bottom = LavaTheme.spacing.md),
        ) {
            ActionSheetHeader(title = title, subtitle = subtitle)
            entries.forEach { entry ->
                ActionSheetEntryRow(entry = entry)
            }
        }
    }
}

@Composable
private fun ActionSheetHeader(
    title: String?,
    subtitle: String?,
) {
    if (title == null && subtitle == null) return
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    horizontal = LavaTheme.spacing.lg,
                    vertical = LavaTheme.spacing.sm,
                ),
    ) {
        if (title != null) {
            LavaText(
                text = title,
                style = LavaTheme.typography.titleMedium,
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
    HorizontalDivider(
        color = LavaTheme.colors.borderSubtle,
        modifier = Modifier.padding(vertical = LavaTheme.spacing.xs),
    )
}

@Composable
private fun ActionSheetEntryRow(entry: MaterialMenuEntry) {
    when (entry) {
        is MaterialMenuEntry.Item -> ActionSheetItemRow(entry)
        is MaterialMenuEntry.SelectableItem -> ActionSheetSelectableItemRow(entry)
        MaterialMenuEntry.Separator ->
            HorizontalDivider(
                color = LavaTheme.colors.borderSubtle,
                modifier = Modifier.padding(vertical = LavaTheme.spacing.xs),
            )
    }
}

@Composable
private fun ActionSheetItemRow(entry: MaterialMenuEntry.Item) {
    val itemColor = if (entry.destructive) LavaTheme.colors.error else LavaTheme.colors.textPrimary
    Surface(
        onClick = entry.onClick,
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).then(entry.modifier),
        enabled = entry.enabled,
        color = Color.Transparent,
        contentColor = itemColor,
    ) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = LavaTheme.spacing.lg,
                        vertical = LavaTheme.spacing.sm,
                    ),
            contentAlignment = Alignment.CenterStart,
        ) {
            entry.content()
        }
    }
}

@Composable
private fun ActionSheetSelectableItemRow(entry: MaterialMenuEntry.SelectableItem) {
    val containerColor =
        if (entry.selected) LavaTheme.colors.surfaceContainer else Color.Transparent
    val itemColor =
        if (entry.selected) LavaTheme.colors.accentPrimary else LavaTheme.colors.textPrimary
    Surface(
        onClick = entry.onClick,
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).then(entry.modifier),
        enabled = entry.enabled,
        color = containerColor,
        contentColor = itemColor,
    ) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = LavaTheme.spacing.lg,
                        vertical = LavaTheme.spacing.sm,
                    ),
            contentAlignment = Alignment.CenterStart,
        ) {
            entry.content()
        }
    }
}
