package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

public expect val isCameraQrScanningSupported: Boolean

/**
 * Provides whether live camera QR scanning is available in the current composition subtree.
 * Defaults to [isCameraQrScanningSupported] and may be overridden in UI tests.
 */
public val LocalCameraQrScanningSupported: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf {
        isCameraQrScanningSupported
    }

@Composable
public expect fun LavaQrScanner(
    modifier: Modifier = Modifier,
    filter: (String) -> Boolean = { true },
    onScanSuccess: (String) -> Unit,
    onScanError: ((Throwable) -> Unit)? = null,
    onFallbackToManual: (() -> Unit)? = null,
)

@Composable
internal fun QrScannerPermissionDeniedCard(
    onOpenSettings: () -> Unit,
    onFallbackToManual: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .padding(spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LavaIcon(
            imageVector = LavaIcons.camera,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(spacing.sm))
        LavaText(
            text = "Camera Permission Required",
            style =
                typography.titleSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text =
                "Camera access is needed to scan QR codes. " +
                    "Please allow camera access in Settings or enter the code manually.",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.md))
        PermissionDeniedActionButtons(
            onOpenSettings = onOpenSettings,
            onFallbackToManual = onFallbackToManual,
        )
    }
}

@Composable
private fun PermissionDeniedActionButtons(
    onOpenSettings: () -> Unit,
    onFallbackToManual: (() -> Unit)?,
) {
    val spacing = LavaTheme.spacing
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaButton(onClick = onOpenSettings) {
            LavaIcon(
                imageVector = LavaIcons.settings,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(spacing.xs))
            LavaText("Open Settings")
        }
        if (onFallbackToManual != null) {
            LavaOutlinedButton(onClick = onFallbackToManual) {
                LavaText("Paste Link")
            }
        }
    }
}

@Composable
internal fun QrScannerUnsupportedCard(
    onFallbackToManual: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .padding(spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LavaIcon(
            imageVector = LavaIcons.camera,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(spacing.sm))
        LavaText(
            text = "Camera Scanning Unavailable",
            style =
                typography.titleSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text =
                "Live camera scanning is not supported on this device. " +
                    "Please paste the pairing QR code link or enter the code manually.",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        if (onFallbackToManual != null) {
            Spacer(modifier = Modifier.height(spacing.md))
            LavaButton(onClick = onFallbackToManual) {
                LavaText("Paste Link")
            }
        }
    }
}

@Composable
internal fun QrScannerControlBar(
    statusText: String,
    isTorchSupported: Boolean,
    isTorchEnabled: Boolean,
    onToggleTorch: () -> Unit,
    onScanAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LavaText(
            text = statusText,
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.sm))
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isTorchSupported) {
                LavaIconButton(
                    onClick = onToggleTorch,
                    modifier = Modifier.semantics { contentDescription = "Toggle Torch" },
                ) {
                    LavaIcon(
                        imageVector = LavaIcons.torch,
                        contentDescription = "Toggle Torch",
                        tint = if (isTorchEnabled) colors.accentPrimary else colors.textPrimary,
                    )
                }
            }
            LavaOutlinedButton(onClick = onScanAgain) {
                LavaIcon(
                    imageVector = LavaIcons.refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(spacing.xs))
                LavaText("Scan Again")
            }
        }
    }
}

@Composable
internal fun QrScannerViewfinderOverlay(
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        drawQrScannerCornerGuides()
    }
}

private fun DrawScope.drawQrScannerCornerGuides() {
    val w = size.width
    val h = size.height
    val inset = 16.dp.toPx()
    val cornerLen = 20.dp.toPx()
    val stroke = 3.dp.toPx()
    val guideColor = Color.White.copy(alpha = 0.85f)

    drawLine(guideColor, Offset(inset, inset), Offset(inset + cornerLen, inset), stroke)
    drawLine(guideColor, Offset(inset, inset), Offset(inset, inset + cornerLen), stroke)
    drawLine(guideColor, Offset(w - inset, inset), Offset(w - inset - cornerLen, inset), stroke)
    drawLine(guideColor, Offset(w - inset, inset), Offset(w - inset, inset + cornerLen), stroke)
    drawLine(guideColor, Offset(inset, h - inset), Offset(inset + cornerLen, h - inset), stroke)
    drawLine(guideColor, Offset(inset, h - inset), Offset(inset, h - inset - cornerLen), stroke)
    drawLine(
        guideColor,
        Offset(w - inset, h - inset),
        Offset(w - inset - cornerLen, h - inset),
        stroke,
    )
    drawLine(
        guideColor,
        Offset(w - inset, h - inset),
        Offset(w - inset, h - inset - cornerLen),
        stroke,
    )
}
