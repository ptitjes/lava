package io.github.ptitjes.lava.ui.screens.editor.toolbar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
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
import io.github.ptitjes.lava.core.presence.PresenceDensity

/**
 * High-performance Canvas icons designed specifically for editor action toolbars, inline action
 * bars, and presence density controls.
 */
@Composable
public fun UndoIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        val path =
            Path().apply {
                // Curved arch
                moveTo(w * 0.82f, h * 0.75f)
                cubicTo(w * 0.82f, h * 0.30f, w * 0.40f, h * 0.25f, w * 0.25f, h * 0.50f)
            }
        drawPath(
            path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Arrow head pointing left-down
        val arrow =
            Path().apply {
                moveTo(w * 0.42f, h * 0.35f)
                lineTo(w * 0.22f, h * 0.50f)
                lineTo(w * 0.38f, h * 0.70f)
            }
        drawPath(
            arrow,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun RedoIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        val path =
            Path().apply {
                // Curved arch
                moveTo(w * 0.18f, h * 0.75f)
                cubicTo(w * 0.18f, h * 0.30f, w * 0.60f, h * 0.25f, w * 0.75f, h * 0.50f)
            }
        drawPath(
            path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Arrow head pointing right-down
        val arrow =
            Path().apply {
                moveTo(w * 0.58f, h * 0.35f)
                lineTo(w * 0.78f, h * 0.50f)
                lineTo(w * 0.62f, h * 0.70f)
            }
        drawPath(
            arrow,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun LinkIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Upper-right link loop
        val topLink =
            Path().apply {
                moveTo(w * 0.45f, h * 0.25f)
                lineTo(w * 0.65f, h * 0.25f)
                cubicTo(w * 0.85f, h * 0.25f, w * 0.85f, h * 0.55f, w * 0.65f, h * 0.55f)
                lineTo(w * 0.55f, h * 0.55f)
            }
        drawPath(
            topLink,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Lower-left link loop
        val bottomLink =
            Path().apply {
                moveTo(w * 0.55f, h * 0.75f)
                lineTo(w * 0.35f, h * 0.75f)
                cubicTo(w * 0.15f, h * 0.75f, w * 0.15f, h * 0.45f, w * 0.35f, h * 0.45f)
                lineTo(w * 0.45f, h * 0.45f)
            }
        drawPath(
            bottomLink,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Center connecting diagonal line
        drawLine(
            color = tint,
            start = Offset(w * 0.38f, h * 0.62f),
            end = Offset(w * 0.62f, h * 0.38f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun ClearFormattingIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Letter "T"
        drawLine(
            color = tint,
            start = Offset(w * 0.15f, h * 0.22f),
            end = Offset(w * 0.60f, h * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.37f, h * 0.22f),
            end = Offset(w * 0.37f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        // Small "x" strike on bottom right
        drawLine(
            color = tint,
            start = Offset(w * 0.65f, h * 0.55f),
            end = Offset(w * 0.88f, h * 0.82f),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.88f, h * 0.55f),
            end = Offset(w * 0.65f, h * 0.82f),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun BulletListIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()
        val dotRadius = 1.2.dp.toPx()

        val yPositions = floatArrayOf(h * 0.25f, h * 0.50f, h * 0.75f)
        for (y in yPositions) {
            drawCircle(
                color = tint,
                radius = dotRadius,
                center = Offset(w * 0.20f, y),
            )
            drawLine(
                color = tint,
                start = Offset(w * 0.40f, y),
                end = Offset(w * 0.85f, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
public fun OrderedListIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        // Line 1: numeral 1
        drawLine(
            color = tint,
            start = Offset(w * 0.16f, h * 0.20f),
            end = Offset(w * 0.24f, h * 0.16f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.24f, h * 0.16f),
            end = Offset(w * 0.24f, h * 0.32f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.40f, h * 0.24f),
            end = Offset(w * 0.85f, h * 0.24f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        // Line 2: numeral 2
        val path2 =
            Path().apply {
                moveTo(w * 0.15f, h * 0.45f)
                cubicTo(w * 0.15f, h * 0.40f, w * 0.27f, h * 0.40f, w * 0.27f, h * 0.46f)
                lineTo(w * 0.15f, h * 0.58f)
                lineTo(w * 0.28f, h * 0.58f)
            }
        drawPath(
            path2,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.40f, h * 0.50f),
            end = Offset(w * 0.85f, h * 0.50f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        // Line 3: numeral 3
        val path3 =
            Path().apply {
                moveTo(w * 0.15f, h * 0.68f)
                lineTo(w * 0.27f, h * 0.68f)
                lineTo(w * 0.20f, h * 0.74f)
                cubicTo(w * 0.28f, h * 0.74f, w * 0.28f, h * 0.82f, w * 0.15f, h * 0.82f)
            }
        drawPath(
            path3,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.40f, h * 0.76f),
            end = Offset(w * 0.85f, h * 0.76f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun TaskListIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        // Top checked box
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.24f, h * 0.24f),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            style = Stroke(width = stroke),
        )
        val check =
            Path().apply {
                moveTo(w * 0.16f, h * 0.28f)
                lineTo(w * 0.22f, h * 0.35f)
                lineTo(w * 0.32f, h * 0.20f)
            }
        drawPath(
            check,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.46f, h * 0.28f),
            end = Offset(w * 0.88f, h * 0.28f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        // Bottom unchecked box
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.58f),
            size = Size(w * 0.24f, h * 0.24f),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.46f, h * 0.70f),
            end = Offset(w * 0.88f, h * 0.70f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun QuoteIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Left quote mark
        val quote1 =
            Path().apply {
                moveTo(w * 0.36f, h * 0.32f)
                cubicTo(w * 0.22f, h * 0.32f, w * 0.16f, h * 0.46f, w * 0.16f, h * 0.58f)
                cubicTo(w * 0.16f, h * 0.72f, w * 0.28f, h * 0.72f, w * 0.34f, h * 0.64f)
                cubicTo(w * 0.38f, h * 0.58f, w * 0.38f, h * 0.48f, w * 0.28f, h * 0.48f)
                cubicTo(w * 0.26f, h * 0.48f, w * 0.25f, h * 0.48f, w * 0.24f, h * 0.49f)
                cubicTo(w * 0.26f, h * 0.38f, w * 0.32f, h * 0.36f, w * 0.36f, h * 0.35f)
            }
        drawPath(
            quote1,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Right quote mark
        val quote2 =
            Path().apply {
                moveTo(w * 0.74f, h * 0.32f)
                cubicTo(w * 0.60f, h * 0.32f, w * 0.54f, h * 0.46f, w * 0.54f, h * 0.58f)
                cubicTo(w * 0.54f, h * 0.72f, w * 0.66f, h * 0.72f, w * 0.72f, h * 0.64f)
                cubicTo(w * 0.76f, h * 0.58f, w * 0.76f, h * 0.48f, w * 0.66f, h * 0.48f)
                cubicTo(w * 0.64f, h * 0.48f, w * 0.63f, h * 0.48f, w * 0.62f, h * 0.49f)
                cubicTo(w * 0.64f, h * 0.38f, w * 0.70f, h * 0.36f, w * 0.74f, h * 0.35f)
            }
        drawPath(
            quote2,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun CalloutIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Outer callout badge / message container
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.18f),
            size = Size(w * 0.70f, h * 0.64f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )

        // Exclamation / Note mark
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.32f),
            end = Offset(w * 0.50f, h * 0.54f),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = tint,
            radius = 0.9.dp.toPx(),
            center = Offset(w * 0.50f, h * 0.68f),
        )
    }
}

@Composable
public fun CodeBlockIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Left angle bracket <
        val left =
            Path().apply {
                moveTo(w * 0.34f, h * 0.28f)
                lineTo(w * 0.16f, h * 0.50f)
                lineTo(w * 0.34f, h * 0.72f)
            }
        drawPath(
            left,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Center slash /
        drawLine(
            color = tint,
            start = Offset(w * 0.58f, h * 0.24f),
            end = Offset(w * 0.42f, h * 0.76f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        // Right angle bracket >
        val right =
            Path().apply {
                moveTo(w * 0.66f, h * 0.28f)
                lineTo(w * 0.84f, h * 0.50f)
                lineTo(w * 0.66f, h * 0.72f)
            }
        drawPath(
            right,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun CutIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        // Two bottom scissor loops
        val loopRadius = 1.6.dp.toPx()
        drawCircle(
            color = tint,
            radius = loopRadius,
            center = Offset(w * 0.32f, h * 0.76f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = tint,
            radius = loopRadius,
            center = Offset(w * 0.68f, h * 0.76f),
            style = Stroke(width = stroke),
        )

        // Crossing blades
        drawLine(
            color = tint,
            start = Offset(w * 0.32f, h * 0.66f),
            end = Offset(w * 0.72f, h * 0.20f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.68f, h * 0.66f),
            end = Offset(w * 0.28f, h * 0.20f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun CopyIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        // Rear document
        val rearDoc =
            Path().apply {
                moveTo(w * 0.34f, h * 0.34f)
                lineTo(w * 0.34f, h * 0.18f)
                lineTo(w * 0.82f, h * 0.18f)
                lineTo(w * 0.82f, h * 0.66f)
                lineTo(w * 0.66f, h * 0.66f)
            }
        drawPath(
            rearDoc,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Front document
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.18f, h * 0.34f),
            size = Size(w * 0.48f, h * 0.48f),
            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            style = Stroke(width = stroke),
        )
    }
}

@Composable
public fun PasteIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        // Clipboard body
        val board =
            Path().apply {
                moveTo(w * 0.32f, h * 0.22f)
                lineTo(w * 0.20f, h * 0.22f)
                lineTo(w * 0.20f, h * 0.85f)
                lineTo(w * 0.80f, h * 0.85f)
                lineTo(w * 0.80f, h * 0.22f)
                lineTo(w * 0.68f, h * 0.22f)
            }
        drawPath(
            board,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Top clip
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.34f, h * 0.12f),
            size = Size(w * 0.32f, h * 0.18f),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            style = Stroke(width = stroke),
        )

        // Paper lines
        drawLine(
            color = tint,
            start = Offset(w * 0.32f, h * 0.46f),
            end = Offset(w * 0.68f, h * 0.46f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.32f, h * 0.64f),
            end = Offset(w * 0.68f, h * 0.64f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun SelectAllIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        // Marquee selection box
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.18f, h * 0.18f),
            size = Size(w * 0.64f, h * 0.64f),
            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            style = Stroke(width = stroke),
        )

        // Selection horizontal lines inside
        drawLine(
            color = tint,
            start = Offset(w * 0.30f, h * 0.38f),
            end = Offset(w * 0.70f, h * 0.38f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.30f, h * 0.50f),
            end = Offset(w * 0.70f, h * 0.50f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.30f, h * 0.62f),
            end = Offset(w * 0.58f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun EditModeIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Pencil path tilted at 45 deg
        val pencil =
            Path().apply {
                moveTo(w * 0.20f, h * 0.80f)
                lineTo(w * 0.24f, h * 0.64f)
                lineTo(w * 0.66f, h * 0.22f)
                lineTo(w * 0.78f, h * 0.34f)
                lineTo(w * 0.36f, h * 0.76f)
                close()
            }
        drawPath(
            pencil,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Pencil tip point
        drawLine(
            color = tint,
            start = Offset(w * 0.20f, h * 0.80f),
            end = Offset(w * 0.30f, h * 0.70f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun ViewModeIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        // Eye shape
        val eye =
            Path().apply {
                moveTo(w * 0.15f, h * 0.50f)
                cubicTo(w * 0.32f, h * 0.25f, w * 0.68f, h * 0.25f, w * 0.85f, h * 0.50f)
                cubicTo(w * 0.68f, h * 0.75f, w * 0.32f, h * 0.75f, w * 0.15f, h * 0.50f)
                close()
            }
        drawPath(
            eye,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Pupil
        drawCircle(
            color = tint,
            radius = 1.8.dp.toPx(),
            center = Offset(w * 0.50f, h * 0.50f),
        )
    }
}

@Composable
public fun PresenceDensityIcon(
    density: PresenceDensity,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        when (density) {
            PresenceDensity.FullAwareness -> {
                // Multi-person / 3 waves symbol for full presence
                drawCircle(
                    color = tint,
                    radius = 1.4.dp.toPx(),
                    center = Offset(w * 0.50f, h * 0.32f),
                )
                val body =
                    Path().apply {
                        moveTo(w * 0.28f, h * 0.72f)
                        cubicTo(w * 0.28f, h * 0.52f, w * 0.72f, h * 0.52f, w * 0.72f, h * 0.72f)
                    }
                drawPath(
                    body,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )

                // Small side indicators
                drawCircle(
                    color = tint,
                    radius = 0.9.dp.toPx(),
                    center = Offset(w * 0.20f, h * 0.42f),
                )
                drawCircle(
                    color = tint,
                    radius = 0.9.dp.toPx(),
                    center = Offset(w * 0.80f, h * 0.42f),
                )
            }

            PresenceDensity.SubtleGutter -> {
                // Gutter awareness bar on left with dot
                drawLine(
                    color = tint,
                    start = Offset(w * 0.24f, h * 0.18f),
                    end = Offset(w * 0.24f, h * 0.82f),
                    strokeWidth = stroke * 1.4f,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = tint,
                    radius = 1.5.dp.toPx(),
                    center = Offset(w * 0.24f, h * 0.45f),
                )
                // Text lines on right
                drawLine(
                    color = tint.copy(alpha = 0.6f),
                    start = Offset(w * 0.46f, h * 0.35f),
                    end = Offset(w * 0.82f, h * 0.35f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint.copy(alpha = 0.6f),
                    start = Offset(w * 0.46f, h * 0.65f),
                    end = Offset(w * 0.74f, h * 0.65f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }

            PresenceDensity.DistractionFree -> {
                // Focus / Minimalist crosshair target
                drawCircle(
                    color = tint,
                    radius = 3.2.dp.toPx(),
                    center = Offset(w * 0.50f, h * 0.50f),
                    style = Stroke(width = stroke),
                )
                drawCircle(
                    color = tint,
                    radius = 1.0.dp.toPx(),
                    center = Offset(w * 0.50f, h * 0.50f),
                )
            }
        }
    }
}

@Composable
public fun IncognitoIcon(
    isIncognito: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        if (isIncognito) {
            // Incognito hat and glasses
            // Hat brim
            drawLine(
                color = tint,
                start = Offset(w * 0.16f, h * 0.42f),
                end = Offset(w * 0.84f, h * 0.42f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            // Hat crown
            val hat =
                Path().apply {
                    moveTo(w * 0.32f, h * 0.42f)
                    lineTo(w * 0.36f, h * 0.18f)
                    lineTo(w * 0.64f, h * 0.18f)
                    lineTo(w * 0.68f, h * 0.42f)
                }
            drawPath(
                hat,
                color = tint,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Glasses
            val glassRadius = 1.6.dp.toPx()
            drawCircle(
                color = tint,
                radius = glassRadius,
                center = Offset(w * 0.34f, h * 0.66f),
                style = Stroke(width = stroke),
            )
            drawCircle(
                color = tint,
                radius = glassRadius,
                center = Offset(w * 0.66f, h * 0.66f),
                style = Stroke(width = stroke),
            )
            // Bridge
            drawLine(
                color = tint,
                start = Offset(w * 0.42f, h * 0.66f),
                end = Offset(w * 0.58f, h * 0.66f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        } else {
            // Public eye
            val eye =
                Path().apply {
                    moveTo(w * 0.15f, h * 0.50f)
                    cubicTo(w * 0.32f, h * 0.25f, w * 0.68f, h * 0.25f, w * 0.85f, h * 0.50f)
                    cubicTo(w * 0.68f, h * 0.75f, w * 0.32f, h * 0.75f, w * 0.15f, h * 0.50f)
                    close()
                }
            drawPath(
                eye,
                color = tint,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawCircle(
                color = tint,
                radius = 1.8.dp.toPx(),
                center = Offset(w * 0.50f, h * 0.50f),
            )
        }
    }
}
