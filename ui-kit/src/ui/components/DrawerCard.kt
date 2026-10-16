package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * A generic bottom-sheet drawer card container with a dismissible scrim overlay, keyboard escape
 * dismiss handling, and elevated surface background.
 */
@Composable
public fun DrawerCard(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    heightFraction: Float = 0.72f,
    cornerRadius: Dp = 16.dp,
    scrimColor: Color = Color.Black.copy(alpha = 0.45f),
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    // Scrim overlay dismissible on background click or Escape
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(scrimColor)
                .clickable(onClick = onDismissRequest)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismissRequest()
                        true
                    } else false
                },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier =
                modifier
                    .fillMaxWidth()
                    .fillMaxHeight(heightFraction)
                    .clip(RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius))
                    .background(colors.surfaceElevated)
                    .clickable(enabled = false) {} // Prevent click-through to scrim
                    .padding(spacing.lg),
        ) {
            content()
        }
    }
}
