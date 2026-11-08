package io.github.ptitjes.lava.ui.screens.workbench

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
public fun ExplorerIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()

        val folderPath =
            Path().apply {
                moveTo(w * 0.15f, h * 0.25f)
                lineTo(w * 0.45f, h * 0.25f)
                lineTo(w * 0.55f, h * 0.38f)
                lineTo(w * 0.85f, h * 0.38f)
                lineTo(w * 0.85f, h * 0.78f)
                lineTo(w * 0.15f, h * 0.78f)
                close()
            }
        drawPath(
            folderPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun SearchIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()
        val radius = w * 0.28f
        val center = Offset(w * 0.42f, h * 0.42f)

        drawCircle(color = tint, radius = radius, center = center, style = Stroke(width = stroke))
        drawLine(
            color = tint,
            start = Offset(center.x + radius * 0.7f, center.y + radius * 0.7f),
            end = Offset(w * 0.82f, h * 0.82f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun KeyringIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()

        drawCircle(
            color = tint,
            radius = w * 0.22f,
            center = Offset(w * 0.35f, h * 0.35f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.5f),
            end = Offset(w * 0.82f, h * 0.82f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.72f, h * 0.72f),
            end = Offset(w * 0.82f, h * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun BacklinksIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()

        val leftChain =
            Path().apply {
                moveTo(w * 0.42f, h * 0.28f)
                lineTo(w * 0.30f, h * 0.40f)
                lineTo(w * 0.40f, h * 0.50f)
                lineTo(w * 0.52f, h * 0.38f)
            }
        drawPath(
            leftChain,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val rightChain =
            Path().apply {
                moveTo(w * 0.58f, h * 0.72f)
                lineTo(w * 0.70f, h * 0.60f)
                lineTo(w * 0.60f, h * 0.50f)
                lineTo(w * 0.48f, h * 0.62f)
            }
        drawPath(
            rightChain,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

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
public fun SettingsIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()

        drawCircle(
            color = tint,
            radius = w * 0.16f,
            center = Offset(w * 0.5f, h * 0.5f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = tint,
            radius = w * 0.35f,
            center = Offset(w * 0.5f, h * 0.5f),
            style = Stroke(width = stroke),
        )
    }
}

@Composable
public fun ChevronRightIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()
        val path =
            Path().apply {
                moveTo(w * 0.35f, h * 0.25f)
                lineTo(w * 0.65f, h * 0.50f)
                lineTo(w * 0.35f, h * 0.75f)
            }
        drawPath(
            path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun ChevronDownIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()
        val path =
            Path().apply {
                moveTo(w * 0.25f, h * 0.35f)
                lineTo(w * 0.50f, h * 0.65f)
                lineTo(w * 0.75f, h * 0.35f)
            }
        drawPath(
            path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun SidebarToggleIcon(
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
            topLeft = Offset(w * 0.15f, h * 0.15f),
            size = Size(w * 0.70f, h * 0.70f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.38f, h * 0.15f),
            end = Offset(w * 0.38f, h * 0.85f),
            strokeWidth = stroke,
        )
    }
}

@Composable
public fun InspectorToggleIcon(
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
            topLeft = Offset(w * 0.15f, h * 0.15f),
            size = Size(w * 0.70f, h * 0.70f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.62f, h * 0.15f),
            end = Offset(w * 0.62f, h * 0.85f),
            strokeWidth = stroke,
        )
    }
}

@Composable
public fun CloseIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()

        drawLine(
            color = tint,
            start = Offset(w * 0.25f, h * 0.25f),
            end = Offset(w * 0.75f, h * 0.75f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.75f, h * 0.25f),
            end = Offset(w * 0.25f, h * 0.75f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun PinIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()

        drawLine(
            color = tint,
            start = Offset(w * 0.35f, h * 0.20f),
            end = Offset(w * 0.65f, h * 0.20f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.20f),
            end = Offset(w * 0.50f, h * 0.60f),
            strokeWidth = stroke,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.25f, h * 0.60f),
            end = Offset(w * 0.75f, h * 0.60f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.60f),
            end = Offset(w * 0.50f, h * 0.85f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun SplitHorizontalIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.15f),
            size = Size(w * 0.70f, h * 0.70f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.15f),
            end = Offset(w * 0.50f, h * 0.85f),
            strokeWidth = stroke,
        )
    }
}

@Composable
public fun SplitVerticalIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.15f),
            size = Size(w * 0.70f, h * 0.70f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.15f, h * 0.50f),
            end = Offset(w * 0.85f, h * 0.50f),
            strokeWidth = stroke,
        )
    }
}

@Composable
public fun TearOffIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.25f),
            size = Size(w * 0.55f, h * 0.55f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.50f),
            end = Offset(w * 0.85f, h * 0.15f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.65f, h * 0.15f),
            end = Offset(w * 0.85f, h * 0.15f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.85f, h * 0.15f),
            end = Offset(w * 0.85f, h * 0.35f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun QrCodeIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        drawRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.15f),
            size = Size(w * 0.30f, h * 0.30f),
            style = Stroke(width = stroke),
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.22f, h * 0.22f),
            size = Size(w * 0.16f, h * 0.16f),
        )

        drawRect(
            color = tint,
            topLeft = Offset(w * 0.55f, h * 0.15f),
            size = Size(w * 0.30f, h * 0.30f),
            style = Stroke(width = stroke),
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.62f, h * 0.22f),
            size = Size(w * 0.16f, h * 0.16f),
        )

        drawRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.55f),
            size = Size(w * 0.30f, h * 0.30f),
            style = Stroke(width = stroke),
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.22f, h * 0.62f),
            size = Size(w * 0.16f, h * 0.16f),
        )

        drawRect(
            color = tint,
            topLeft = Offset(w * 0.55f, h * 0.55f),
            size = Size(w * 0.12f, h * 0.12f),
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.73f, h * 0.55f),
            size = Size(w * 0.12f, h * 0.12f),
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.55f, h * 0.73f),
            size = Size(w * 0.12f, h * 0.12f),
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.73f, h * 0.73f),
            size = Size(w * 0.12f, h * 0.12f),
        )
    }
}

@Composable
public fun CameraIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        val body =
            Path().apply {
                moveTo(w * 0.15f, h * 0.35f)
                lineTo(w * 0.32f, h * 0.35f)
                lineTo(w * 0.38f, h * 0.22f)
                lineTo(w * 0.62f, h * 0.22f)
                lineTo(w * 0.68f, h * 0.35f)
                lineTo(w * 0.85f, h * 0.35f)
                lineTo(w * 0.85f, h * 0.78f)
                lineTo(w * 0.15f, h * 0.78f)
                close()
            }
        drawPath(
            body,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(
            color = tint,
            radius = w * 0.16f,
            center = Offset(w * 0.5f, h * 0.56f),
            style = Stroke(width = stroke),
        )
    }
}

@Composable
public fun TorchIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        val torchHead =
            Path().apply {
                moveTo(w * 0.30f, h * 0.20f)
                lineTo(w * 0.70f, h * 0.20f)
                lineTo(w * 0.60f, h * 0.45f)
                lineTo(w * 0.40f, h * 0.45f)
                close()
            }
        drawPath(
            torchHead,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val handle =
            Path().apply {
                moveTo(w * 0.40f, h * 0.45f)
                lineTo(w * 0.40f, h * 0.85f)
                lineTo(w * 0.60f, h * 0.85f)
                lineTo(w * 0.60f, h * 0.45f)
            }
        drawPath(
            handle,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun DeviceLaptopIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.20f, h * 0.22f),
            size = Size(w * 0.60f, h * 0.48f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.10f, h * 0.75f),
            end = Offset(w * 0.90f, h * 0.75f),
            strokeWidth = stroke * 1.4f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun DevicePhoneIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.28f, h * 0.15f),
            size = Size(w * 0.44f, h * 0.70f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.44f, h * 0.22f),
            end = Offset(w * 0.56f, h * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = tint,
            radius = 1.5.dp.toPx(),
            center = Offset(w * 0.50f, h * 0.77f),
        )
    }
}

@Composable
public fun TrashIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        drawLine(
            color = tint,
            start = Offset(w * 0.20f, h * 0.28f),
            end = Offset(w * 0.80f, h * 0.28f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val handle =
            Path().apply {
                moveTo(w * 0.40f, h * 0.28f)
                lineTo(w * 0.40f, h * 0.18f)
                lineTo(w * 0.60f, h * 0.18f)
                lineTo(w * 0.60f, h * 0.28f)
            }
        drawPath(
            handle,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val can =
            Path().apply {
                moveTo(w * 0.26f, h * 0.28f)
                lineTo(w * 0.32f, h * 0.82f)
                lineTo(w * 0.68f, h * 0.82f)
                lineTo(w * 0.74f, h * 0.28f)
            }
        drawPath(
            can,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun ShieldCheckIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.3.dp.toPx()

        val shield =
            Path().apply {
                moveTo(w * 0.50f, h * 0.15f)
                lineTo(w * 0.82f, h * 0.26f)
                lineTo(w * 0.82f, h * 0.52f)
                cubicTo(w * 0.82f, h * 0.72f, w * 0.65f, h * 0.86f, w * 0.50f, h * 0.90f)
                cubicTo(w * 0.35f, h * 0.86f, w * 0.18f, h * 0.72f, w * 0.18f, h * 0.52f)
                lineTo(w * 0.18f, h * 0.26f)
                close()
            }
        drawPath(
            shield,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val check =
            Path().apply {
                moveTo(w * 0.35f, h * 0.50f)
                lineTo(w * 0.45f, h * 0.62f)
                lineTo(w * 0.66f, h * 0.38f)
            }
        drawPath(
            check,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
public fun NetworkIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.4.dp.toPx()
        val nodeRadius = 2.5.dp.toPx()

        val topNode = Offset(w * 0.50f, h * 0.25f)
        val leftNode = Offset(w * 0.22f, h * 0.75f)
        val rightNode = Offset(w * 0.78f, h * 0.75f)

        drawLine(
            color = tint,
            start = topNode,
            end = leftNode,
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = topNode,
            end = rightNode,
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = leftNode,
            end = rightNode,
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        drawCircle(color = tint, radius = nodeRadius, center = topNode)
        drawCircle(color = tint, radius = nodeRadius, center = leftNode)
        drawCircle(color = tint, radius = nodeRadius, center = rightNode)
    }
}

@Composable
public fun RefreshIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.4.dp.toPx()
        val center = Offset(w * 0.50f, h * 0.50f)
        val radius = w * 0.34f

        drawArc(
            color = tint,
            startAngle = 45f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )

        val arrow =
            Path().apply {
                moveTo(w * 0.60f, h * 0.15f)
                lineTo(w * 0.85f, h * 0.28f)
                lineTo(w * 0.60f, h * 0.40f)
            }
        drawPath(
            arrow,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
