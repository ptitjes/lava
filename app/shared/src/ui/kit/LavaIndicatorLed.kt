package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun LavaIndicatorLed(
    color: Color,
    modifier: Modifier = Modifier.Companion,
) {
    Box(
        modifier = modifier.size(7.dp).clip(CircleShape).background(color),
    )
}
