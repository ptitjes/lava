package io.github.ptitjes.lava.ui.workbench

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import kotlin.math.max
import kotlin.math.roundToInt

private class ThumbnailRenderMetrics(
    val blockSpacingPx: Float,
    val quoteStepPx: Float,
    val quoteBarWidthPx: Float,
    val codeHPadPx: Float,
    val codeVPadPx: Float,
    val codeCornerRadiusPx: Float,
    val hrPadVPx: Float,
    val hrHeightPx: Float,
    val calloutBorderPx: Float,
    val calloutPadPx: Float,
    val calloutCornerRadiusPx: Float,
    val markerGapPx: Float,
    val continuationSpacerPx: Float,
    val bulletDotSizePx: Float,
    val bulletTopPadPx: Float,
    val taskBoxSizePx: Float,
    val taskTopPadPx: Float,
    val taskBorderPx: Float,
    val taskCornerRadiusPx: Float,
) {
    companion object {
        fun from(density: Density, palette: ThumbnailStylePalette): ThumbnailRenderMetrics =
            with(density) {
                ThumbnailRenderMetrics(
                    blockSpacingPx = palette.blockSpacing.toPx(),
                    quoteStepPx = palette.quoteStepWidth.toPx(),
                    quoteBarWidthPx = palette.quoteBarWidth.toPx(),
                    codeHPadPx = palette.codeHorizontalPadding.toPx(),
                    codeVPadPx = palette.codeVerticalPadding.toPx(),
                    codeCornerRadiusPx = palette.codeCornerRadius.toPx(),
                    hrPadVPx = palette.hrPaddingVertical.toPx(),
                    hrHeightPx = palette.hrHeight.toPx(),
                    calloutBorderPx = palette.calloutBorderWidth.toPx(),
                    calloutPadPx = palette.calloutPadding.toPx(),
                    calloutCornerRadiusPx = palette.calloutCornerRadius.toPx(),
                    markerGapPx = palette.markerGap.toPx(),
                    continuationSpacerPx = palette.continuationSpacerWidth.toPx(),
                    bulletDotSizePx = palette.bulletDotSize.toPx(),
                    bulletTopPadPx = palette.bulletTopPadding.toPx(),
                    taskBoxSizePx = palette.taskBoxSize.toPx(),
                    taskTopPadPx = palette.taskTopPadding.toPx(),
                    taskBorderPx = palette.taskBorderWidth.toPx(),
                    taskCornerRadiusPx = palette.taskCornerRadius.toPx(),
                )
            }
    }
}

private class ThumbnailRenderContext(
    val textMeasurer: TextMeasurer,
    val palette: ThumbnailStylePalette,
    val metrics: ThumbnailRenderMetrics,
    val widthPx: Int,
    val heightPx: Int,
    val collectedLayouts: MutableList<TextLayoutResult>?,
) {
    fun recordLayout(layout: TextLayoutResult) {
        collectedLayouts?.add(layout)
    }
}

private class MeasuredGutterItem(
    val gutter: ThumbnailGutter,
    val xOffsetPx: Float,
    val heightPx: Float,
    val orderedLayout: TextLayoutResult?,
)

private class MeasuredLeaf(
    val heightPx: Float,
    val textLayout: TextLayoutResult?,
    val isCodeBlock: Boolean,
    val isHorizontalRule: Boolean,
)

internal fun renderThumbnailBitmap(
    blocks: List<PreparedThumbnailBlock>,
    palette: ThumbnailStylePalette,
    textMeasurer: TextMeasurer,
    widthPx: Int,
    heightPx: Int,
    density: Density,
    layoutDirection: LayoutDirection,
    collectLayouts: Boolean = false,
): RenderedThumbnail {
    val safeWidth = widthPx.coerceAtLeast(1)
    val safeHeight = heightPx.coerceAtLeast(1)
    val bitmap = ImageBitmap(safeWidth, safeHeight)
    val canvas = Canvas(bitmap)
    val drawScope = CanvasDrawScope()
    val metrics = ThumbnailRenderMetrics.from(density, palette)
    val collected = if (collectLayouts) ArrayList<TextLayoutResult>() else null
    val context =
        ThumbnailRenderContext(
            textMeasurer = textMeasurer,
            palette = palette,
            metrics = metrics,
            widthPx = safeWidth,
            heightPx = safeHeight,
            collectedLayouts = collected,
        )

    drawScope.draw(
        density = density,
        layoutDirection = layoutDirection,
        canvas = canvas,
        size = Size(safeWidth.toFloat(), safeHeight.toFloat()),
    ) {
        var y = 0f
        val maxHeight = safeHeight.toFloat()
        for (prepared in blocks) {
            if (y >= maxHeight) break
            val blockHeight = drawThumbnailBlock(prepared = prepared, y = y, context = context)
            y += blockHeight + metrics.blockSpacingPx
        }
    }

    return RenderedThumbnail(
        bitmap = bitmap,
        textLayouts = collected ?: emptyList(),
    )
}

private fun DrawScope.drawThumbnailBlock(
    prepared: PreparedThumbnailBlock,
    y: Float,
    context: ThumbnailRenderContext,
): Float {
    val block = prepared.block
    if (!block.hasWrappers) {
        val leaf = measureLeaf(prepared, context.widthPx, context)
        drawLeaf(
            leaf,
            x = 0f,
            y = y,
            availableWidthPx = context.widthPx.toFloat(),
            context = context,
        )
        return leaf.heightPx
    }

    val activeCallout = block.activeCallout
    return if (activeCallout != null) {
        drawCalloutBlock(prepared, activeCallout, y, context)
    } else {
        drawWrappedRowBlock(
            prepared,
            x = 0f,
            y = y,
            availableWidthPx = context.widthPx.toFloat(),
            context = context,
        )
    }
}

private fun DrawScope.drawCalloutBlock(
    prepared: PreparedThumbnailBlock,
    activeCallout: MdCalloutKind,
    y: Float,
    context: ThumbnailRenderContext,
): Float {
    val m = context.metrics
    val palette = context.palette
    val innerWidth = (context.widthPx - m.calloutPadPx * 2f).coerceAtLeast(1f)
    val contentX = m.calloutPadPx
    val contentY = y + m.calloutPadPx
    val block = prepared.block
    val gutterResult = measureGutters(block.gutters, context)
    val leafWidthPx = (innerWidth - gutterResult.totalWidthPx).roundToInt().coerceAtLeast(1)
    val openedCallout = block.openedCallout
    val headerLayout = openedCallout?.let { kind ->
        context.textMeasurer.measure(
            text = kind.name.uppercase(),
            style = palette.calloutHeaderStyles.getValue(kind),
            constraints = Constraints(maxWidth = leafWidthPx),
        )
    }
    val headerHeight = headerLayout?.size?.height?.toFloat() ?: 0f
    val leaf = measureLeaf(prepared, leafWidthPx, context)
    val contentHeight = max(gutterResult.maxHeightPx, headerHeight + leaf.heightPx)
    val totalHeight = contentHeight + m.calloutPadPx * 2f

    val corner = CornerRadius(m.calloutCornerRadiusPx)
    val boxSize = Size(context.widthPx.toFloat(), totalHeight)
    drawRoundRect(
        color = palette.calloutBackgroundColors.getValue(activeCallout),
        topLeft = Offset(0f, y),
        size = boxSize,
        cornerRadius = corner,
    )
    drawRoundRect(
        color = palette.calloutBorderColors.getValue(activeCallout),
        topLeft = Offset(m.calloutBorderPx / 2f, y + m.calloutBorderPx / 2f),
        size =
            Size(
                (boxSize.width - m.calloutBorderPx).coerceAtLeast(0f),
                (boxSize.height - m.calloutBorderPx).coerceAtLeast(0f),
            ),
        cornerRadius = corner,
        style = Stroke(width = m.calloutBorderPx),
    )

    drawGutters(gutterResult.items, baseX = contentX, y = contentY, context = context)
    val textX = contentX + gutterResult.totalWidthPx
    if (headerLayout != null) {
        context.recordLayout(headerLayout)
        drawText(textLayoutResult = headerLayout, topLeft = Offset(textX, contentY))
    }
    drawLeaf(
        leaf = leaf,
        x = textX,
        y = contentY + headerHeight,
        availableWidthPx = leafWidthPx.toFloat(),
        context = context,
    )
    return totalHeight
}

private fun DrawScope.drawWrappedRowBlock(
    prepared: PreparedThumbnailBlock,
    x: Float,
    y: Float,
    availableWidthPx: Float,
    context: ThumbnailRenderContext,
): Float {
    val block = prepared.block
    val gutterResult = measureGutters(block.gutters, context)
    val leafWidthPx = (availableWidthPx - gutterResult.totalWidthPx).roundToInt().coerceAtLeast(1)
    val leaf = measureLeaf(prepared, leafWidthPx, context)
    val rowHeight = max(gutterResult.maxHeightPx, leaf.heightPx)

    if (block.blockquoteDepths.isNotEmpty()) {
        val m = context.metrics
        val barCorner = CornerRadius(m.quoteBarWidthPx / 2f)
        for (depth in block.blockquoteDepths) {
            drawRoundRect(
                color = context.palette.quoteBarColor,
                topLeft = Offset(x + depth * m.quoteStepPx, y),
                size = Size(m.quoteBarWidthPx, rowHeight),
                cornerRadius = barCorner,
            )
        }
    }

    drawGutters(gutterResult.items, baseX = x, y = y, context = context)
    drawLeaf(
        leaf = leaf,
        x = x + gutterResult.totalWidthPx,
        y = y,
        availableWidthPx = leafWidthPx.toFloat(),
        context = context,
    )
    return rowHeight
}

private class GutterMeasureResult(
    val items: List<MeasuredGutterItem>,
    val totalWidthPx: Float,
    val maxHeightPx: Float,
)

private fun measureGutters(
    gutters: List<ThumbnailGutter>,
    context: ThumbnailRenderContext,
): GutterMeasureResult {
    if (gutters.isEmpty()) {
        return GutterMeasureResult(emptyList(), totalWidthPx = 0f, maxHeightPx = 0f)
    }
    val m = context.metrics
    val items = ArrayList<MeasuredGutterItem>(gutters.size)
    var x = 0f
    var maxH = 0f
    for (gutter in gutters) {
        when (gutter) {
            ThumbnailGutter.BlockquoteSpacer -> {
                x += m.quoteStepPx
            }
            is ThumbnailGutter.ListIndentSpacer -> {
                x += m.quoteStepPx * gutter.depth
            }
            ThumbnailGutter.ListContinuationSpacer -> {
                x += m.continuationSpacerPx
            }
            ThumbnailGutter.BulletMarker -> {
                items.add(MeasuredGutterItem(gutter, x, m.bulletTopPadPx + m.bulletDotSizePx, null))
                maxH = max(maxH, m.bulletTopPadPx + m.bulletDotSizePx)
                x += m.bulletDotSizePx + m.markerGapPx
            }
            is ThumbnailGutter.OrderedMarker -> {
                val layout =
                    context.textMeasurer.measure(
                        text = "${gutter.ordinal}.",
                        style = context.palette.orderedMarkerStyle,
                        maxLines = 1,
                    )
                val h = layout.size.height.toFloat()
                items.add(MeasuredGutterItem(gutter, x, h, layout))
                maxH = max(maxH, h)
                x += layout.size.width + m.markerGapPx
            }
            is ThumbnailGutter.TaskMarker -> {
                val h = m.taskTopPadPx + m.taskBoxSizePx
                items.add(MeasuredGutterItem(gutter, x, h, null))
                maxH = max(maxH, h)
                x += m.taskBoxSizePx + m.markerGapPx
            }
        }
    }
    return GutterMeasureResult(items = items, totalWidthPx = x, maxHeightPx = maxH)
}

private fun DrawScope.drawGutters(
    items: List<MeasuredGutterItem>,
    baseX: Float,
    y: Float,
    context: ThumbnailRenderContext,
) {
    val m = context.metrics
    val palette = context.palette
    for (item in items) {
        val gx = baseX + item.xOffsetPx
        when (val gutter = item.gutter) {
            ThumbnailGutter.BulletMarker -> {
                val radius = m.bulletDotSizePx / 2f
                drawCircle(
                    color = palette.bulletColor,
                    radius = radius,
                    center = Offset(gx + radius, y + m.bulletTopPadPx + radius),
                )
            }
            is ThumbnailGutter.OrderedMarker -> {
                item.orderedLayout?.let { layout ->
                    drawText(textLayoutResult = layout, topLeft = Offset(gx, y))
                }
            }
            is ThumbnailGutter.TaskMarker -> {
                val corner = CornerRadius(m.taskCornerRadiusPx)
                val accent =
                    if (gutter.isChecked) palette.taskCheckedColor else palette.taskUncheckedColor
                val topLeft = Offset(gx, y + m.taskTopPadPx)
                if (gutter.isChecked) {
                    drawRoundRect(
                        color = palette.taskCheckedColor,
                        topLeft = topLeft,
                        size = Size(m.taskBoxSizePx, m.taskBoxSizePx),
                        cornerRadius = corner,
                    )
                }
                drawRoundRect(
                    color = accent,
                    topLeft =
                        Offset(
                            topLeft.x + m.taskBorderPx / 2f,
                            topLeft.y + m.taskBorderPx / 2f,
                        ),
                    size =
                        Size(
                            (m.taskBoxSizePx - m.taskBorderPx).coerceAtLeast(0f),
                            (m.taskBoxSizePx - m.taskBorderPx).coerceAtLeast(0f),
                        ),
                    cornerRadius = corner,
                    style = Stroke(width = m.taskBorderPx),
                )
            }
            else -> Unit
        }
    }
}

private fun measureLeaf(
    prepared: PreparedThumbnailBlock,
    maxWidthPx: Int,
    context: ThumbnailRenderContext,
): MeasuredLeaf {
    val m = context.metrics
    val palette = context.palette
    val block = prepared.block
    return when (val kind = block.kind) {
        is MdBlockKind.HorizontalRule ->
            MeasuredLeaf(
                heightPx = m.hrPadVPx * 2f + m.hrHeightPx,
                textLayout = null,
                isCodeBlock = false,
                isHorizontalRule = true,
            )
        is MdBlockKind.CodeBlock -> {
            val innerMaxW = (maxWidthPx - m.codeHPadPx * 2f).roundToInt().coerceAtLeast(1)
            val layout =
                context.textMeasurer.measure(
                    text = block.plainText,
                    style = palette.codeStyle,
                    constraints = Constraints(maxWidth = innerMaxW),
                )
            MeasuredLeaf(
                heightPx = layout.size.height + m.codeVPadPx * 2f,
                textLayout = layout,
                isCodeBlock = true,
                isHorizontalRule = false,
            )
        }
        is MdBlockKind.Heading -> {
            val style = palette.headingStyle(kind.level)
            val layout = measureStyledText(prepared, style, maxWidthPx, context.textMeasurer)
            MeasuredLeaf(
                heightPx = layout.size.height.toFloat(),
                textLayout = layout,
                isCodeBlock = false,
                isHorizontalRule = false,
            )
        }
        else -> {
            val style =
                if (block.isQuoteOnly) palette.quoteParagraphStyle else palette.paragraphStyle
            val layout = measureStyledText(prepared, style, maxWidthPx, context.textMeasurer)
            MeasuredLeaf(
                heightPx = layout.size.height.toFloat(),
                textLayout = layout,
                isCodeBlock = false,
                isHorizontalRule = false,
            )
        }
    }
}

private fun measureStyledText(
    prepared: PreparedThumbnailBlock,
    style: androidx.compose.ui.text.TextStyle,
    maxWidthPx: Int,
    textMeasurer: TextMeasurer,
): TextLayoutResult {
    val constraints = Constraints(maxWidth = maxWidthPx.coerceAtLeast(1))
    val annotated = prepared.getOrBuildAnnotated()
    return if (annotated != null) {
        textMeasurer.measure(text = annotated, style = style, constraints = constraints)
    } else {
        textMeasurer.measure(
            text = prepared.block.plainText,
            style = style,
            constraints = constraints,
        )
    }
}

private fun DrawScope.drawLeaf(
    leaf: MeasuredLeaf,
    x: Float,
    y: Float,
    availableWidthPx: Float,
    context: ThumbnailRenderContext,
) {
    val m = context.metrics
    val palette = context.palette
    when {
        leaf.isHorizontalRule -> {
            drawRect(
                color = palette.hrColor,
                topLeft = Offset(x, y + m.hrPadVPx),
                size = Size(availableWidthPx, m.hrHeightPx),
            )
        }
        leaf.isCodeBlock -> {
            drawRoundRect(
                color = palette.codeBackgroundColor,
                topLeft = Offset(x, y),
                size = Size(availableWidthPx, leaf.heightPx),
                cornerRadius = CornerRadius(m.codeCornerRadiusPx),
            )
            leaf.textLayout?.let { layout ->
                context.recordLayout(layout)
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(x + m.codeHPadPx, y + m.codeVPadPx),
                )
            }
        }
        else -> {
            leaf.textLayout?.let { layout ->
                context.recordLayout(layout)
                drawText(textLayoutResult = layout, topLeft = Offset(x, y))
            }
        }
    }
}
