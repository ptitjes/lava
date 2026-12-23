package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription as semanticsContentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.qrose.QrCodePainter
import io.github.alexzhirkevich.qrose.options.QrBallShape
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrColors
import io.github.alexzhirkevich.qrose.options.QrErrorCorrectionLevel
import io.github.alexzhirkevich.qrose.options.QrFrameShape
import io.github.alexzhirkevich.qrose.options.QrLogo
import io.github.alexzhirkevich.qrose.options.QrLogoPadding
import io.github.alexzhirkevich.qrose.options.QrLogoShape
import io.github.alexzhirkevich.qrose.options.QrOptions
import io.github.alexzhirkevich.qrose.options.QrPixelShape
import io.github.alexzhirkevich.qrose.options.QrShapes
import io.github.alexzhirkevich.qrose.options.circle
import io.github.alexzhirkevich.qrose.options.roundCorners
import io.github.alexzhirkevich.qrose.options.solid
import io.github.ptitjes.lava.ui.icons.LavaLogoImageVector
import io.github.ptitjes.lava.ui.kit.LavaProgressIndicator
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
public fun LavaQrCode(
    data: String,
    modifier: Modifier = Modifier,
    errorCorrection: LavaQrErrorCorrection = LavaQrErrorCorrection.High,
    showLogo: Boolean = true,
    contentDescription: String? = null,
) {
    val colors = LavaTheme.colors

    val qrErrorCorrection =
        when (errorCorrection) {
            LavaQrErrorCorrection.Low -> QrErrorCorrectionLevel.Low
            LavaQrErrorCorrection.Medium -> QrErrorCorrectionLevel.Medium
            LavaQrErrorCorrection.Quartile -> QrErrorCorrectionLevel.MediumHigh
            LavaQrErrorCorrection.High -> QrErrorCorrectionLevel.High
        }

    val logoPainter = if (showLogo) rememberVectorPainter(LavaLogoImageVector) else null
    val qrOptions = rememberLavaQrOptions(qrErrorCorrection, colors.accentPrimary, logoPainter)

    val painter by
        produceState<QrCodePainter?>(initialValue = null, data, qrOptions) {
            if (value?.data != data) value = null
            value =
                withContext(Dispatchers.Default) {
                    QrCodePainter(data = data, options = qrOptions)
                }
        }

    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(Color.White)
                .border(1.dp, colors.borderDefault, shape)
                .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val currentPainter = painter
        if (currentPainter != null) {
            Image(
                painter = currentPainter,
                contentDescription = contentDescription,
            )
        } else {
            LavaProgressIndicator(
                modifier =
                    if (contentDescription != null) {
                        Modifier.semantics { semanticsContentDescription = contentDescription }
                    } else {
                        Modifier
                    },
            )
        }
    }
}

@Composable
private fun rememberLavaQrOptions(
    errorCorrectionLevel: QrErrorCorrectionLevel,
    accentColor: Color,
    logoPainter: Painter?,
): QrOptions =
    remember(errorCorrectionLevel, accentColor, logoPainter) {
        QrOptions(
            shapes =
                QrShapes(
                    ball = QrBallShape.roundCorners(0.25f),
                    darkPixel = QrPixelShape.roundCorners(0.15f),
                    frame = QrFrameShape.roundCorners(0.25f),
                ),
            colors =
                QrColors(
                    dark = QrBrush.solid(Color(0xFF1E1E1E)),
                    ball = QrBrush.solid(accentColor),
                    frame = QrBrush.solid(accentColor),
                ),
            logo =
                if (logoPainter != null) {
                    QrLogo(
                        painter = logoPainter,
                        size = 0.2f,
                        padding = QrLogoPadding.Natural(0.1f),
                        shape = QrLogoShape.circle(),
                    )
                } else {
                    QrLogo()
                },
            errorCorrectionLevel = errorCorrectionLevel,
        )
    }
