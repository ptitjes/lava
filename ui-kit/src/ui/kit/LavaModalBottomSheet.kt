package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** Modal bottom sheet styled with Lava theme tokens and grouped-card backdrop contrast. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun LavaModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = LavaBottomSheetDefaults.containerColor,
    dragHandle: @Composable (() -> Unit)? = { LavaBottomSheetDragHandle() },
    skipPartiallyExpanded: Boolean = true,
    sheetGesturesEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val enabledValues =
        if (skipPartiallyExpanded) {
            setOf(SheetValue.Hidden, SheetValue.Expanded)
        } else {
            setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
        }
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = enabledValues,
        )
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        containerColor = containerColor,
        contentColor = LavaTheme.colors.textPrimary,
        dragHandle = dragHandle,
    ) {
        DisableDialogNavigationBarContrast()
        content()
    }
}

@Composable internal expect fun DisableDialogNavigationBarContrast()

/** Slim centered pill drag handle shared across Lava modal bottom sheets. */
@Composable
public fun LavaBottomSheetDragHandle(modifier: Modifier = Modifier) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    Box(
        modifier = modifier.fillMaxWidth().padding(top = spacing.lg, bottom = spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier.size(
                        width = LavaBottomSheetDefaults.DragHandleWidth,
                        height = LavaBottomSheetDefaults.DragHandleHeight,
                    )
                    .clip(CircleShape)
                    .background(colors.borderStrong.copy(alpha = 0.6f)),
        )
    }
}

/** Standard padded, width-constrained body container for [LavaModalBottomSheet] content. */
@Composable
public fun ColumnScope.LavaBottomSheetContent(
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(LavaTheme.spacing.lg),
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LavaTheme.spacing
    val baseModifier =
        modifier
            .fillMaxWidth()
            .widthIn(max = LavaBottomSheetDefaults.MaxWidth)
            .align(Alignment.CenterHorizontally)
            .navigationBarsPadding()
    val scrollModifier =
        if (scrollable) baseModifier.verticalScroll(rememberScrollState()) else baseModifier
    Column(
        modifier = scrollModifier.padding(horizontal = spacing.xl).padding(bottom = spacing.xl),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/** Understated header label placed above the first card inside a [LavaModalBottomSheet]. */
@Composable
public fun LavaBottomSheetHeader(
    title: String?,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    if (title == null && subtitle == null) return
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        if (title != null) {
            LavaText(
                text = title,
                style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (subtitle != null) {
            LavaText(
                text = subtitle,
                style = typography.bodySmall,
                color = colors.textMuted,
            )
        }
    }
}

/** Rounded elevated card container used to group related rows inside a [LavaModalBottomSheet]. */
@Composable
public fun LavaBottomSheetGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(LavaBottomSheetDefaults.CardCornerRadius)
    Column(
        modifier =
            modifier.fillMaxWidth().clip(shape).background(LavaBottomSheetDefaults.cardColor),
        content = content,
    )
}

/** Subtle hairline divider separating rows inside a [LavaBottomSheetGroupCard]. */
@Composable
public fun LavaBottomSheetDivider(modifier: Modifier = Modifier) {
    LavaHorizontalDivider(
        modifier = modifier,
        color = LavaBottomSheetDefaults.dividerColor,
        thickness = LavaBottomSheetDefaults.DividerThickness,
    )
}

/** Full-width icon + label action row matching the document context menu sheet. */
@Composable
public fun LavaBottomSheetActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    destructive: Boolean = false,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val iconTint =
        when {
            !enabled -> colors.textMuted.copy(alpha = 0.45f)
            destructive -> colors.error
            highlighted -> colors.accentPrimary
            else -> colors.textSecondary
        }
    val textColor =
        when {
            !enabled -> colors.textMuted.copy(alpha = 0.5f)
            destructive -> colors.error
            highlighted -> colors.accentPrimary
            else -> colors.textPrimary
        }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = LavaBottomSheetDefaults.RowMinHeight)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = spacing.xl, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        LavaIcon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(LavaBottomSheetDefaults.IconSize),
        )
        LavaText(
            text = label,
            style = typography.bodyLarge,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
