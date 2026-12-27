package io.github.ptitjes.lava.ui.editor.popover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.syntax.CodeSyntaxHighlighter
import io.github.ptitjes.lava.core.editor.syntax.SyntaxLanguageDescriptor
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.editor.layout.OverlayPreferredPlacement
import io.github.ptitjes.lava.ui.editor.layout.toIntRect
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.screens.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Header bar rendered at the top of a `BlockKind.CodeBlock(language)` container.
 *
 * - In [EditorMode.Edit]: displays a clickable language selector chip (`Kotlin ▾` or `Plain Text
 *   ▾`) that opens [CodeLanguagePickerPopover], plus a **Copy Code** button.
 * - In [EditorMode.View]: displays a static read-only language label alongside an interactive
 *   **Copy Code** button.
 */
@Composable
internal fun CodeBlockHeaderBar(
    blockId: BlockId,
    language: String,
    mode: EditorMode,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onOpenLanguagePicker: () -> Unit,
    onCopyCode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val displayLabel = CodeSyntaxHighlighter.displayNameFor(language)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp)
                .testTag("code_block_header_${blockId.id}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mode == EditorMode.Edit) {
            CodeLanguageBadge(
                blockId = blockId,
                displayLabel = displayLabel,
                layoutRegistry = layoutRegistry,
                onOpenLanguagePicker = onOpenLanguagePicker,
            )
        } else {
            LavaText(
                text = displayLabel,
                style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textSecondary,
                modifier = Modifier.testTag("code_language_static_${blockId.id}"),
            )
        }

        EditorToolbarButton(
            label = "Copy",
            tooltip = "Copy Code",
            testTag = "code_copy_button_${blockId.id}",
            onClick = onCopyCode,
        )
    }
}

@Composable
private fun CodeLanguageBadge(
    blockId: BlockId,
    displayLabel: String,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onOpenLanguagePicker: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                .clickable(onClick = onOpenLanguagePicker)
                .padding(horizontal = spacing.xs + 2.dp, vertical = 1.dp)
                .onGloballyPositioned { coords ->
                    layoutRegistry.updateCodeLanguageBadgeCoordinates(blockId, coords)
                }
                .testTag("code_language_badge_${blockId.id}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            LavaText(
                text = displayLabel,
                style =
                    typography.labelSmall.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                    ),
                color = colors.accentPrimary,
            )
            ChevronDownIcon(
                tint = colors.accentPrimary,
                size = 12.dp,
            )
        }
    }
}

/**
 * Searchable language picker popover anchored via [EditorOverlayPositionProvider]
 * (`OverlayPreferredPlacement.BelowStart`) to the code block's language badge.
 */
@Composable
internal fun CodeLanguagePickerPopover(
    blockId: BlockId,
    currentLanguage: String,
    initialQuery: String = "",
    anchorRectInWindow: Rect?,
    viewportBoundsInWindow: Rect?,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current

    val queryState = remember(blockId, initialQuery) { TextFieldState(initialQuery) }
    val query = queryState.text.toString()
    var selectedIdx by remember(blockId, query) { mutableIntStateOf(0) }

    val filteredLanguages: List<SyntaxLanguageDescriptor> =
        remember(query) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) {
                CodeSyntaxHighlighter.supportedLanguages
            } else {
                CodeSyntaxHighlighter.supportedLanguages.filter { desc ->
                    desc.id.lowercase().contains(q) ||
                        desc.displayName.lowercase().contains(q) ||
                        desc.aliases.any { it.lowercase().contains(q) }
                }
            }
        }

    val totalOptions = filteredLanguages.size + 1 // +1 for "Plain Text"

    val content: @Composable () -> Unit = {
        Column(
            modifier =
                modifier
                    .width(240.dp)
                    .shadow(8.dp, RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(spacing.sm)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionDown -> {
                                    selectedIdx =
                                        (selectedIdx + 1).mod(totalOptions.coerceAtLeast(1))
                                    true
                                }
                                Key.DirectionUp -> {
                                    selectedIdx =
                                        (selectedIdx - 1).mod(totalOptions.coerceAtLeast(1))
                                    true
                                }
                                Key.Enter,
                                Key.NumPadEnter -> {
                                    val chosen =
                                        when {
                                            selectedIdx in filteredLanguages.indices ->
                                                filteredLanguages[selectedIdx].id
                                            query.isNotBlank() ->
                                                CodeSyntaxHighlighter.normalizeLanguageTag(query)
                                            else -> ""
                                        }
                                    onSelectLanguage(chosen)
                                    true
                                }
                                Key.Escape -> {
                                    onDismiss()
                                    true
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("code_language_picker_popover"),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            LavaTextField(
                state = queryState,
                modifier = Modifier.fillMaxWidth().testTag("code_language_search_input"),
                singleLine = true,
            )

            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for ((idx, desc) in filteredLanguages.withIndex()) {
                    val isSelected =
                        idx == selectedIdx || desc.id.equals(currentLanguage, ignoreCase = true)
                    Row(
                        modifier =
                            Modifier.testTag("code_lang_option_${desc.id}")
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    if (isSelected) colors.accentSelected
                                    else colors.surfaceElevated,
                                )
                                .clickable { onSelectLanguage(desc.id) }
                                .padding(horizontal = spacing.sm, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LavaText(
                            text = desc.displayName,
                            style = typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                        LavaText(
                            text = desc.id,
                            style = typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                }

                // Plain text option
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (currentLanguage.isEmpty()) colors.accentSelected
                                else colors.surfaceElevated,
                            )
                            .clickable { onSelectLanguage("") }
                            .padding(horizontal = spacing.sm, vertical = 4.dp)
                            .testTag("code_lang_option_plain"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LavaText(
                        text = "Plain Text",
                        style = typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }

                // Custom language tag option when query does not match a built-in id
                val trimmedQuery = query.trim()
                if (
                    trimmedQuery.isNotEmpty() &&
                        CodeSyntaxHighlighter.resolveLanguage(trimmedQuery) == null
                ) {
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { onSelectLanguage(trimmedQuery) }
                                .padding(horizontal = spacing.sm, vertical = 4.dp)
                                .testTag("code_lang_option_custom"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LavaText(
                            text = "Use custom tag \"$trimmedQuery\"",
                            style = typography.bodySmall,
                            color = colors.accentPrimary,
                        )
                    }
                }
            }
        }
    }

    if (anchorRectInWindow != null && viewportBoundsInWindow != null) {
        val gapPx = with(density) { 4.dp.roundToPx() }
        val marginPx = with(density) { 8.dp.roundToPx() }
        val provider =
            EditorOverlayPositionProvider(
                anchorRectInWindow = anchorRectInWindow.toIntRect(),
                viewportBoundsInWindow = viewportBoundsInWindow.toIntRect(),
                preferredPlacement = OverlayPreferredPlacement.BelowStart,
                verticalGapPx = gapPx,
                horizontalMarginPx = marginPx,
            )
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = false),
        ) {
            content()
        }
    } else {
        content()
    }
}
