@file:Suppress("TooManyFunctions", "LargeClass")

package io.github.ptitjes.lava.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

public object EditorIcons {
    public val undo: ImageVector by lazy {
        ImageVector.Builder(
                name = "undo",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(7f, 19f)
                    verticalLineTo(17f)
                    horizontalLineToRelative(7.1f)
                    quadToRelative(1.57f, 0f, 2.74f, -1f)
                    reflectiveQuadTo(18f, 13.5f)
                    reflectiveQuadTo(16.84f, 11f)
                    reflectiveQuadTo(14.1f, 10f)
                    horizontalLineTo(7.8f)
                    lineToRelative(2.6f, 2.6f)
                    lineTo(9f, 14f)
                    lineTo(4f, 9f)
                    lineTo(9f, 4f)
                    lineToRelative(1.4f, 1.4f)
                    lineTo(7.8f, 8f)
                    horizontalLineToRelative(6.3f)
                    quadToRelative(2.43f, 0f, 4.16f, 1.57f)
                    reflectiveQuadTo(20f, 13.5f)
                    reflectiveQuadToRelative(-1.74f, 3.93f)
                    quadTo(16.53f, 19f, 14.1f, 19f)
                    horizontalLineTo(7f)
                    close()
                }
            }
            .build()
    }

    public val redo: ImageVector by lazy {
        ImageVector.Builder(
                name = "redo",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(9.9f, 19f)
                    quadTo(7.48f, 19f, 5.74f, 17.43f)
                    reflectiveQuadTo(4f, 13.5f)
                    reflectiveQuadTo(5.74f, 9.57f)
                    reflectiveQuadTo(9.9f, 8f)
                    horizontalLineToRelative(6.3f)
                    lineTo(13.6f, 5.4f)
                    lineTo(15f, 4f)
                    lineToRelative(5f, 5f)
                    lineToRelative(-5f, 5f)
                    lineTo(13.6f, 12.6f)
                    lineTo(16.2f, 10f)
                    horizontalLineTo(9.9f)
                    quadTo(8.33f, 10f, 7.16f, 11f)
                    reflectiveQuadTo(6f, 13.5f)
                    reflectiveQuadTo(7.16f, 16f)
                    reflectiveQuadTo(9.9f, 17f)
                    horizontalLineTo(17f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(9.9f)
                    close()
                }
            }
            .build()
    }

    public val link: ImageVector by lazy {
        ImageVector.Builder(
                name = "link",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(11f, 17f)
                    horizontalLineTo(7f)
                    quadTo(4.93f, 17f, 3.46f, 15.54f)
                    reflectiveQuadTo(2f, 12f)
                    quadTo(2f, 9.92f, 3.46f, 8.46f)
                    reflectiveQuadTo(7f, 7f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(9f)
                    horizontalLineTo(7f)
                    quadTo(5.75f, 9f, 4.88f, 9.88f)
                    reflectiveQuadTo(4f, 12f)
                    reflectiveQuadToRelative(0.88f, 2.13f)
                    reflectiveQuadTo(7f, 15f)
                    horizontalLineToRelative(4f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(8f, 13f)
                    verticalLineTo(11f)
                    horizontalLineToRelative(8f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(8f)
                    close()
                    moveToRelative(5f, 4f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(4f)
                    quadToRelative(1.25f, 0f, 2.13f, -0.88f)
                    reflectiveQuadTo(20f, 12f)
                    reflectiveQuadTo(19.13f, 9.88f)
                    reflectiveQuadTo(17f, 9f)
                    horizontalLineTo(13f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(4f)
                    quadToRelative(2.07f, 0f, 3.54f, 1.46f)
                    reflectiveQuadTo(22f, 12f)
                    reflectiveQuadToRelative(-1.46f, 3.54f)
                    reflectiveQuadTo(17f, 17f)
                    horizontalLineTo(13f)
                    close()
                }
            }
            .build()
    }

    public val formatClear: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_clear",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(13.2f, 10.35f)
                    lineTo(10.88f, 8.02f)
                    lineTo(7.85f, 5f)
                    horizontalLineTo(20f)
                    verticalLineTo(8f)
                    horizontalLineTo(14.2f)
                    lineToRelative(-1f, 2.35f)
                    close()
                    moveTo(19.8f, 22.6f)
                    lineTo(11.5f, 14.3f)
                    lineTo(9.5f, 19f)
                    horizontalLineTo(6.23f)
                    lineTo(9.2f, 12f)
                    lineTo(1.4f, 4.2f)
                    lineTo(2.8f, 2.8f)
                    lineTo(21.2f, 21.2f)
                    lineToRelative(-1.4f, 1.4f)
                    close()
                }
            }
            .build()
    }

    public val formatListBulleted: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_list_bulleted",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(9f, 19f)
                    verticalLineTo(17f)
                    horizontalLineTo(21f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(9f, 13f)
                    verticalLineTo(11f)
                    horizontalLineTo(21f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(9f, 7f)
                    verticalLineTo(5f)
                    horizontalLineTo(21f)
                    verticalLineTo(7f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(5f, 20f)
                    quadTo(4.18f, 20f, 3.59f, 19.41f)
                    reflectiveQuadTo(3f, 18f)
                    reflectiveQuadTo(3.59f, 16.59f)
                    reflectiveQuadTo(5f, 16f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(7f, 17.18f, 7f, 18f)
                    reflectiveQuadTo(6.41f, 19.41f)
                    reflectiveQuadTo(5f, 20f)
                    close()
                    moveTo(5f, 14f)
                    quadTo(4.18f, 14f, 3.59f, 13.41f)
                    reflectiveQuadTo(3f, 12f)
                    reflectiveQuadTo(3.59f, 10.59f)
                    reflectiveQuadTo(5f, 10f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(7f, 11.18f, 7f, 12f)
                    reflectiveQuadTo(6.41f, 13.41f)
                    reflectiveQuadTo(5f, 14f)
                    close()
                    moveTo(3.59f, 7.41f)
                    quadTo(3f, 6.82f, 3f, 6f)
                    reflectiveQuadTo(3.59f, 4.59f)
                    reflectiveQuadTo(5f, 4f)
                    reflectiveQuadTo(6.41f, 4.59f)
                    quadTo(7f, 5.18f, 7f, 6f)
                    reflectiveQuadTo(6.41f, 7.41f)
                    reflectiveQuadTo(5f, 8f)
                    reflectiveQuadTo(3.59f, 7.41f)
                    close()
                }
            }
            .build()
    }

    public val formatListNumbered: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_list_numbered",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 22f)
                    verticalLineTo(20.5f)
                    horizontalLineTo(5.5f)
                    verticalLineTo(19.75f)
                    horizontalLineTo(4f)
                    verticalLineToRelative(-1.5f)
                    horizontalLineTo(5.5f)
                    verticalLineTo(17.5f)
                    horizontalLineTo(3f)
                    verticalLineTo(16f)
                    horizontalLineTo(6f)
                    quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                    reflectiveQuadTo(7f, 17f)
                    verticalLineToRelative(1f)
                    quadToRelative(0f, 0.43f, -0.29f, 0.71f)
                    reflectiveQuadTo(6f, 19f)
                    quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                    reflectiveQuadTo(7f, 20f)
                    verticalLineToRelative(1f)
                    quadToRelative(0f, 0.43f, -0.29f, 0.71f)
                    reflectiveQuadTo(6f, 22f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 15f)
                    verticalLineTo(12.25f)
                    quadTo(3f, 11.83f, 3.29f, 11.54f)
                    reflectiveQuadTo(4f, 11.25f)
                    horizontalLineTo(5.5f)
                    verticalLineTo(10.5f)
                    horizontalLineTo(3f)
                    verticalLineTo(9f)
                    horizontalLineTo(6f)
                    quadTo(6.43f, 9f, 6.71f, 9.29f)
                    reflectiveQuadTo(7f, 10f)
                    verticalLineToRelative(1.75f)
                    quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                    reflectiveQuadTo(6f, 12.75f)
                    horizontalLineTo(4.5f)
                    verticalLineTo(13.5f)
                    horizontalLineTo(7f)
                    verticalLineTo(15f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(4.5f, 8f)
                    verticalLineTo(3.5f)
                    horizontalLineTo(3f)
                    verticalLineTo(2f)
                    horizontalLineTo(6f)
                    verticalLineTo(8f)
                    horizontalLineTo(4.5f)
                    close()
                    moveTo(9f, 19f)
                    verticalLineTo(17f)
                    horizontalLineTo(21f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(9f, 13f)
                    verticalLineTo(11f)
                    horizontalLineTo(21f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(9f, 7f)
                    verticalLineTo(5f)
                    horizontalLineTo(21f)
                    verticalLineTo(7f)
                    horizontalLineTo(9f)
                    close()
                }
            }
            .build()
    }

    public val checklist: ImageVector by lazy {
        ImageVector.Builder(
                name = "checklist",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5.55f, 19f)
                    lineTo(2f, 15.45f)
                    lineToRelative(1.4f, -1.4f)
                    lineToRelative(2.13f, 2.13f)
                    lineTo(9.78f, 11.93f)
                    lineToRelative(1.4f, 1.43f)
                    lineTo(5.55f, 19f)
                    close()
                    moveToRelative(0f, -8f)
                    lineTo(2f, 7.45f)
                    lineTo(3.4f, 6.05f)
                    lineTo(5.53f, 8.17f)
                    lineTo(9.78f, 3.92f)
                    lineToRelative(1.4f, 1.43f)
                    lineTo(5.55f, 11f)
                    close()
                    moveTo(13f, 17f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(9f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(13f)
                    close()
                    moveTo(13f, 9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(9f)
                    verticalLineTo(9f)
                    horizontalLineTo(13f)
                    close()
                }
            }
            .build()
    }

    public val formatQuote: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_quote",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5.7f, 18f)
                    lineTo(8f, 14f)
                    quadTo(6.35f, 14f, 5.18f, 12.83f)
                    reflectiveQuadTo(4f, 10f)
                    reflectiveQuadTo(5.18f, 7.18f)
                    reflectiveQuadTo(8f, 6f)
                    reflectiveQuadToRelative(2.83f, 1.18f)
                    reflectiveQuadTo(12f, 10f)
                    quadToRelative(0f, 0.57f, -0.14f, 1.06f)
                    reflectiveQuadTo(11.45f, 12f)
                    lineTo(8f, 18f)
                    horizontalLineTo(5.7f)
                    close()
                    moveToRelative(9f, 0f)
                    lineTo(17f, 14f)
                    quadToRelative(-1.65f, 0f, -2.82f, -1.18f)
                    reflectiveQuadTo(13f, 10f)
                    reflectiveQuadTo(14.18f, 7.18f)
                    reflectiveQuadTo(17f, 6f)
                    reflectiveQuadToRelative(2.83f, 1.18f)
                    reflectiveQuadTo(21f, 10f)
                    quadToRelative(0f, 0.57f, -0.14f, 1.06f)
                    reflectiveQuadTo(20.45f, 12f)
                    lineTo(17f, 18f)
                    horizontalLineTo(14.7f)
                    close()
                    moveTo(9.06f, 11.06f)
                    quadTo(9.5f, 10.63f, 9.5f, 10f)
                    reflectiveQuadTo(9.06f, 8.94f)
                    reflectiveQuadTo(8f, 8.5f)
                    reflectiveQuadTo(6.94f, 8.94f)
                    reflectiveQuadTo(6.5f, 10f)
                    reflectiveQuadToRelative(0.44f, 1.06f)
                    reflectiveQuadTo(8f, 11.5f)
                    reflectiveQuadTo(9.06f, 11.06f)
                    close()
                    moveToRelative(9f, 0f)
                    quadTo(18.5f, 10.63f, 18.5f, 10f)
                    reflectiveQuadTo(18.06f, 8.94f)
                    reflectiveQuadTo(17f, 8.5f)
                    reflectiveQuadTo(15.94f, 8.94f)
                    reflectiveQuadTo(15.5f, 10f)
                    reflectiveQuadToRelative(0.44f, 1.06f)
                    reflectiveQuadTo(17f, 11.5f)
                    reflectiveQuadToRelative(1.06f, -0.44f)
                    close()
                    moveTo(17f, 10f)
                    close()
                    moveTo(8f, 10f)
                    close()
                }
            }
            .build()
    }

    public val callout: ImageVector by lazy {
        ImageVector.Builder(
                name = "chat_bubble",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(2f, 22f)
                    verticalLineTo(4f)
                    quadTo(2f, 3.17f, 2.59f, 2.59f)
                    reflectiveQuadTo(4f, 2f)
                    horizontalLineTo(20f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(22f, 4f)
                    verticalLineTo(16f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 18f)
                    horizontalLineTo(6f)
                    lineTo(2f, 22f)
                    close()
                    moveTo(5.15f, 16f)
                    horizontalLineTo(20f)
                    verticalLineTo(4f)
                    horizontalLineTo(4f)
                    verticalLineTo(17.13f)
                    lineTo(5.15f, 16f)
                    close()
                    moveTo(4f, 16f)
                    verticalLineTo(4f)
                    verticalLineTo(16f)
                    close()
                }
            }
            .build()
    }

    public val code: ImageVector by lazy {
        ImageVector.Builder(
                name = "code",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(8f, 18f)
                    lineTo(2f, 12f)
                    lineTo(8f, 6f)
                    lineTo(9.43f, 7.43f)
                    lineToRelative(-4.6f, 4.6f)
                    lineTo(9.4f, 16.6f)
                    lineTo(8f, 18f)
                    close()
                    moveToRelative(8f, 0f)
                    lineTo(14.58f, 16.58f)
                    lineToRelative(4.6f, -4.6f)
                    lineTo(14.6f, 7.4f)
                    lineTo(16f, 6f)
                    lineToRelative(6f, 6f)
                    lineToRelative(-6f, 6f)
                    close()
                }
            }
            .build()
    }

    public val contentCut: ImageVector by lazy {
        ImageVector.Builder(
                name = "content_cut",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(19f, 21f)
                    lineTo(12f, 14f)
                    lineTo(9.65f, 16.35f)
                    quadToRelative(0.2f, 0.38f, 0.28f, 0.8f)
                    quadTo(10f, 17.58f, 10f, 18f)
                    quadToRelative(0f, 1.65f, -1.17f, 2.82f)
                    reflectiveQuadTo(6f, 22f)
                    reflectiveQuadTo(3.18f, 20.83f)
                    reflectiveQuadTo(2f, 18f)
                    reflectiveQuadTo(3.18f, 15.18f)
                    reflectiveQuadTo(6f, 14f)
                    quadToRelative(0.43f, 0f, 0.85f, 0.07f)
                    reflectiveQuadToRelative(0.8f, 0.28f)
                    lineTo(10f, 12f)
                    lineTo(7.65f, 9.65f)
                    quadTo(7.28f, 9.85f, 6.85f, 9.92f)
                    reflectiveQuadTo(6f, 10f)
                    quadTo(4.35f, 10f, 3.18f, 8.82f)
                    reflectiveQuadTo(2f, 6f)
                    reflectiveQuadTo(3.18f, 3.17f)
                    reflectiveQuadTo(6f, 2f)
                    reflectiveQuadTo(8.83f, 3.17f)
                    reflectiveQuadTo(10f, 6f)
                    quadTo(10f, 6.43f, 9.93f, 6.85f)
                    reflectiveQuadTo(9.65f, 7.65f)
                    lineTo(22f, 20f)
                    verticalLineToRelative(1f)
                    horizontalLineTo(19f)
                    close()
                    moveTo(15f, 11f)
                    lineTo(13f, 9f)
                    lineTo(19f, 3f)
                    horizontalLineToRelative(3f)
                    verticalLineTo(4f)
                    lineToRelative(-7f, 7f)
                    close()
                    moveTo(7.41f, 7.41f)
                    quadTo(8f, 6.82f, 8f, 6f)
                    reflectiveQuadTo(7.41f, 4.59f)
                    reflectiveQuadTo(6f, 4f)
                    reflectiveQuadTo(4.59f, 4.59f)
                    quadTo(4f, 5.18f, 4f, 6f)
                    reflectiveQuadTo(4.59f, 7.41f)
                    reflectiveQuadTo(6f, 8f)
                    quadTo(6.83f, 8f, 7.41f, 7.41f)
                    close()
                    moveToRelative(4.94f, 4.94f)
                    quadTo(12.5f, 12.2f, 12.5f, 12f)
                    reflectiveQuadTo(12.35f, 11.65f)
                    reflectiveQuadTo(12f, 11.5f)
                    reflectiveQuadToRelative(-0.35f, 0.15f)
                    reflectiveQuadTo(11.5f, 12f)
                    reflectiveQuadToRelative(0.15f, 0.35f)
                    reflectiveQuadTo(12f, 12.5f)
                    reflectiveQuadToRelative(0.35f, -0.15f)
                    close()
                    moveTo(7.41f, 19.41f)
                    quadTo(8f, 18.83f, 8f, 18f)
                    reflectiveQuadTo(7.41f, 16.59f)
                    reflectiveQuadTo(6f, 16f)
                    reflectiveQuadTo(4.59f, 16.59f)
                    quadTo(4f, 17.18f, 4f, 18f)
                    reflectiveQuadToRelative(0.59f, 1.41f)
                    reflectiveQuadTo(6f, 20f)
                    quadToRelative(0.83f, 0f, 1.41f, -0.59f)
                    close()
                }
            }
            .build()
    }

    public val contentCopy: ImageVector by lazy {
        ImageVector.Builder(
                name = "content_copy",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(9f, 18f)
                    quadTo(8.18f, 18f, 7.59f, 17.41f)
                    reflectiveQuadTo(7f, 16f)
                    verticalLineTo(4f)
                    quadTo(7f, 3.17f, 7.59f, 2.59f)
                    reflectiveQuadTo(9f, 2f)
                    horizontalLineToRelative(9f)
                    quadToRelative(0.82f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(20f, 4f)
                    verticalLineTo(16f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(18f, 18f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(9f, 16f)
                    horizontalLineToRelative(9f)
                    verticalLineTo(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(16f)
                    close()
                    moveTo(5f, 22f)
                    quadTo(4.18f, 22f, 3.59f, 21.41f)
                    reflectiveQuadTo(3f, 20f)
                    verticalLineTo(6f)
                    horizontalLineTo(5f)
                    verticalLineTo(20f)
                    horizontalLineTo(16f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(9f, 16f)
                    verticalLineTo(4f)
                    verticalLineTo(16f)
                    close()
                }
            }
            .build()
    }

    public val contentPaste: ImageVector by lazy {
        ImageVector.Builder(
                name = "content_paste",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5f, 21f)
                    quadTo(4.18f, 21f, 3.59f, 20.41f)
                    reflectiveQuadTo(3f, 19f)
                    verticalLineTo(5f)
                    quadTo(3f, 4.17f, 3.59f, 3.59f)
                    reflectiveQuadTo(5f, 3f)
                    horizontalLineTo(9.18f)
                    quadTo(9.45f, 2.13f, 10.25f, 1.56f)
                    reflectiveQuadTo(12f, 1f)
                    quadToRelative(1f, 0f, 1.79f, 0.56f)
                    reflectiveQuadTo(14.85f, 3f)
                    horizontalLineTo(19f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 5f)
                    verticalLineTo(19f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 21f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(5f, 19f)
                    horizontalLineTo(19f)
                    verticalLineTo(5f)
                    horizontalLineTo(17f)
                    verticalLineTo(8f)
                    horizontalLineTo(7f)
                    verticalLineTo(5f)
                    horizontalLineTo(5f)
                    verticalLineTo(19f)
                    close()
                    moveTo(12.71f, 4.71f)
                    quadTo(13f, 4.42f, 13f, 4f)
                    quadTo(13f, 3.57f, 12.71f, 3.29f)
                    reflectiveQuadTo(12f, 3f)
                    reflectiveQuadTo(11.29f, 3.29f)
                    reflectiveQuadTo(11f, 4f)
                    quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                    reflectiveQuadTo(12f, 5f)
                    reflectiveQuadTo(12.71f, 4.71f)
                    close()
                }
            }
            .build()
    }

    public val selectAll: ImageVector by lazy {
        ImageVector.Builder(
                name = "select_all",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(7f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(17f)
                    verticalLineTo(17f)
                    horizontalLineTo(7f)
                    close()
                    moveTo(9f, 15f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(9f)
                    horizontalLineTo(9f)
                    verticalLineToRelative(6f)
                    close()
                    moveTo(5f, 19f)
                    verticalLineToRelative(2f)
                    quadTo(4.18f, 21f, 3.59f, 20.41f)
                    reflectiveQuadTo(3f, 19f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(3f, 17f)
                    verticalLineTo(15f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 13f)
                    verticalLineTo(11f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 9f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineTo(9f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(5f, 5f)
                    horizontalLineTo(3f)
                    quadTo(3f, 4.17f, 3.59f, 3.59f)
                    reflectiveQuadTo(5f, 3f)
                    verticalLineTo(5f)
                    close()
                    moveTo(7f, 21f)
                    verticalLineTo(19f)
                    horizontalLineTo(9f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(7f)
                    close()
                    moveTo(7f, 5f)
                    verticalLineTo(3f)
                    horizontalLineTo(9f)
                    verticalLineTo(5f)
                    horizontalLineTo(7f)
                    close()
                    moveToRelative(4f, 16f)
                    verticalLineTo(19f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveTo(11f, 5f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(5f)
                    horizontalLineTo(11f)
                    close()
                    moveToRelative(4f, 16f)
                    verticalLineTo(19f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(15f)
                    close()
                    moveTo(15f, 5f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(5f)
                    horizontalLineTo(15f)
                    close()
                    moveToRelative(4f, 16f)
                    verticalLineTo(19f)
                    horizontalLineToRelative(2f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 21f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(19f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineTo(11f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(19f)
                    close()
                    moveTo(19f, 9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(9f)
                    horizontalLineTo(19f)
                    close()
                    moveTo(19f, 5f)
                    verticalLineTo(3f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 5f)
                    horizontalLineTo(19f)
                    close()
                }
            }
            .build()
    }

    public val edit: ImageVector by lazy {
        ImageVector.Builder(
                name = "edit",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5f, 19f)
                    horizontalLineTo(6.43f)
                    lineTo(16.2f, 9.23f)
                    lineTo(14.78f, 7.8f)
                    lineTo(5f, 17.58f)
                    verticalLineTo(19f)
                    close()
                    moveTo(3f, 21f)
                    verticalLineTo(16.75f)
                    lineTo(16.2f, 3.57f)
                    quadTo(16.5f, 3.3f, 16.86f, 3.15f)
                    reflectiveQuadTo(17.63f, 3f)
                    quadToRelative(0.4f, 0f, 0.78f, 0.15f)
                    reflectiveQuadTo(19.05f, 3.6f)
                    lineTo(20.43f, 5f)
                    quadToRelative(0.3f, 0.27f, 0.44f, 0.65f)
                    reflectiveQuadTo(21f, 6.4f)
                    quadToRelative(0f, 0.4f, -0.14f, 0.76f)
                    reflectiveQuadTo(20.43f, 7.82f)
                    lineTo(7.25f, 21f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(19f, 6.4f)
                    lineTo(17.6f, 5f)
                    lineTo(19f, 6.4f)
                    close()
                    moveTo(15.48f, 8.52f)
                    lineTo(14.78f, 7.8f)
                    lineTo(16.2f, 9.23f)
                    lineTo(15.48f, 8.52f)
                    close()
                }
            }
            .build()
    }

    public val visibility: ImageVector by lazy {
        ImageVector.Builder(
                name = "visibility",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(15.19f, 14.69f)
                    quadTo(16.5f, 13.38f, 16.5f, 11.5f)
                    reflectiveQuadTo(15.19f, 8.31f)
                    reflectiveQuadTo(12f, 7f)
                    reflectiveQuadTo(8.81f, 8.31f)
                    reflectiveQuadTo(7.5f, 11.5f)
                    reflectiveQuadToRelative(1.31f, 3.19f)
                    reflectiveQuadTo(12f, 16f)
                    reflectiveQuadToRelative(3.19f, -1.31f)
                    close()
                    moveToRelative(-5.1f, -1.28f)
                    quadTo(9.3f, 12.63f, 9.3f, 11.5f)
                    reflectiveQuadTo(10.09f, 9.59f)
                    reflectiveQuadTo(12f, 8.8f)
                    reflectiveQuadToRelative(1.91f, 0.79f)
                    quadToRelative(0.79f, 0.79f, 0.79f, 1.91f)
                    reflectiveQuadToRelative(-0.79f, 1.91f)
                    reflectiveQuadTo(12f, 14.2f)
                    reflectiveQuadTo(10.09f, 13.41f)
                    close()
                    moveTo(5.35f, 16.96f)
                    quadTo(2.35f, 14.93f, 1f, 11.5f)
                    quadTo(2.35f, 8.07f, 5.35f, 6.04f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadToRelative(6.65f, 2.04f)
                    reflectiveQuadTo(23f, 11.5f)
                    quadToRelative(-1.35f, 3.42f, -4.35f, 5.46f)
                    reflectiveQuadTo(12f, 19f)
                    reflectiveQuadTo(5.35f, 16.96f)
                    close()
                    moveTo(12f, 11.5f)
                    close()
                    moveToRelative(5.19f, 4.01f)
                    quadTo(19.55f, 14.02f, 20.8f, 11.5f)
                    quadTo(19.55f, 8.98f, 17.19f, 7.49f)
                    reflectiveQuadTo(12f, 6f)
                    quadTo(9.18f, 6f, 6.81f, 7.49f)
                    reflectiveQuadTo(3.2f, 11.5f)
                    quadToRelative(1.25f, 2.52f, 3.61f, 4.01f)
                    reflectiveQuadTo(12f, 17f)
                    reflectiveQuadToRelative(5.19f, -1.49f)
                    close()
                }
            }
            .build()
    }

    public val visibilityOff: ImageVector by lazy {
        ImageVector.Builder(
                name = "visibility_off",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(16.1f, 13.3f)
                    lineTo(14.65f, 11.85f)
                    quadToRelative(0.22f, -1.18f, -0.67f, -2.2f)
                    quadTo(13.08f, 8.63f, 11.65f, 8.85f)
                    lineTo(10.2f, 7.4f)
                    quadTo(10.63f, 7.2f, 11.06f, 7.1f)
                    reflectiveQuadTo(12f, 7f)
                    quadToRelative(1.88f, 0f, 3.19f, 1.31f)
                    reflectiveQuadTo(16.5f, 11.5f)
                    quadToRelative(0f, 0.5f, -0.1f, 0.94f)
                    reflectiveQuadTo(16.1f, 13.3f)
                    close()
                    moveToRelative(3.2f, 3.15f)
                    lineToRelative(-1.45f, -1.4f)
                    quadToRelative(0.95f, -0.72f, 1.69f, -1.59f)
                    reflectiveQuadTo(20.8f, 11.5f)
                    quadTo(19.55f, 8.98f, 17.21f, 7.49f)
                    reflectiveQuadTo(12f, 6f)
                    quadTo(11.28f, 6f, 10.58f, 6.1f)
                    reflectiveQuadTo(9.2f, 6.4f)
                    lineTo(7.65f, 4.85f)
                    quadTo(8.68f, 4.42f, 9.75f, 4.21f)
                    reflectiveQuadTo(12f, 4f)
                    quadToRelative(3.78f, 0f, 6.73f, 2.09f)
                    reflectiveQuadTo(23f, 11.5f)
                    quadToRelative(-0.57f, 1.47f, -1.51f, 2.74f)
                    reflectiveQuadTo(19.3f, 16.45f)
                    close()
                    moveToRelative(0.5f, 6.15f)
                    lineTo(15.6f, 18.45f)
                    quadToRelative(-0.88f, 0.28f, -1.76f, 0.41f)
                    reflectiveQuadTo(12f, 19f)
                    quadTo(8.23f, 19f, 5.28f, 16.91f)
                    reflectiveQuadTo(1f, 11.5f)
                    quadTo(1.53f, 10.17f, 2.33f, 9.04f)
                    reflectiveQuadTo(4.15f, 7f)
                    lineTo(1.4f, 4.2f)
                    lineTo(2.8f, 2.8f)
                    lineTo(21.2f, 21.2f)
                    lineToRelative(-1.4f, 1.4f)
                    close()
                    moveTo(5.55f, 8.4f)
                    quadTo(4.83f, 9.05f, 4.23f, 9.82f)
                    reflectiveQuadTo(3.2f, 11.5f)
                    quadToRelative(1.25f, 2.52f, 3.59f, 4.01f)
                    reflectiveQuadTo(12f, 17f)
                    quadToRelative(0.5f, 0f, 0.98f, -0.06f)
                    reflectiveQuadTo(13.95f, 16.8f)
                    lineToRelative(-0.9f, -0.95f)
                    quadToRelative(-0.28f, 0.07f, -0.53f, 0.11f)
                    reflectiveQuadTo(12f, 16f)
                    quadTo(10.13f, 16f, 8.81f, 14.69f)
                    reflectiveQuadTo(7.5f, 11.5f)
                    quadToRelative(0f, -0.28f, 0.04f, -0.53f)
                    reflectiveQuadTo(7.65f, 10.45f)
                    lineTo(5.55f, 8.4f)
                    close()
                    moveToRelative(7.98f, 2.33f)
                    close()
                    moveTo(9.75f, 12.6f)
                    close()
                }
            }
            .build()
    }

    public val groups: ImageVector by lazy {
        ImageVector.Builder(
                name = "groups",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(0f, 18f)
                    verticalLineTo(16.43f)
                    quadTo(0f, 15.35f, 1.1f, 14.68f)
                    reflectiveQuadTo(4f, 14f)
                    quadToRelative(0.33f, 0f, 0.63f, 0.01f)
                    reflectiveQuadTo(5.2f, 14.08f)
                    quadTo(4.85f, 14.6f, 4.68f, 15.18f)
                    reflectiveQuadTo(4.5f, 16.38f)
                    verticalLineTo(18f)
                    horizontalLineTo(0f)
                    close()
                    moveToRelative(6f, 0f)
                    verticalLineTo(16.38f)
                    quadToRelative(0f, -0.8f, 0.44f, -1.46f)
                    reflectiveQuadTo(7.68f, 13.75f)
                    reflectiveQuadTo(9.59f, 13f)
                    reflectiveQuadTo(12f, 12.75f)
                    quadToRelative(1.33f, 0f, 2.44f, 0.25f)
                    reflectiveQuadToRelative(1.91f, 0.75f)
                    reflectiveQuadToRelative(1.22f, 1.16f)
                    reflectiveQuadTo(18f, 16.38f)
                    verticalLineTo(18f)
                    horizontalLineTo(6f)
                    close()
                    moveToRelative(13.5f, 0f)
                    verticalLineTo(16.38f)
                    quadToRelative(0f, -0.65f, -0.16f, -1.22f)
                    reflectiveQuadTo(18.85f, 14.08f)
                    quadToRelative(0.27f, -0.05f, 0.56f, -0.06f)
                    reflectiveQuadTo(20f, 14f)
                    quadToRelative(1.8f, 0f, 2.9f, 0.66f)
                    reflectiveQuadTo(24f, 16.43f)
                    verticalLineTo(18f)
                    horizontalLineTo(19.5f)
                    close()
                    moveTo(8.13f, 16f)
                    horizontalLineTo(15.9f)
                    quadTo(15.65f, 15.5f, 14.51f, 15.13f)
                    reflectiveQuadTo(12f, 14.75f)
                    reflectiveQuadTo(9.49f, 15.13f)
                    reflectiveQuadTo(8.13f, 16f)
                    close()
                    moveTo(4f, 13f)
                    quadTo(3.18f, 13f, 2.59f, 12.41f)
                    reflectiveQuadTo(2f, 11f)
                    quadTo(2f, 10.15f, 2.59f, 9.57f)
                    reflectiveQuadTo(4f, 9f)
                    quadTo(4.85f, 9f, 5.43f, 9.57f)
                    reflectiveQuadTo(6f, 11f)
                    quadToRelative(0f, 0.82f, -0.57f, 1.41f)
                    reflectiveQuadTo(4f, 13f)
                    close()
                    moveToRelative(16f, 0f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(18f, 11f)
                    quadToRelative(0f, -0.85f, 0.59f, -1.43f)
                    reflectiveQuadTo(20f, 9f)
                    quadToRelative(0.85f, 0f, 1.43f, 0.57f)
                    reflectiveQuadTo(22f, 11f)
                    quadToRelative(0f, 0.82f, -0.57f, 1.41f)
                    reflectiveQuadTo(20f, 13f)
                    close()
                    moveTo(12f, 12f)
                    quadTo(10.75f, 12f, 9.88f, 11.13f)
                    reflectiveQuadTo(9f, 9f)
                    quadTo(9f, 7.72f, 9.88f, 6.86f)
                    reflectiveQuadTo(12f, 6f)
                    quadToRelative(1.28f, 0f, 2.14f, 0.86f)
                    quadTo(15f, 7.72f, 15f, 9f)
                    quadToRelative(0f, 1.25f, -0.86f, 2.13f)
                    reflectiveQuadTo(12f, 12f)
                    close()
                    moveToRelative(0f, -2f)
                    quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                    reflectiveQuadTo(13f, 9f)
                    quadTo(13f, 8.57f, 12.71f, 8.29f)
                    reflectiveQuadTo(12f, 8f)
                    reflectiveQuadTo(11.29f, 8.29f)
                    reflectiveQuadTo(11f, 9f)
                    quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                    reflectiveQuadTo(12f, 10f)
                    close()
                    moveToRelative(0.03f, 6f)
                    close()
                    moveTo(12f, 9f)
                    close()
                }
            }
            .build()
    }

    public val viewSidebar: ImageVector by lazy {
        ImageVector.Builder(
                name = "view_sidebar",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(4f, 20f)
                    quadTo(3.18f, 20f, 2.59f, 19.41f)
                    reflectiveQuadTo(2f, 18f)
                    verticalLineTo(6f)
                    quadTo(2f, 5.18f, 2.59f, 4.59f)
                    reflectiveQuadTo(4f, 4f)
                    horizontalLineTo(20f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(22f, 5.18f, 22f, 6f)
                    verticalLineTo(18f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 20f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(17.5f, 8.67f)
                    horizontalLineTo(20f)
                    verticalLineTo(6f)
                    horizontalLineTo(17.5f)
                    verticalLineTo(8.67f)
                    close()
                    moveToRelative(0f, 4.65f)
                    horizontalLineTo(20f)
                    verticalLineTo(10.68f)
                    horizontalLineTo(17.5f)
                    verticalLineToRelative(2.65f)
                    close()
                    moveTo(4f, 18f)
                    horizontalLineTo(15.5f)
                    verticalLineTo(6f)
                    horizontalLineTo(4f)
                    verticalLineTo(18f)
                    close()
                    moveToRelative(13.5f, 0f)
                    horizontalLineTo(20f)
                    verticalLineTo(15.33f)
                    horizontalLineTo(17.5f)
                    verticalLineTo(18f)
                    close()
                }
            }
            .build()
    }

    public val filterCenterFocus: ImageVector by lazy {
        ImageVector.Builder(
                name = "filter_center_focus",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(9.88f, 14.13f)
                    quadTo(9f, 13.25f, 9f, 12f)
                    reflectiveQuadTo(9.88f, 9.88f)
                    reflectiveQuadTo(12f, 9f)
                    reflectiveQuadToRelative(2.13f, 0.88f)
                    reflectiveQuadTo(15f, 12f)
                    reflectiveQuadToRelative(-0.88f, 2.13f)
                    reflectiveQuadTo(12f, 15f)
                    reflectiveQuadTo(9.88f, 14.13f)
                    close()
                    moveToRelative(2.84f, -1.41f)
                    quadTo(13f, 12.43f, 13f, 12f)
                    reflectiveQuadTo(12.71f, 11.29f)
                    reflectiveQuadTo(12f, 11f)
                    reflectiveQuadToRelative(-0.71f, 0.29f)
                    reflectiveQuadTo(11f, 12f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(12f, 13f)
                    reflectiveQuadToRelative(0.71f, -0.29f)
                    close()
                    moveTo(5f, 21f)
                    quadTo(4.18f, 21f, 3.59f, 20.41f)
                    reflectiveQuadTo(3f, 19f)
                    verticalLineTo(15f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(9f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(5f)
                    close()
                    moveToRelative(10f, 0f)
                    verticalLineTo(19f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(4f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 21f)
                    horizontalLineTo(15f)
                    close()
                    moveTo(3f, 9f)
                    verticalLineTo(5f)
                    quadTo(3f, 4.17f, 3.59f, 3.59f)
                    reflectiveQuadTo(5f, 3f)
                    horizontalLineTo(9f)
                    verticalLineTo(5f)
                    horizontalLineTo(5f)
                    verticalLineTo(9f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(19f, 9f)
                    verticalLineTo(5f)
                    horizontalLineTo(15f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(4f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 5f)
                    verticalLineTo(9f)
                    horizontalLineTo(19f)
                    close()
                }
            }
            .build()
    }

    public val formatBold: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_bold",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(6.8f, 19f)
                    verticalLineTo(5f)
                    horizontalLineToRelative(5.53f)
                    quadToRelative(1.63f, 0f, 3f, 1f)
                    reflectiveQuadTo(16.7f, 8.77f)
                    quadToRelative(0f, 1.28f, -0.57f, 1.96f)
                    reflectiveQuadToRelative(-1.07f, 0.99f)
                    quadToRelative(0.63f, 0.28f, 1.39f, 1.03f)
                    reflectiveQuadTo(17.2f, 15f)
                    quadToRelative(0f, 2.23f, -1.62f, 3.11f)
                    reflectiveQuadTo(12.53f, 19f)
                    horizontalLineTo(6.8f)
                    close()
                    moveTo(9.83f, 16.2f)
                    horizontalLineToRelative(2.6f)
                    quadToRelative(1.2f, 0f, 1.46f, -0.61f)
                    reflectiveQuadTo(14.15f, 14.7f)
                    reflectiveQuadTo(13.89f, 13.81f)
                    reflectiveQuadTo(12.35f, 13.2f)
                    horizontalLineTo(9.83f)
                    verticalLineToRelative(3f)
                    close()
                    moveToRelative(0f, -5.7f)
                    horizontalLineToRelative(2.32f)
                    quadToRelative(0.83f, 0f, 1.2f, -0.43f)
                    reflectiveQuadTo(13.73f, 9.13f)
                    quadToRelative(0f, -0.6f, -0.43f, -0.98f)
                    reflectiveQuadTo(12.2f, 7.77f)
                    horizontalLineTo(9.83f)
                    verticalLineTo(10.5f)
                    close()
                }
            }
            .build()
    }

    public val formatItalic: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_italic",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5f, 19f)
                    verticalLineTo(16.5f)
                    horizontalLineTo(9f)
                    lineToRelative(3f, -9f)
                    horizontalLineTo(8f)
                    verticalLineTo(5f)
                    horizontalLineTo(18f)
                    verticalLineTo(7.5f)
                    horizontalLineTo(14.5f)
                    lineToRelative(-3f, 9f)
                    horizontalLineTo(15f)
                    verticalLineTo(19f)
                    horizontalLineTo(5f)
                    close()
                }
            }
            .build()
    }

    public val formatUnderlined: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_underlined",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5f, 21f)
                    verticalLineTo(19f)
                    horizontalLineTo(19f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(8.08f, 15.43f)
                    quadTo(6.68f, 13.85f, 6.68f, 11.25f)
                    verticalLineTo(3f)
                    horizontalLineTo(9.25f)
                    verticalLineToRelative(8.4f)
                    quadToRelative(0f, 1.4f, 0.7f, 2.28f)
                    reflectiveQuadTo(12f, 14.55f)
                    reflectiveQuadToRelative(2.05f, -0.88f)
                    reflectiveQuadToRelative(0.7f, -2.28f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(2.57f)
                    verticalLineToRelative(8.25f)
                    quadToRelative(0f, 2.6f, -1.4f, 4.17f)
                    reflectiveQuadTo(12f, 17f)
                    reflectiveQuadTo(8.08f, 15.43f)
                    close()
                }
            }
            .build()
    }

    public val formatStrikethrough: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_strikethrough",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(2f, 14f)
                    verticalLineTo(12f)
                    horizontalLineTo(22f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(2f)
                    close()
                    moveToRelative(8.5f, -4f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineTo(4f)
                    horizontalLineTo(19f)
                    verticalLineTo(7f)
                    horizontalLineTo(13.5f)
                    verticalLineToRelative(3f)
                    horizontalLineToRelative(-3f)
                    close()
                    moveToRelative(0f, 10f)
                    verticalLineTo(16f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(4f)
                    horizontalLineToRelative(-3f)
                    close()
                }
            }
            .build()
    }

    public val formatH1: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_h1",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(5f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(7f)
                    verticalLineToRelative(4f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(17f)
                    horizontalLineTo(11f)
                    verticalLineTo(13f)
                    horizontalLineTo(7f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(5f)
                    close()
                    moveToRelative(12f, 0f)
                    verticalLineTo(9f)
                    horizontalLineTo(15f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(17f)
                    horizontalLineTo(17f)
                    close()
                }
            }
            .build()
    }

    public val formatH2: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_h2",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(17f)
                    horizontalLineTo(9f)
                    verticalLineTo(13f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(10f, 0f)
                    verticalLineTo(13f)
                    quadToRelative(0f, -0.83f, 0.59f, -1.41f)
                    reflectiveQuadTo(15f, 11f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(9f)
                    horizontalLineTo(13f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(6f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 9f)
                    verticalLineToRelative(2f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 13f)
                    horizontalLineTo(15f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(6f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(13f)
                    close()
                }
            }
            .build()
    }

    public val formatH3: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_h3",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(17f)
                    horizontalLineTo(9f)
                    verticalLineTo(13f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(10f, 0f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(13f)
                    horizontalLineTo(15f)
                    verticalLineTo(11f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(9f)
                    horizontalLineTo(13f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(6f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 9f)
                    verticalLineToRelative(6f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 17f)
                    horizontalLineTo(13f)
                    close()
                }
            }
            .build()
    }

    public val formatH4: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_h4",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(17f)
                    horizontalLineTo(9f)
                    verticalLineTo(13f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(15f, 0f)
                    verticalLineTo(14f)
                    horizontalLineTo(13f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(5f)
                    horizontalLineToRelative(3f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(5f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(20f)
                    verticalLineToRelative(3f)
                    horizontalLineTo(18f)
                    close()
                }
            }
            .build()
    }

    public val formatH5: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_h5",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(17f)
                    horizontalLineTo(9f)
                    verticalLineTo(13f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(10f, 0f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(13f)
                    horizontalLineTo(13f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(8f)
                    verticalLineTo(9f)
                    horizontalLineTo(15f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(4f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(21f, 12.18f, 21f, 13f)
                    verticalLineToRelative(2f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 17f)
                    horizontalLineTo(13f)
                    close()
                }
            }
            .build()
    }

    public val formatH6: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_h6",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 17f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(17f)
                    horizontalLineTo(9f)
                    verticalLineTo(13f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(12f, 0f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(13f, 15f)
                    verticalLineTo(9f)
                    quadTo(13f, 8.17f, 13.59f, 7.59f)
                    reflectiveQuadTo(15f, 7f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(9f)
                    horizontalLineTo(15f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(4f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(21f, 12.18f, 21f, 13f)
                    verticalLineToRelative(2f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 17f)
                    horizontalLineTo(15f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(13f)
                    horizontalLineTo(15f)
                    close()
                }
            }
            .build()
    }

    public val calloutInfo: ImageVector by lazy {
        ImageVector.Builder(
                name = "info",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(11f, 17f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(11f)
                    horizontalLineTo(11f)
                    verticalLineToRelative(6f)
                    close()
                    moveTo(12.71f, 8.71f)
                    quadTo(13f, 8.42f, 13f, 8f)
                    quadTo(13f, 7.57f, 12.71f, 7.29f)
                    reflectiveQuadTo(12f, 7f)
                    reflectiveQuadTo(11.29f, 7.29f)
                    reflectiveQuadTo(11f, 8f)
                    quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                    reflectiveQuadTo(12f, 9f)
                    reflectiveQuadTo(12.71f, 8.71f)
                    close()
                    moveTo(12f, 22f)
                    quadTo(9.93f, 22f, 8.1f, 21.21f)
                    quadTo(6.28f, 20.43f, 4.93f, 19.08f)
                    quadTo(3.58f, 17.73f, 2.79f, 15.9f)
                    reflectiveQuadTo(2f, 12f)
                    quadTo(2f, 9.92f, 2.79f, 8.1f)
                    quadTo(3.58f, 6.27f, 4.93f, 4.93f)
                    quadTo(6.28f, 3.57f, 8.1f, 2.79f)
                    quadTo(9.93f, 2f, 12f, 2f)
                    reflectiveQuadToRelative(3.9f, 0.79f)
                    reflectiveQuadToRelative(3.17f, 2.14f)
                    quadToRelative(1.35f, 1.35f, 2.14f, 3.17f)
                    quadTo(22f, 9.92f, 22f, 12f)
                    reflectiveQuadToRelative(-0.79f, 3.9f)
                    reflectiveQuadToRelative(-2.14f, 3.17f)
                    quadToRelative(-1.35f, 1.35f, -3.17f, 2.14f)
                    reflectiveQuadTo(12f, 22f)
                    close()
                    moveToRelative(0f, -2f)
                    quadToRelative(3.35f, 0f, 5.68f, -2.32f)
                    reflectiveQuadTo(20f, 12f)
                    reflectiveQuadTo(17.68f, 6.32f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadTo(6.33f, 6.32f)
                    reflectiveQuadTo(4f, 12f)
                    reflectiveQuadToRelative(2.33f, 5.68f)
                    reflectiveQuadTo(12f, 20f)
                    close()
                    moveToRelative(0f, -8f)
                    close()
                }
            }
            .build()
    }

    public val calloutTip: ImageVector by lazy {
        ImageVector.Builder(
                name = "lightbulb",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(10.59f, 21.41f)
                    quadTo(10f, 20.83f, 10f, 20f)
                    horizontalLineToRelative(4f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(12f, 22f)
                    reflectiveQuadTo(10.59f, 21.41f)
                    close()
                    moveTo(8f, 19f)
                    verticalLineTo(17f)
                    horizontalLineToRelative(8f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(8f)
                    close()
                    moveTo(8.25f, 16f)
                    quadTo(6.53f, 14.98f, 5.51f, 13.25f)
                    quadTo(4.5f, 11.52f, 4.5f, 9.5f)
                    quadTo(4.5f, 6.38f, 6.69f, 4.19f)
                    reflectiveQuadTo(12f, 2f)
                    reflectiveQuadToRelative(5.31f, 2.19f)
                    reflectiveQuadTo(19.5f, 9.5f)
                    quadToRelative(0f, 2.02f, -1.01f, 3.75f)
                    reflectiveQuadTo(15.75f, 16f)
                    horizontalLineTo(8.25f)
                    close()
                    moveToRelative(0.6f, -2f)
                    horizontalLineToRelative(6.3f)
                    quadToRelative(1.13f, -0.8f, 1.74f, -1.98f)
                    reflectiveQuadTo(17.5f, 9.5f)
                    quadToRelative(0f, -2.3f, -1.6f, -3.9f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadTo(8.1f, 5.6f)
                    reflectiveQuadTo(6.5f, 9.5f)
                    quadToRelative(0f, 1.35f, 0.61f, 2.52f)
                    reflectiveQuadTo(8.85f, 14f)
                    close()
                    moveTo(12f, 14f)
                    close()
                }
            }
            .build()
    }

    public val calloutWarning: ImageVector by lazy {
        ImageVector.Builder(
                name = "warning",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(1f, 21f)
                    lineTo(12f, 2f)
                    lineTo(23f, 21f)
                    horizontalLineTo(1f)
                    close()
                    moveTo(4.45f, 19f)
                    horizontalLineToRelative(15.1f)
                    lineTo(12f, 6f)
                    lineTo(4.45f, 19f)
                    close()
                    moveToRelative(8.26f, -1.29f)
                    quadTo(13f, 17.43f, 13f, 17f)
                    reflectiveQuadTo(12.71f, 16.29f)
                    reflectiveQuadTo(12f, 16f)
                    reflectiveQuadToRelative(-0.71f, 0.29f)
                    reflectiveQuadTo(11f, 17f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(12f, 18f)
                    reflectiveQuadToRelative(0.71f, -0.29f)
                    close()
                    moveTo(11f, 15f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(10f)
                    horizontalLineTo(11f)
                    verticalLineToRelative(5f)
                    close()
                    moveToRelative(1f, -2.5f)
                    close()
                }
            }
            .build()
    }

    public val calloutDanger: ImageVector by lazy {
        ImageVector.Builder(
                name = "dangerous",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(8.25f, 21f)
                    lineTo(3f, 15.75f)
                    verticalLineTo(8.25f)
                    lineTo(8.25f, 3f)
                    horizontalLineToRelative(7.5f)
                    lineTo(21f, 8.25f)
                    verticalLineToRelative(7.5f)
                    lineTo(15.75f, 21f)
                    horizontalLineTo(8.25f)
                    close()
                    moveToRelative(0.9f, -4.75f)
                    lineTo(12f, 13.4f)
                    lineToRelative(2.85f, 2.85f)
                    lineToRelative(1.4f, -1.4f)
                    lineTo(13.4f, 12f)
                    lineTo(16.25f, 9.15f)
                    lineToRelative(-1.4f, -1.4f)
                    lineTo(12f, 10.6f)
                    lineTo(9.15f, 7.75f)
                    lineToRelative(-1.4f, 1.4f)
                    lineTo(10.6f, 12f)
                    lineTo(7.75f, 14.85f)
                    lineToRelative(1.4f, 1.4f)
                    close()
                    moveTo(9.1f, 19f)
                    horizontalLineToRelative(5.8f)
                    lineTo(19f, 14.9f)
                    verticalLineTo(9.1f)
                    lineTo(14.9f, 5f)
                    horizontalLineTo(9.1f)
                    lineTo(5f, 9.1f)
                    verticalLineToRelative(5.8f)
                    lineTo(9.1f, 19f)
                    close()
                    moveTo(12f, 12f)
                    close()
                }
            }
            .build()
    }

    public val formatIndentIncrease: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_indent_increase",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 21f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(8f, -4f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(10f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(10f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(10f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveTo(3f, 5f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(0f, 11f)
                    verticalLineTo(8f)
                    lineToRelative(4f, 4f)
                    lineToRelative(-4f, 4f)
                    close()
                }
            }
            .build()
    }

    public val formatIndentDecrease: ImageVector by lazy {
        ImageVector.Builder(
                name = "format_indent_decrease",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 21f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(8f, -4f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(10f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(10f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveToRelative(0f, -4f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(10f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    close()
                    moveTo(3f, 5f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(4f, 11f)
                    lineToRelative(-4f, -4f)
                    lineToRelative(4f, -4f)
                    verticalLineToRelative(8f)
                    close()
                }
            }
            .build()
    }

    public val horizontalRule: ImageVector by lazy {
        ImageVector.Builder(
                name = "horizontal_rule",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(4f, 13f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(16f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(4f)
                    close()
                }
            }
            .build()
    }

    public val notes: ImageVector by lazy {
        ImageVector.Builder(
                name = "notes",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(3f, 18f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(12f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(0f, -5f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(0f, -5f)
                    verticalLineTo(6f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                }
            }
            .build()
    }

    public val formatHighlight: ImageVector by lazy {
        ImageVector.Builder(
                name = "ink_highlighter",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .apply {
                path(
                    fill = SolidColor(Color.Black),
                    fillAlpha = 1f,
                    stroke = null,
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Butt,
                    strokeLineJoin = StrokeJoin.Bevel,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(13.6f, 14f)
                    lineTo(11f, 11.4f)
                    lineToRelative(-5f, 5f)
                    lineTo(8.6f, 19f)
                    lineToRelative(5f, -5f)
                    close()
                    moveTo(12.43f, 9.98f)
                    lineToRelative(2.6f, 2.6f)
                    lineTo(20f, 7.6f)
                    lineTo(17.4f, 5f)
                    lineTo(12.43f, 9.98f)
                    close()
                    moveToRelative(-2.1f, -0.7f)
                    lineToRelative(5.4f, 5.4f)
                    lineTo(10f, 20.4f)
                    quadTo(9.4f, 21f, 8.6f, 21f)
                    reflectiveQuadTo(7.2f, 20.4f)
                    lineTo(7.15f, 20.35f)
                    lineTo(6.5f, 21f)
                    horizontalLineToRelative(-5f)
                    lineTo(4.65f, 17.85f)
                    lineTo(4.6f, 17.8f)
                    quadTo(4f, 17.2f, 4f, 16.4f)
                    reflectiveQuadTo(4.6f, 15f)
                    lineTo(10.33f, 9.27f)
                    close()
                    moveToRelative(0f, 0f)
                    lineTo(16f, 3.6f)
                    quadTo(16.6f, 3f, 17.4f, 3f)
                    reflectiveQuadToRelative(1.4f, 0.6f)
                    lineToRelative(2.6f, 2.6f)
                    quadTo(22f, 6.8f, 22f, 7.6f)
                    reflectiveQuadTo(21.4f, 9f)
                    lineToRelative(-5.68f, 5.67f)
                    lineToRelative(-5.4f, -5.4f)
                    close()
                }
            }
            .build()
    }
}
