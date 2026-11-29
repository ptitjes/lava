package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** A compact badge/pill indicating status or mode with customizable colors and typography. */
@Composable
public fun StatusBadge(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = LavaTheme.colors.textPrimary,
    backgroundColor: Color = LavaTheme.colors.surfaceContainer,
    style: TextStyle = LavaTheme.typography.labelSmall,
    fontWeight: FontWeight = FontWeight.Medium,
    fontFamily: FontFamily? = null,
    cornerRadius: Dp = 6.dp,
    horizontalPadding: Dp = 8.dp,
    verticalPadding: Dp = 3.dp,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(cornerRadius))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .background(backgroundColor)
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
    ) {
        LavaText(
            text = text,
            style =
                style.copy(
                    fontWeight = fontWeight,
                    fontFamily = fontFamily ?: style.fontFamily,
                ),
            color = textColor,
        )
    }
}
