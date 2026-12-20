package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

public actual val isCameraQrScanningSupported: Boolean = false

@Composable
public actual fun LavaQrScanner(
    modifier: Modifier,
    filter: (String) -> Boolean,
    onScanSuccess: (String) -> Unit,
    onScanError: ((Throwable) -> Unit)?,
    onFallbackToManual: (() -> Unit)?,
) {
    QrScannerUnsupportedCard(
        onFallbackToManual = onFallbackToManual,
        modifier = modifier,
    )
}
