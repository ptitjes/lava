package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiState
import io.github.ptitjes.lava.core.editor.SlashMenuItem
import io.github.ptitjes.lava.core.editor.SlashMenuState
import io.github.ptitjes.lava.theme.LavaTheme

/**
 * Fuzzy-searchable floating command palette for block insertion, conversion, and Linked Data tagging.
 */
@Composable
public fun SlashCommandMenuView(
    menuState: SlashMenuState,
    eventSink: (DocumentEditorUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = modifier
            .width(320.dp)
            .shadow(elevation = 8.dp, shape = RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            // Header / Query info
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(horizontal = spacing.md, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (menuState.query.isEmpty()) "Insert or convert block..." else "/${menuState.query}",
                    style = typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = if (menuState.query.isEmpty()) colors.textMuted else colors.accentPrimary,
                )
            }

            if (menuState.items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(spacing.lg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No matching commands",
                        style = typography.bodyMedium,
                        color = colors.textMuted,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                ) {
                    itemsIndexed(
                        items = menuState.items,
                        key = { _, item -> item.id },
                    ) { index, item ->
                        val isSelected = index == menuState.selectedIndex
                        SlashCommandRow(
                            item = item,
                            isSelected = isSelected,
                            onClick = {
                                eventSink(DocumentEditorUiEvent.SelectSlashItem(item))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SlashCommandRow(
    item: SlashMenuItem,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.accentSelected else colors.surfaceElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Icon / Glyph badge
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (isSelected) colors.accentPrimary.copy(alpha = 0.2f) else colors.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.icon,
                style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (isSelected) colors.accentPrimary else colors.textSecondary,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = spacing.md)
        ) {
            Text(
                text = item.title,
                style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
            Text(
                text = item.description,
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }
    }
}
