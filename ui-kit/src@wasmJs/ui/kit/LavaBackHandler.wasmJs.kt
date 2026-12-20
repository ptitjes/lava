package io.github.ptitjes.lava.ui.kit

import androidx.compose.runtime.Composable

@Composable
public actual fun LavaBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) {
    // Safe no-op on WasmJs
}
