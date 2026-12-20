package io.github.ptitjes.lava.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

@Composable
public actual fun LavaBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) {
    BackHandler(enabled = enabled, onBack = onBack)
}
