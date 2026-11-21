package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

object TreeIcons {
    public val add: ImageVector by lazy {
        ImageVector.Builder(
                name = "add",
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
                    moveTo(11f, 13f)
                    horizontalLineTo(5f)
                    verticalLineTo(11f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(5f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(6f)
                    horizontalLineToRelative(6f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(13f)
                    verticalLineToRelative(6f)
                    horizontalLineTo(11f)
                    verticalLineTo(13f)
                    close()
                }
            }
            .build()
    }

    public val person: ImageVector by lazy {
        ImageVector.Builder(
                name = "person",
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
                    moveTo(9.18f, 10.83f)
                    quadTo(8f, 9.65f, 8f, 8f)
                    reflectiveQuadTo(9.18f, 5.18f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadToRelative(2.83f, 1.18f)
                    reflectiveQuadTo(16f, 8f)
                    reflectiveQuadToRelative(-1.17f, 2.82f)
                    reflectiveQuadTo(12f, 12f)
                    reflectiveQuadTo(9.18f, 10.83f)
                    close()
                    moveTo(4f, 20f)
                    verticalLineTo(17.2f)
                    quadTo(4f, 16.35f, 4.44f, 15.64f)
                    quadTo(4.88f, 14.93f, 5.6f, 14.55f)
                    quadTo(7.15f, 13.77f, 8.75f, 13.39f)
                    reflectiveQuadTo(12f, 13f)
                    reflectiveQuadToRelative(3.25f, 0.39f)
                    reflectiveQuadToRelative(3.15f, 1.16f)
                    quadToRelative(0.72f, 0.38f, 1.16f, 1.09f)
                    reflectiveQuadTo(20f, 17.2f)
                    verticalLineTo(20f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(6f, 18f)
                    horizontalLineTo(18f)
                    verticalLineTo(17.2f)
                    quadToRelative(0f, -0.27f, -0.14f, -0.5f)
                    quadTo(17.73f, 16.48f, 17.5f, 16.35f)
                    quadTo(16.15f, 15.68f, 14.78f, 15.34f)
                    reflectiveQuadTo(12f, 15f)
                    reflectiveQuadTo(9.23f, 15.34f)
                    reflectiveQuadTo(6.5f, 16.35f)
                    quadTo(6.28f, 16.48f, 6.14f, 16.7f)
                    quadTo(6f, 16.93f, 6f, 17.2f)
                    verticalLineTo(18f)
                    close()
                    moveTo(13.41f, 9.41f)
                    quadTo(14f, 8.82f, 14f, 8f)
                    reflectiveQuadTo(13.41f, 6.59f)
                    reflectiveQuadTo(12f, 6f)
                    reflectiveQuadTo(10.59f, 6.59f)
                    quadTo(10f, 7.18f, 10f, 8f)
                    reflectiveQuadToRelative(0.59f, 1.41f)
                    reflectiveQuadTo(12f, 10f)
                    reflectiveQuadTo(13.41f, 9.41f)
                    close()
                    moveTo(12f, 8f)
                    close()
                    moveToRelative(0f, 10f)
                    close()
                }
            }
            .build()
    }

    public val folderShared: ImageVector by lazy {
        ImageVector.Builder(
                name = "folder_shared",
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
                    horizontalLineToRelative(8f)
                    verticalLineTo(16.45f)
                    quadToRelative(0f, -1.13f, -1.1f, -1.79f)
                    reflectiveQuadTo(15f, 14f)
                    reflectiveQuadToRelative(-2.9f, 0.66f)
                    reflectiveQuadTo(11f, 16.45f)
                    verticalLineTo(17f)
                    close()
                    moveToRelative(5.41f, -4.59f)
                    quadTo(17f, 11.83f, 17f, 11f)
                    quadTo(17f, 10.17f, 16.41f, 9.59f)
                    reflectiveQuadTo(15f, 9f)
                    reflectiveQuadTo(13.59f, 9.59f)
                    reflectiveQuadTo(13f, 11f)
                    reflectiveQuadToRelative(0.59f, 1.41f)
                    reflectiveQuadTo(15f, 13f)
                    reflectiveQuadToRelative(1.41f, -0.59f)
                    close()
                    moveTo(4f, 20f)
                    quadTo(3.18f, 20f, 2.59f, 19.41f)
                    reflectiveQuadTo(2f, 18f)
                    verticalLineTo(6f)
                    quadTo(2f, 5.18f, 2.59f, 4.59f)
                    reflectiveQuadTo(4f, 4f)
                    horizontalLineToRelative(6f)
                    lineToRelative(2f, 2f)
                    horizontalLineToRelative(8f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(22f, 7.18f, 22f, 8f)
                    verticalLineTo(18f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 20f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(4f, 18f)
                    horizontalLineTo(20f)
                    verticalLineTo(8f)
                    horizontalLineTo(11.18f)
                    lineToRelative(-2f, -2f)
                    horizontalLineTo(4f)
                    verticalLineTo(18f)
                    close()
                    moveToRelative(0f, 0f)
                    verticalLineTo(6f)
                    verticalLineTo(8f)
                    verticalLineTo(18f)
                    close()
                }
            }
            .build()
    }

    public val folder: ImageVector by lazy {
        ImageVector.Builder(
                name = "folder",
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
                    horizontalLineToRelative(6f)
                    lineToRelative(2f, 2f)
                    horizontalLineToRelative(8f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(22f, 7.18f, 22f, 8f)
                    verticalLineTo(18f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 20f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(4f, 18f)
                    horizontalLineTo(20f)
                    verticalLineTo(8f)
                    horizontalLineTo(11.18f)
                    lineToRelative(-2f, -2f)
                    horizontalLineTo(4f)
                    verticalLineTo(18f)
                    close()
                    moveToRelative(0f, 0f)
                    verticalLineTo(6f)
                    verticalLineTo(8f)
                    verticalLineTo(18f)
                    close()
                }
            }
            .build()
    }

    public val description: ImageVector by lazy {
        ImageVector.Builder(
                name = "description",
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
                    horizontalLineToRelative(8f)
                    verticalLineTo(16f)
                    horizontalLineTo(8f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(8f, 14f)
                    horizontalLineToRelative(8f)
                    verticalLineTo(12f)
                    horizontalLineTo(8f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(6f, 22f)
                    quadTo(5.18f, 22f, 4.59f, 21.41f)
                    reflectiveQuadTo(4f, 20f)
                    verticalLineTo(4f)
                    quadTo(4f, 3.17f, 4.59f, 2.59f)
                    reflectiveQuadTo(6f, 2f)
                    horizontalLineToRelative(8f)
                    lineToRelative(6f, 6f)
                    verticalLineTo(20f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(18f, 22f)
                    horizontalLineTo(6f)
                    close()
                    moveTo(13f, 9f)
                    verticalLineTo(4f)
                    horizontalLineTo(6f)
                    verticalLineTo(20f)
                    horizontalLineTo(18f)
                    verticalLineTo(9f)
                    horizontalLineTo(13f)
                    close()
                    moveTo(6f, 4f)
                    verticalLineTo(9f)
                    verticalLineTo(4f)
                    verticalLineTo(9f)
                    verticalLineTo(20f)
                    verticalLineTo(4f)
                    close()
                }
            }
            .build()
    }

    public val markdown: ImageVector by lazy {
        ImageVector.Builder(
                name = "markdown",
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
                    moveTo(16f, 15f)
                    lineToRelative(3f, -3f)
                    lineTo(17.95f, 10.93f)
                    lineToRelative(-1.2f, 1.2f)
                    verticalLineTo(9f)
                    horizontalLineToRelative(-1.5f)
                    verticalLineToRelative(3.13f)
                    lineToRelative(-1.2f, -1.2f)
                    lineTo(13f, 12f)
                    lineToRelative(3f, 3f)
                    close()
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
                    moveTo(4f, 18f)
                    horizontalLineTo(20f)
                    verticalLineTo(6f)
                    horizontalLineTo(4f)
                    verticalLineTo(18f)
                    close()
                    moveToRelative(0f, 0f)
                    verticalLineTo(6f)
                    verticalLineTo(18f)
                    close()
                    moveTo(5.5f, 15f)
                    horizontalLineTo(7f)
                    verticalLineTo(10.5f)
                    horizontalLineTo(8f)
                    verticalLineToRelative(3f)
                    horizontalLineTo(9.5f)
                    verticalLineToRelative(-3f)
                    horizontalLineToRelative(1f)
                    verticalLineTo(15f)
                    horizontalLineTo(12f)
                    verticalLineTo(10f)
                    quadTo(12f, 9.57f, 11.71f, 9.29f)
                    reflectiveQuadTo(11f, 9f)
                    horizontalLineTo(6.5f)
                    quadTo(6.08f, 9f, 5.79f, 9.29f)
                    reflectiveQuadTo(5.5f, 10f)
                    verticalLineToRelative(5f)
                    close()
                }
            }
            .build()
    }

    public val markdownLd: ImageVector by lazy {
        ImageVector.Builder(
                name = "markdown_ld",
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
                    moveTo(3f, 19f)
                    verticalLineTo(5f)
                    horizontalLineTo(21f)
                    verticalLineTo(19f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(5f, 17f)
                    horizontalLineTo(19f)
                    verticalLineTo(7f)
                    horizontalLineTo(5f)
                    verticalLineTo(17f)
                    close()
                    moveTo(7f, 15f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(-4f)
                    lineToRelative(1.5f, 2f)
                    lineToRelative(1.5f, -2f)
                    verticalLineToRelative(4f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(-6f)
                    horizontalLineToRelative(-2f)
                    lineToRelative(-1.5f, 2f)
                    lineToRelative(-1.5f, -2f)
                    horizontalLineToRelative(-2f)
                    verticalLineToRelative(6f)
                    close()
                    moveTo(14f, 15f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(-2f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(-2f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(-2f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(17f, 12f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(-2f)
                    close()
                }
            }
            .build()
    }

    public val folderOpen: ImageVector by lazy {
        ImageVector.Builder(
                name = "folder_open",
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
                    horizontalLineToRelative(6f)
                    lineToRelative(2f, 2f)
                    horizontalLineToRelative(8f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(22f, 7.18f, 22f, 8f)
                    horizontalLineTo(11.18f)
                    lineToRelative(-2f, -2f)
                    horizontalLineTo(4f)
                    verticalLineTo(18f)
                    lineTo(6.4f, 10f)
                    horizontalLineTo(23.5f)
                    lineToRelative(-2.57f, 8.57f)
                    quadToRelative(-0.2f, 0.65f, -0.74f, 1.04f)
                    reflectiveQuadTo(19f, 20f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(6.1f, 18f)
                    horizontalLineTo(19f)
                    lineToRelative(1.8f, -6f)
                    horizontalLineTo(7.9f)
                    lineTo(6.1f, 18f)
                    close()
                    moveToRelative(0f, 0f)
                    lineTo(7.9f, 12f)
                    lineTo(6.1f, 18f)
                    close()
                    moveTo(4f, 8f)
                    verticalLineTo(6f)
                    verticalLineTo(8f)
                    close()
                }
            }
            .build()
    }

    public val shortcut: ImageVector by lazy {
        ImageVector.Builder(
                name = "shortcut",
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
                    moveTo(16f, 17f)
                    lineTo(14.58f, 15.6f)
                    lineTo(19.18f, 11f)
                    lineTo(14.58f, 6.4f)
                    lineTo(16f, 5f)
                    lineToRelative(6f, 6f)
                    lineToRelative(-6f, 6f)
                    close()
                    moveTo(2f, 19f)
                    verticalLineTo(15f)
                    quadTo(2f, 12.93f, 3.46f, 11.46f)
                    reflectiveQuadTo(7f, 10f)
                    horizontalLineToRelative(6.18f)
                    lineTo(9.58f, 6.4f)
                    lineTo(11f, 5f)
                    lineToRelative(6f, 6f)
                    lineToRelative(-6f, 6f)
                    lineTo(9.58f, 15.6f)
                    lineTo(13.18f, 12f)
                    horizontalLineTo(7f)
                    quadTo(5.75f, 12f, 4.88f, 12.88f)
                    reflectiveQuadTo(4f, 15f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(2f)
                    close()
                }
            }
            .build()
    }

    public val warning: ImageVector by lazy {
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

    public val pin: ImageVector by lazy {
        ImageVector.Builder(
                name = "push_pin",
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
                    moveTo(16f, 12f)
                    lineToRelative(2f, 2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(13f)
                    verticalLineToRelative(6f)
                    lineToRelative(-1f, 1f)
                    lineTo(11f, 22f)
                    verticalLineTo(16f)
                    horizontalLineTo(6f)
                    verticalLineTo(14f)
                    lineTo(8f, 12f)
                    verticalLineTo(5f)
                    horizontalLineTo(7f)
                    verticalLineTo(3f)
                    horizontalLineTo(17f)
                    verticalLineTo(5f)
                    horizontalLineTo(16f)
                    verticalLineToRelative(7f)
                    close()
                    moveTo(8.85f, 14f)
                    horizontalLineToRelative(6.3f)
                    lineTo(14f, 12.85f)
                    verticalLineTo(5f)
                    horizontalLineTo(10f)
                    verticalLineToRelative(7.85f)
                    lineTo(8.85f, 14f)
                    close()
                    moveTo(12f, 14f)
                    close()
                }
            }
            .build()
    }

    public val newDocument: ImageVector by lazy {
        ImageVector.Builder(
                name = "note_add",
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
                    moveTo(11f, 18f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(3f)
                    verticalLineTo(13f)
                    horizontalLineTo(13f)
                    verticalLineTo(10f)
                    horizontalLineTo(11f)
                    verticalLineToRelative(3f)
                    horizontalLineTo(8f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(3f)
                    close()
                    moveTo(6f, 22f)
                    quadTo(5.18f, 22f, 4.59f, 21.41f)
                    reflectiveQuadTo(4f, 20f)
                    verticalLineTo(4f)
                    quadTo(4f, 3.17f, 4.59f, 2.59f)
                    reflectiveQuadTo(6f, 2f)
                    horizontalLineToRelative(8f)
                    lineToRelative(6f, 6f)
                    verticalLineTo(20f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(18f, 22f)
                    horizontalLineTo(6f)
                    close()
                    moveTo(13f, 9f)
                    verticalLineTo(4f)
                    horizontalLineTo(6f)
                    verticalLineTo(20f)
                    horizontalLineTo(18f)
                    verticalLineTo(9f)
                    horizontalLineTo(13f)
                    close()
                    moveTo(6f, 4f)
                    verticalLineTo(9f)
                    verticalLineTo(4f)
                    verticalLineTo(9f)
                    verticalLineTo(20f)
                    verticalLineTo(4f)
                    close()
                }
            }
            .build()
    }

    public val newFolder: ImageVector by lazy {
        ImageVector.Builder(
                name = "create_new_folder",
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
                    moveTo(14f, 16f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(14f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(12f)
                    horizontalLineTo(16f)
                    verticalLineTo(10f)
                    horizontalLineTo(14f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(12f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(4f, 20f)
                    quadTo(3.18f, 20f, 2.59f, 19.41f)
                    reflectiveQuadTo(2f, 18f)
                    verticalLineTo(6f)
                    quadTo(2f, 5.18f, 2.59f, 4.59f)
                    reflectiveQuadTo(4f, 4f)
                    horizontalLineToRelative(6f)
                    lineToRelative(2f, 2f)
                    horizontalLineToRelative(8f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(22f, 7.18f, 22f, 8f)
                    verticalLineTo(18f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 20f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(4f, 18f)
                    horizontalLineTo(20f)
                    verticalLineTo(8f)
                    horizontalLineTo(11.18f)
                    lineToRelative(-2f, -2f)
                    horizontalLineTo(4f)
                    verticalLineTo(18f)
                    close()
                    moveToRelative(0f, 0f)
                    verticalLineTo(6f)
                    verticalLineTo(8f)
                    verticalLineTo(18f)
                    close()
                }
            }
            .build()
    }

    public val share: ImageVector by lazy {
        ImageVector.Builder(
                name = "share",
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
                    moveTo(17f, 22f)
                    quadToRelative(-1.25f, 0f, -2.13f, -0.88f)
                    reflectiveQuadTo(14f, 19f)
                    quadToRelative(0f, -0.15f, 0.08f, -0.7f)
                    lineTo(7.05f, 14.2f)
                    quadToRelative(-0.4f, 0.38f, -0.93f, 0.59f)
                    reflectiveQuadTo(5f, 15f)
                    quadTo(3.75f, 15f, 2.88f, 14.13f)
                    reflectiveQuadTo(2f, 12f)
                    reflectiveQuadTo(2.88f, 9.88f)
                    reflectiveQuadTo(5f, 9f)
                    quadTo(5.6f, 9f, 6.13f, 9.21f)
                    reflectiveQuadTo(7.05f, 9.8f)
                    lineTo(14.08f, 5.7f)
                    quadTo(14.03f, 5.52f, 14.01f, 5.36f)
                    reflectiveQuadTo(14f, 5f)
                    quadTo(14f, 3.75f, 14.88f, 2.88f)
                    reflectiveQuadTo(17f, 2f)
                    reflectiveQuadToRelative(2.13f, 0.88f)
                    reflectiveQuadTo(20f, 5f)
                    reflectiveQuadTo(19.13f, 7.13f)
                    reflectiveQuadTo(17f, 8f)
                    quadTo(16.4f, 8f, 15.88f, 7.79f)
                    reflectiveQuadTo(14.95f, 7.2f)
                    lineTo(7.93f, 11.3f)
                    quadToRelative(0.05f, 0.18f, 0.06f, 0.34f)
                    reflectiveQuadTo(8f, 12f)
                    reflectiveQuadTo(7.99f, 12.36f)
                    reflectiveQuadTo(7.93f, 12.7f)
                    lineToRelative(7.03f, 4.1f)
                    quadToRelative(0.4f, -0.38f, 0.92f, -0.59f)
                    reflectiveQuadTo(17f, 16f)
                    quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                    reflectiveQuadTo(20f, 19f)
                    reflectiveQuadToRelative(-0.88f, 2.13f)
                    reflectiveQuadTo(17f, 22f)
                    close()
                    moveToRelative(0f, -2f)
                    quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                    quadTo(18f, 19.43f, 18f, 19f)
                    reflectiveQuadTo(17.71f, 18.29f)
                    reflectiveQuadTo(17f, 18f)
                    reflectiveQuadToRelative(-0.71f, 0.29f)
                    reflectiveQuadTo(16f, 19f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(17f, 20f)
                    close()
                    moveTo(5f, 13f)
                    quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                    quadTo(6f, 12.43f, 6f, 12f)
                    reflectiveQuadTo(5.71f, 11.29f)
                    reflectiveQuadTo(5f, 11f)
                    quadTo(4.58f, 11f, 4.29f, 11.29f)
                    reflectiveQuadTo(4f, 12f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(5f, 13f)
                    close()
                    moveTo(17.71f, 5.71f)
                    quadTo(18f, 5.43f, 18f, 5f)
                    reflectiveQuadTo(17.71f, 4.29f)
                    reflectiveQuadTo(17f, 4f)
                    reflectiveQuadTo(16.29f, 4.29f)
                    reflectiveQuadTo(16f, 5f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(17f, 6f)
                    reflectiveQuadTo(17.71f, 5.71f)
                    close()
                    moveTo(17f, 19f)
                    close()
                    moveTo(5f, 12f)
                    close()
                    moveTo(17f, 5f)
                    close()
                }
            }
            .build()
    }

    public val moreActions: ImageVector by lazy {
        ImageVector.Builder(
                name = "more_horiz",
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
                    moveTo(6f, 14f)
                    quadTo(5.18f, 14f, 4.59f, 13.41f)
                    reflectiveQuadTo(4f, 12f)
                    reflectiveQuadTo(4.59f, 10.59f)
                    reflectiveQuadTo(6f, 10f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(8f, 11.18f, 8f, 12f)
                    reflectiveQuadTo(7.41f, 13.41f)
                    reflectiveQuadTo(6f, 14f)
                    close()
                    moveToRelative(6f, 0f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(10f, 12f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(12f, 10f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(14f, 11.18f, 14f, 12f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(12f, 14f)
                    close()
                    moveToRelative(6f, 0f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(16f, 12f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(18f, 10f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(20f, 11.18f, 20f, 12f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(18f, 14f)
                    close()
                }
            }
            .build()
    }

    public val chevronRight: ImageVector by lazy {
        ImageVector.Builder(
                name = "chevron_right",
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
                    moveTo(12.6f, 12f)
                    lineTo(8f, 7.4f)
                    lineTo(9.4f, 6f)
                    lineToRelative(6f, 6f)
                    lineToRelative(-6f, 6f)
                    lineTo(8f, 16.6f)
                    lineTo(12.6f, 12f)
                    close()
                }
            }
            .build()
    }

    public val chevronDown: ImageVector by lazy {
        ImageVector.Builder(
                name = "keyboard_arrow_down",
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
                    moveTo(12f, 15.4f)
                    lineTo(6f, 9.4f)
                    lineTo(7.4f, 8f)
                    lineTo(12f, 12.6f)
                    lineTo(16.6f, 8f)
                    lineTo(18f, 9.4f)
                    lineToRelative(-6f, 6f)
                    close()
                }
            }
            .build()
    }
}

@Composable
public fun TreeAddIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.add,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreePersonalRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.person,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeSharedRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folderShared,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folderShared,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folder,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderOpenIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folderOpen,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderClosedIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folder,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.description,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeDocumentAliasIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.shortcut,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeBrokenAliasWarningIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.warning,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeTextDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.description,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMarkdownDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.markdown,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMarkdownLdDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.markdownLd,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreePinIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    isSolid: Boolean = false,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.pin,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeInheritedPinIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.pin,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeNewDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.newDocument,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeNewFolderIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.newFolder,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeShareIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.share,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMoreActionsIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.moreActions,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ChevronRightIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.chevronRight,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ChevronDownIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.chevronDown,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
private fun TreeVectorIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
) {
    Image(
        painter = rememberVectorPainter(imageVector),
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = if (tint != Color.Unspecified) ColorFilter.tint(tint) else null,
    )
}
