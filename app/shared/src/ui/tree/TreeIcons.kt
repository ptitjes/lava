package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
public fun TreeRootIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.2f),
            size = Size(w * 0.7f, h * 0.6f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.15f, h * 0.45f),
            end = Offset(w * 0.85f, h * 0.45f),
            strokeWidth = stroke,
        )
    }
}

@Composable
public fun TreeFolderOpenIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val folderPath = Path().apply {
            moveTo(w * 0.15f, h * 0.25f)
            lineTo(w * 0.45f, h * 0.25f)
            lineTo(w * 0.55f, h * 0.38f)
            lineTo(w * 0.85f, h * 0.38f)
            lineTo(w * 0.85f, h * 0.78f)
            lineTo(w * 0.15f, h * 0.78f)
            close()
        }
        drawPath(folderPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        val flapPath = Path().apply {
            moveTo(w * 0.12f, h * 0.78f)
            lineTo(w * 0.25f, h * 0.48f)
            lineTo(w * 0.90f, h * 0.48f)
            lineTo(w * 0.78f, h * 0.78f)
            close()
        }
        drawPath(flapPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
public fun TreeFolderClosedIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val folderPath = Path().apply {
            moveTo(w * 0.15f, h * 0.25f)
            lineTo(w * 0.45f, h * 0.25f)
            lineTo(w * 0.55f, h * 0.38f)
            lineTo(w * 0.85f, h * 0.38f)
            lineTo(w * 0.85f, h * 0.78f)
            lineTo(w * 0.15f, h * 0.78f)
            close()
        }
        drawPath(folderPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
public fun TreeDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val docPath = Path().apply {
            moveTo(w * 0.22f, h * 0.18f)
            lineTo(w * 0.58f, h * 0.18f)
            lineTo(w * 0.78f, h * 0.38f)
            lineTo(w * 0.78f, h * 0.82f)
            lineTo(w * 0.22f, h * 0.82f)
            close()
        }
        drawPath(docPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        val foldPath = Path().apply {
            moveTo(w * 0.58f, h * 0.18f)
            lineTo(w * 0.58f, h * 0.38f)
            lineTo(w * 0.78f, h * 0.38f)
        }
        drawPath(foldPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
public fun TreeDocumentAliasIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val docPath = Path().apply {
            moveTo(w * 0.22f, h * 0.18f)
            lineTo(w * 0.58f, h * 0.18f)
            lineTo(w * 0.78f, h * 0.38f)
            lineTo(w * 0.78f, h * 0.82f)
            lineTo(w * 0.22f, h * 0.82f)
            close()
        }
        drawPath(docPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Arrow link badge
        val arrowPath = Path().apply {
            moveTo(w * 0.28f, h * 0.72f)
            lineTo(w * 0.52f, h * 0.48f)
            moveTo(w * 0.38f, h * 0.48f)
            lineTo(w * 0.52f, h * 0.48f)
            lineTo(w * 0.52f, h * 0.62f)
        }
        drawPath(arrowPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
public fun TreePinIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 12.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.1.dp.toPx()

        val pinHead = Path().apply {
            moveTo(w * 0.35f, h * 0.2f)
            lineTo(w * 0.65f, h * 0.2f)
            lineTo(w * 0.55f, h * 0.55f)
            lineTo(w * 0.45f, h * 0.55f)
            close()
        }
        drawPath(pinHead, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.55f),
            end = Offset(w * 0.5f, h * 0.85f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
