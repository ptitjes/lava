package io.github.ptitjes.lava.ui.screens.editor.popover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.ptitjes.lava.core.editor.model.EditorSlashCommandItem
import io.github.ptitjes.lava.core.editor.model.LinkPopoverState
import io.github.ptitjes.lava.core.editor.model.SlashCommandState
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.screens.editor.layout.OverlayPreferredPlacement
import io.github.ptitjes.lava.ui.screens.editor.layout.toIntRect
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Caret-anchored `/` slash command palette popup positioned via [EditorOverlayPositionProvider]
 * (`OverlayPreferredPlacement.BelowStart`).
 */
@Composable
public fun SlashCommandPopup(
    state: SlashCommandState,
    anchorRectInWindow: Rect?,
    viewportBoundsInWindow: Rect?,
    onSelectItem: (EditorSlashCommandItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current

    val content: @Composable () -> Unit = {
        Column(
            modifier =
                modifier
                    .width(260.dp)
                    .heightIn(max = 280.dp)
                    .shadow(elevation = 8.dp, shape = RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(vertical = spacing.xs)
                    .verticalScroll(rememberScrollState())
                    .testTag("slash_command_menu"),
        ) {
            LavaText(
                text =
                    if (state.query.isEmpty()) "Blocks & Commands" else "Filter: /${state.query}",
                style =
                    typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = spacing.md, vertical = 2.dp),
            )

            if (state.items.isEmpty()) {
                LavaText(
                    text = "No matching commands",
                    style = typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.sm),
                )
            }

            for ((idx, item) in state.items.withIndex()) {
                val isSelected = idx == state.selectedIndex
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .background(
                                if (isSelected) colors.accentSelected else colors.surfaceElevated,
                            )
                            .clickable { onSelectItem(item) }
                            .padding(horizontal = spacing.md, vertical = spacing.xs)
                            .testTag("slash_item_${item.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Box(
                        modifier =
                            Modifier.size(26.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        LavaText(
                            text = item.icon,
                            style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.accentPrimary,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        LavaText(
                            text = item.title,
                            style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                        )
                        LavaText(
                            text = item.description,
                            style = typography.bodySmall,
                            color = colors.textMuted,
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

/**
 * Link editor / viewer popover anchored via [EditorOverlayPositionProvider]
 * (`OverlayPreferredPlacement.BelowCenter`).
 */
@Composable
public fun LinkEditorPopover(
    state: LinkPopoverState,
    anchorRectInWindow: Rect?,
    viewportBoundsInWindow: Rect?,
    onApply: (url: String, title: String, carrierText: String) -> Unit,
    onRemove: () -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current

    val urlState = remember(state) { TextFieldState(state.url) }
    val url = urlState.text.toString()
    var title by remember(state) { mutableStateOf(state.title) }
    val carrierState = remember(state) { TextFieldState(state.carrierText) }
    val carrier = carrierState.text.toString()

    val content: @Composable () -> Unit = {
        Column(
            modifier =
                modifier
                    .width(300.dp)
                    .shadow(elevation = 8.dp, shape = RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(spacing.md)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Enter,
                                Key.NumPadEnter -> {
                                    onApply(url, title, carrier)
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
                    .testTag("link_editor_popover"),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            LavaText(
                text = if (state.spanId != null) "Edit Link" else "Insert Link",
                style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )

            if (state.range.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    LavaText(
                        text = "Label",
                        style = typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    BasicTextField(
                        state = carrierState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = typography.bodyMedium.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accentPrimary),
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                                .padding(horizontal = spacing.sm, vertical = spacing.xs)
                                .testTag("link_carrier_input"),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                LavaText(
                    text = "URL / IRI",
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
                BasicTextField(
                    state = urlState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    modifier =
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                            .padding(horizontal = spacing.sm, vertical = spacing.xs)
                            .testTag("link_url_input"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.spanId != null || state.url.isNotEmpty()) {
                    EditorToolbarButton(
                        label = "Unlink",
                        tooltip = "Remove Link",
                        testTag = "link_remove_button",
                        onClick = onRemove,
                    )
                }
                if (url.isNotBlank() && onOpenUrl != null) {
                    EditorToolbarButton(
                        label = "Open",
                        tooltip = "Open Link URL",
                        testTag = "link_open_button",
                        onClick = { onOpenUrl(url.trim()) },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                EditorToolbarButton(
                    label = "Cancel",
                    tooltip = "Cancel",
                    testTag = "link_cancel_button",
                    onClick = onDismiss,
                )
                EditorToolbarButton(
                    label = "Apply",
                    tooltip = "Apply Link",
                    isActive = true,
                    testTag = "link_apply_button",
                    onClick = { onApply(url, title, carrier) },
                )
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
                preferredPlacement = OverlayPreferredPlacement.BelowCenter,
                verticalGapPx = gapPx,
                horizontalMarginPx = marginPx,
            )
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true),
        ) {
            content()
        }
    } else {
        content()
    }
}
