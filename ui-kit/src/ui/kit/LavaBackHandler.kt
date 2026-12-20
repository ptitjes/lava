package io.github.ptitjes.lava.ui.kit

import androidx.compose.runtime.Composable

@Composable
public expect fun LavaBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit,
)
