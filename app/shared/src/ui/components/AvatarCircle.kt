package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * A circular avatar displaying an initial letter or abbreviation with customizable colors.
 */
@Composable
public fun AvatarCircle(
    text: String,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    textColor: Color = LavaTheme.colors.textSecondary,
    backgroundColor: Color = LavaTheme.colors.surfaceContainer,
    style: TextStyle = LavaTheme.typography.labelSmall,
    fontWeight: FontWeight = FontWeight.Bold,
) {
    val initial = if (text.length > 2) text.take(1).uppercase() else text.uppercase()

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = style,
            fontWeight = fontWeight,
            color = textColor,
        )
    }
}
