package io.github.ptitjes.lava.oldui.tree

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
    isSolid: Boolean = true,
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
        if (isSolid) {
            drawPath(pinHead, color = tint)
        } else {
            drawPath(pinHead, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.55f),
            end = Offset(w * 0.5f, h * 0.85f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun TreeInheritedPinIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 12.dp,
) {
    TreePinIcon(
        modifier = modifier,
        tint = tint,
        isSolid = false,
        size = size,
    )
}

@Composable
public fun TreeBrokenAliasWarningIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val trianglePath = Path().apply {
            moveTo(w * 0.5f, h * 0.18f)
            lineTo(w * 0.85f, h * 0.82f)
            lineTo(w * 0.15f, h * 0.82f)
            close()
        }
        drawPath(trianglePath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Exclamation point line
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.42f),
            end = Offset(w * 0.5f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        // Exclamation point dot
        drawCircle(
            color = tint,
            radius = stroke * 0.7f,
            center = Offset(w * 0.5f, h * 0.73f),
        )
    }
}

@Composable
public fun TreeSharedUsersIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.1.dp.toPx()

        // User head
        drawCircle(
            color = tint,
            radius = w * 0.18f,
            center = Offset(w * 0.42f, h * 0.35f),
            style = Stroke(width = stroke),
        )
        // User shoulders
        val bodyPath = Path().apply {
            moveTo(w * 0.15f, h * 0.8f)
            cubicTo(w * 0.15f, h * 0.6f, w * 0.7f, h * 0.6f, w * 0.7f, h * 0.8f)
        }
        drawPath(bodyPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

@Composable
public fun TreeMarkdownDocIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    TreeDocumentIcon(modifier = modifier, tint = tint, size = size)
}

@Composable
public fun TreeCanvasDocIcon(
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
            topLeft = Offset(w * 0.18f, h * 0.18f),
            size = Size(w * 0.64f, h * 0.64f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = tint,
            radius = w * 0.1f,
            center = Offset(w * 0.4f, h * 0.42f),
            style = Stroke(width = stroke),
        )
        val wavePath = Path().apply {
            moveTo(w * 0.25f, h * 0.7f)
            lineTo(w * 0.5f, h * 0.52f)
            lineTo(w * 0.75f, h * 0.7f)
        }
        drawPath(wavePath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
public fun TreeNewDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val docPath = Path().apply {
            moveTo(w * 0.2f, h * 0.15f)
            lineTo(w * 0.55f, h * 0.15f)
            lineTo(w * 0.8f, h * 0.4f)
            lineTo(w * 0.8f, h * 0.85f)
            lineTo(w * 0.2f, h * 0.85f)
            close()
        }
        drawPath(docPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Plus symbol
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.42f),
            end = Offset(w * 0.5f, h * 0.68f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.37f, h * 0.55f),
            end = Offset(w * 0.63f, h * 0.55f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun TreeNewFolderIcon(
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

        // Plus symbol inside folder
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.48f),
            end = Offset(w * 0.5f, h * 0.68f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.4f, h * 0.58f),
            end = Offset(w * 0.6f, h * 0.58f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
