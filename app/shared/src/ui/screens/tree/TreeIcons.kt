package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import io.github.ptitjes.lava.resources.Res
import io.github.ptitjes.lava.resources.ic_add
import io.github.ptitjes.lava.resources.ic_description
import io.github.ptitjes.lava.resources.ic_folder
import io.github.ptitjes.lava.resources.ic_folder_shared
import io.github.ptitjes.lava.resources.ic_markdown
import io.github.ptitjes.lava.resources.ic_markdown_ld
import io.github.ptitjes.lava.resources.ic_person
import org.jetbrains.compose.resources.painterResource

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

        val flapPath =
            Path().apply {
                moveTo(w * 0.12f, h * 0.78f)
                lineTo(w * 0.25f, h * 0.48f)
                lineTo(w * 0.90f, h * 0.48f)
                lineTo(w * 0.78f, h * 0.78f)
                close()
            }
        drawPath(
            flapPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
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
public fun TreeDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val docPath =
            Path().apply {
                moveTo(w * 0.22f, h * 0.15f)
                lineTo(w * 0.58f, h * 0.15f)
                lineTo(w * 0.78f, h * 0.35f)
                lineTo(w * 0.78f, h * 0.85f)
                lineTo(w * 0.22f, h * 0.85f)
                close()
            }
        drawPath(
            docPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Fold corner
        val foldPath =
            Path().apply {
                moveTo(w * 0.58f, h * 0.15f)
                lineTo(w * 0.58f, h * 0.35f)
                lineTo(w * 0.78f, h * 0.35f)
            }
        drawPath(
            foldPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Document text lines
        drawLine(
            color = tint.copy(alpha = 0.6f),
            start = Offset(w * 0.35f, h * 0.52f),
            end = Offset(w * 0.65f, h * 0.52f),
            strokeWidth = stroke * 0.9f,
        )
        drawLine(
            color = tint.copy(alpha = 0.6f),
            start = Offset(w * 0.35f, h * 0.68f),
            end = Offset(w * 0.55f, h * 0.68f),
            strokeWidth = stroke * 0.9f,
        )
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

        val docPath =
            Path().apply {
                moveTo(w * 0.22f, h * 0.15f)
                lineTo(w * 0.58f, h * 0.15f)
                lineTo(w * 0.78f, h * 0.35f)
                lineTo(w * 0.78f, h * 0.85f)
                lineTo(w * 0.22f, h * 0.85f)
                close()
            }
        drawPath(
            docPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Alias curved arrow in bottom left
        val arrowPath =
            Path().apply {
                moveTo(w * 0.35f, h * 0.72f)
                cubicTo(w * 0.35f, h * 0.55f, w * 0.45f, h * 0.50f, w * 0.62f, h * 0.50f)
            }
        drawPath(
            arrowPath,
            color = tint,
            style = Stroke(width = stroke * 1.1f, cap = StrokeCap.Round),
        )

        val arrowHead =
            Path().apply {
                moveTo(w * 0.52f, h * 0.42f)
                lineTo(w * 0.64f, h * 0.50f)
                lineTo(w * 0.52f, h * 0.58f)
            }
        drawPath(
            arrowHead,
            color = tint,
            style = Stroke(width = stroke * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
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

        // Broken document shape with split jagged line
        val docPath =
            Path().apply {
                moveTo(w * 0.22f, h * 0.15f)
                lineTo(w * 0.58f, h * 0.15f)
                lineTo(w * 0.78f, h * 0.35f)
                lineTo(w * 0.78f, h * 0.85f)
                lineTo(w * 0.22f, h * 0.85f)
                close()
            }
        drawPath(
            docPath,
            color = tint.copy(alpha = 0.5f),
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Exclamation mark / broken lightning bolt
        val warningPath =
            Path().apply {
                moveTo(w * 0.50f, h * 0.32f)
                lineTo(w * 0.50f, h * 0.58f)
            }
        drawPath(
            warningPath,
            color = tint,
            style = Stroke(width = stroke * 1.3f, cap = StrokeCap.Round),
        )

        drawCircle(
            color = tint,
            radius = stroke * 0.7f,
            center = Offset(w * 0.50f, h * 0.72f),
        )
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

        val pinHead =
            Path().apply {
                moveTo(w * 0.30f, h * 0.20f)
                lineTo(w * 0.70f, h * 0.20f)
                lineTo(w * 0.60f, h * 0.55f)
                lineTo(w * 0.40f, h * 0.55f)
                close()
            }
        drawPath(
            pinHead,
            color = tint,
            style =
                if (isSolid) androidx.compose.ui.graphics.drawscope.Fill
                else Stroke(width = stroke, cap = StrokeCap.Round),
        )

        // Pin needle
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.55f),
            end = Offset(w * 0.50f, h * 0.85f),
            strokeWidth = stroke * 1.1f,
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
    TreePinIcon(modifier = modifier, tint = tint, isSolid = false, size = size)
}

@Composable
public fun TreeNewDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val docPath =
            Path().apply {
                moveTo(w * 0.18f, h * 0.12f)
                lineTo(w * 0.52f, h * 0.12f)
                lineTo(w * 0.72f, h * 0.32f)
                lineTo(w * 0.72f, h * 0.88f)
                lineTo(w * 0.18f, h * 0.88f)
                close()
            }
        drawPath(
            docPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Plus icon
        val plusCenter = Offset(w * 0.72f, h * 0.72f)
        val plusLen = w * 0.18f
        drawLine(
            color = tint,
            start = Offset(plusCenter.x - plusLen, plusCenter.y),
            end = Offset(plusCenter.x + plusLen, plusCenter.y),
            strokeWidth = stroke * 1.2f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(plusCenter.x, plusCenter.y - plusLen),
            end = Offset(plusCenter.x, plusCenter.y + plusLen),
            strokeWidth = stroke * 1.2f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun TreeNewFolderIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val folderPath =
            Path().apply {
                moveTo(w * 0.12f, h * 0.22f)
                lineTo(w * 0.40f, h * 0.22f)
                lineTo(w * 0.50f, h * 0.34f)
                lineTo(w * 0.82f, h * 0.34f)
                lineTo(w * 0.82f, h * 0.82f)
                lineTo(w * 0.12f, h * 0.82f)
                close()
            }
        drawPath(
            folderPath,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Plus mark
        val plusCenter = Offset(w * 0.47f, h * 0.58f)
        val plusLen = w * 0.14f
        drawLine(
            color = tint,
            start = Offset(plusCenter.x - plusLen, plusCenter.y),
            end = Offset(plusCenter.x + plusLen, plusCenter.y),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(plusCenter.x, plusCenter.y - plusLen),
            end = Offset(plusCenter.x, plusCenter.y + plusLen),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
public fun TreeShareIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.2.dp.toPx()

        val p1 = Offset(w * 0.72f, h * 0.28f)
        val p2 = Offset(w * 0.28f, h * 0.50f)
        val p3 = Offset(w * 0.72f, h * 0.72f)

        drawLine(color = tint, start = p1, end = p2, strokeWidth = stroke)
        drawLine(color = tint, start = p2, end = p3, strokeWidth = stroke)

        val r = w * 0.12f
        drawCircle(color = tint, radius = r, center = p1)
        drawCircle(color = tint, radius = r, center = p2)
        drawCircle(color = tint, radius = r, center = p3)
    }
}

@Composable
public fun TreeMoreActionsIcon(
    modifier: Modifier = Modifier,
    tint: Color,
    size: Dp = 14.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = 1.2.dp.toPx()

        drawCircle(color = tint, radius = r, center = Offset(w * 0.25f, h * 0.5f))
        drawCircle(color = tint, radius = r, center = Offset(w * 0.50f, h * 0.5f))
        drawCircle(color = tint, radius = r, center = Offset(w * 0.75f, h * 0.5f))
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
public fun TreeAddIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_add),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreePersonalRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_person),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeSharedRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_folder_shared),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_folder),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeTextDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_description),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMarkdownDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_markdown),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMarkdownLdDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_markdown_ld),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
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
