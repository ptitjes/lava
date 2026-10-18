package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiState
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.EditorBlock
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.theme.LavaTheme

/**
 * Virtualized block-segmented rich-text editor rendering document blocks in a [LazyColumn].
 *
 * Each block composable is rendered independently with stable keys, ensuring incremental
 * layout invalidation and steady 60fps scrolling and editing performance.
 */
@Composable
public fun DocumentEditorView(
    state: DocumentEditorUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val listState = rememberLazyListState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = spacing.xl, vertical = spacing.lg),
        ) {
            // Optional Document Title Header
            item(key = "header-title") {
                if (state.title.isNotEmpty()) {
                    Text(
                        text = state.title,
                        style = typography.titleLarge,
                        color = colors.textPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = spacing.md),
                    )
                }
            }

            // Virtualized Blocks
            items(
                items = state.blocks,
                key = { block -> block.id },
            ) { block ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = spacing.xs)
                ) {
                    RenderBlock(
                        block = block,
                        state = state,
                    )
                }
            }

            // Bottom Spacing
            item(key = "footer-spacing") {
                Box(modifier = Modifier.height(spacing.xxl))
            }
        }

        // Collaborator Carets Bar Overlay
        if (state.remoteCarets.isNotEmpty()) {
            RemoteCollaboratorsOverlay(
                carets = state.remoteCarets,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(spacing.md),
            )
        }
    }
}

@Composable
private fun RenderBlock(
    block: EditorBlock,
    state: DocumentEditorUiState,
) {
    when (val type = block.type) {
        is BlockType.Paragraph -> {
            ParagraphBlockView(block = block)
        }
        is BlockType.Heading -> {
            HeadingBlockView(block = block, level = type.level)
        }
        is BlockType.ListItem -> {
            ListItemBlockView(
                block = block,
                itemType = type.itemType,
                checked = type.checked,
                eventSink = state.eventSink,
            )
        }
        is BlockType.CodeBlock -> {
            CodeBlockView(block = block, language = type.language)
        }
        is BlockType.Blockquote -> {
            BlockquoteBlockView(block = block)
        }
        is BlockType.Callout -> {
            CalloutBlockView(block = block, flavor = type.flavor)
        }
        is BlockType.Table -> {
            TableBlockView(table = type)
        }
    }
}

@Composable
private fun RemoteCollaboratorsOverlay(
    carets: List<PresenceCaret>,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val collaboratorColors = listOf(
        colors.accentPrimary,
        colors.syncConnected,
        colors.warning,
        colors.error,
        Color(0xFF9C27B0),
        Color(0xFF00BCD4),
    )

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceContainer.copy(alpha = 0.9f))
            .padding(horizontal = spacing.sm, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((idx, caret) in carets.withIndex()) {
            val color = collaboratorColors[caret.colorIndex % collaboratorColors.size]
            val initial = caret.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "U"

            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .size(20.dp)
                    .background(color, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initial,
                    style = typography.labelSmall.copy(color = colors.textOnAccent),
                )
            }
        }
    }
}
