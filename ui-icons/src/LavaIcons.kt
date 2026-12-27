@file:Suppress("TooManyFunctions", "LargeClass")

package io.github.ptitjes.lava.ui.icons

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

public object LavaIcons {
    public val explorer: ImageVector by lazy {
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

    public val outline: ImageVector by lazy {
        ImageVector.Builder(
                name = "toc",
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
                    moveTo(3f, 9f)
                    horizontalLineToRelative(14f)
                    verticalLineTo(7f)
                    horizontalLineTo(3f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(3f, 13f)
                    horizontalLineToRelative(14f)
                    verticalLineToRelative(-2f)
                    horizontalLineTo(3f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(3f, 17f)
                    horizontalLineToRelative(14f)
                    verticalLineToRelative(-2f)
                    horizontalLineTo(3f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(19f, 17f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(-2f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(19f, 7f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(-2f)
                    close()
                    moveTo(19f, 13f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(-2f)
                    horizontalLineToRelative(-2f)
                    verticalLineToRelative(2f)
                    close()
                }
            }
            .build()
    }

    public val search: ImageVector by lazy {
        ImageVector.Builder(
                name = "search",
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
                    moveTo(19.6f, 21f)
                    lineTo(13.3f, 14.7f)
                    quadToRelative(-0.75f, 0.6f, -1.72f, 0.95f)
                    reflectiveQuadTo(9.5f, 16f)
                    quadTo(6.78f, 16f, 4.89f, 14.11f)
                    quadTo(3f, 12.23f, 3f, 9.5f)
                    quadTo(3f, 6.77f, 4.89f, 4.89f)
                    reflectiveQuadTo(9.5f, 3f)
                    reflectiveQuadToRelative(4.61f, 1.89f)
                    reflectiveQuadTo(16f, 9.5f)
                    quadToRelative(0f, 1.1f, -0.35f, 2.07f)
                    reflectiveQuadTo(14.7f, 13.3f)
                    lineTo(21f, 19.6f)
                    lineTo(19.6f, 21f)
                    close()
                    moveTo(9.5f, 14f)
                    quadToRelative(1.88f, 0f, 3.19f, -1.31f)
                    reflectiveQuadTo(14f, 9.5f)
                    reflectiveQuadTo(12.69f, 6.31f)
                    reflectiveQuadTo(9.5f, 5f)
                    reflectiveQuadTo(6.31f, 6.31f)
                    reflectiveQuadTo(5f, 9.5f)
                    reflectiveQuadToRelative(1.31f, 3.19f)
                    reflectiveQuadTo(9.5f, 14f)
                    close()
                }
            }
            .build()
    }

    public val keyring: ImageVector by lazy {
        ImageVector.Builder(
                name = "key",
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
                    moveTo(5.59f, 13.41f)
                    quadTo(5f, 12.83f, 5f, 12f)
                    reflectiveQuadTo(5.59f, 10.59f)
                    reflectiveQuadTo(7f, 10f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(9f, 11.18f, 9f, 12f)
                    reflectiveQuadTo(8.41f, 13.41f)
                    quadTo(7.83f, 14f, 7f, 14f)
                    reflectiveQuadTo(5.59f, 13.41f)
                    close()
                    moveTo(7f, 18f)
                    quadTo(4.5f, 18f, 2.75f, 16.25f)
                    reflectiveQuadTo(1f, 12f)
                    reflectiveQuadTo(2.75f, 7.75f)
                    reflectiveQuadTo(7f, 6f)
                    quadToRelative(1.68f, 0f, 3.04f, 0.82f)
                    reflectiveQuadTo(12.2f, 9f)
                    horizontalLineTo(21f)
                    lineToRelative(3f, 3f)
                    lineToRelative(-4.5f, 4.5f)
                    lineTo(17.5f, 15f)
                    lineToRelative(-2f, 1.5f)
                    lineTo(13.38f, 15f)
                    horizontalLineTo(12.2f)
                    quadToRelative(-0.8f, 1.35f, -2.16f, 2.18f)
                    reflectiveQuadTo(7f, 18f)
                    close()
                    moveTo(7f, 16f)
                    quadToRelative(1.4f, 0f, 2.46f, -0.85f)
                    reflectiveQuadTo(10.88f, 13f)
                    horizontalLineTo(14f)
                    lineToRelative(1.45f, 1.02f)
                    lineTo(17.5f, 12.5f)
                    lineToRelative(1.78f, 1.38f)
                    lineTo(21.15f, 12f)
                    lineToRelative(-1f, -1f)
                    horizontalLineTo(10.88f)
                    quadTo(10.53f, 9.7f, 9.46f, 8.85f)
                    reflectiveQuadTo(7f, 8f)
                    quadTo(5.35f, 8f, 4.18f, 9.17f)
                    reflectiveQuadTo(3f, 12f)
                    reflectiveQuadToRelative(1.17f, 2.82f)
                    reflectiveQuadTo(7f, 16f)
                    close()
                }
            }
            .build()
    }

    public val backlinks: ImageVector by lazy {
        ImageVector.Builder(
                name = "hub",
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
                    moveTo(3.88f, 22.13f)
                    quadTo(3f, 21.25f, 3f, 20f)
                    reflectiveQuadTo(3.88f, 17.88f)
                    reflectiveQuadTo(6f, 17f)
                    quadToRelative(0.35f, 0f, 0.65f, 0.07f)
                    reflectiveQuadToRelative(0.58f, 0.2f)
                    lineTo(8.65f, 15.5f)
                    quadTo(7.95f, 14.73f, 7.68f, 13.75f)
                    quadTo(7.4f, 12.77f, 7.55f, 11.8f)
                    lineTo(5.53f, 11.13f)
                    quadToRelative(-0.42f, 0.63f, -1.08f, 1f)
                    reflectiveQuadTo(3f, 12.5f)
                    quadToRelative(-1.25f, 0f, -2.13f, -0.88f)
                    reflectiveQuadTo(0f, 9.5f)
                    reflectiveQuadTo(0.88f, 7.38f)
                    reflectiveQuadTo(3f, 6.5f)
                    reflectiveQuadTo(5.13f, 7.38f)
                    reflectiveQuadTo(6f, 9.5f)
                    quadTo(6f, 9.55f, 6f, 9.6f)
                    reflectiveQuadTo(6f, 9.7f)
                    lineToRelative(2.03f, 0.7f)
                    quadTo(8.53f, 9.5f, 9.36f, 8.88f)
                    reflectiveQuadToRelative(1.89f, -0.8f)
                    verticalLineTo(5.9f)
                    quadTo(10.28f, 5.63f, 9.64f, 4.84f)
                    reflectiveQuadTo(9f, 3f)
                    quadTo(9f, 1.75f, 9.88f, 0.88f)
                    reflectiveQuadTo(12f, 0f)
                    reflectiveQuadToRelative(2.13f, 0.88f)
                    reflectiveQuadTo(15f, 3f)
                    quadToRelative(0f, 1.05f, -0.65f, 1.84f)
                    reflectiveQuadTo(12.75f, 5.9f)
                    verticalLineTo(8.07f)
                    quadToRelative(1.05f, 0.18f, 1.89f, 0.8f)
                    reflectiveQuadToRelative(1.34f, 1.52f)
                    lineTo(18f, 9.7f)
                    quadTo(18f, 9.65f, 18f, 9.6f)
                    reflectiveQuadTo(18f, 9.5f)
                    quadTo(18f, 8.25f, 18.88f, 7.38f)
                    reflectiveQuadTo(21f, 6.5f)
                    reflectiveQuadToRelative(2.13f, 0.88f)
                    reflectiveQuadTo(24f, 9.5f)
                    reflectiveQuadToRelative(-0.88f, 2.13f)
                    reflectiveQuadTo(21f, 12.5f)
                    quadToRelative(-0.8f, 0f, -1.46f, -0.38f)
                    reflectiveQuadToRelative(-1.06f, -1f)
                    lineTo(16.45f, 11.8f)
                    quadToRelative(0.15f, 0.97f, -0.13f, 1.94f)
                    reflectiveQuadTo(15.35f, 15.5f)
                    lineToRelative(1.43f, 1.75f)
                    quadToRelative(0.27f, -0.13f, 0.57f, -0.19f)
                    reflectiveQuadTo(18f, 17f)
                    quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                    reflectiveQuadTo(21f, 20f)
                    reflectiveQuadToRelative(-0.88f, 2.13f)
                    reflectiveQuadTo(18f, 23f)
                    reflectiveQuadTo(15.88f, 22.13f)
                    reflectiveQuadTo(15f, 20f)
                    quadToRelative(0f, -0.5f, 0.16f, -0.96f)
                    reflectiveQuadTo(15.6f, 18.2f)
                    lineTo(14.18f, 16.43f)
                    quadTo(13.15f, 17f, 11.99f, 17f)
                    reflectiveQuadTo(9.8f, 16.43f)
                    lineTo(8.4f, 18.2f)
                    quadToRelative(0.28f, 0.38f, 0.44f, 0.84f)
                    reflectiveQuadTo(9f, 20f)
                    quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                    reflectiveQuadTo(6f, 23f)
                    reflectiveQuadTo(3.88f, 22.13f)
                    close()
                    moveTo(3f, 10.5f)
                    quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                    reflectiveQuadTo(4f, 9.5f)
                    quadTo(4f, 9.07f, 3.71f, 8.79f)
                    reflectiveQuadTo(3f, 8.5f)
                    reflectiveQuadTo(2.29f, 8.79f)
                    reflectiveQuadTo(2f, 9.5f)
                    quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                    reflectiveQuadTo(3f, 10.5f)
                    close()
                    moveTo(6.71f, 20.71f)
                    quadTo(7f, 20.43f, 7f, 20f)
                    reflectiveQuadTo(6.71f, 19.29f)
                    reflectiveQuadTo(6f, 19f)
                    quadTo(5.58f, 19f, 5.29f, 19.29f)
                    reflectiveQuadTo(5f, 20f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(6f, 21f)
                    reflectiveQuadTo(6.71f, 20.71f)
                    close()
                    moveToRelative(6f, -17f)
                    quadTo(13f, 3.42f, 13f, 3f)
                    quadTo(13f, 2.57f, 12.71f, 2.29f)
                    reflectiveQuadTo(12f, 2f)
                    reflectiveQuadTo(11.29f, 2.29f)
                    reflectiveQuadTo(11f, 3f)
                    quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadTo(12.71f, 3.71f)
                    close()
                    moveTo(12f, 15f)
                    quadToRelative(1.05f, 0f, 1.78f, -0.73f)
                    reflectiveQuadTo(14.5f, 12.5f)
                    reflectiveQuadTo(13.78f, 10.73f)
                    reflectiveQuadTo(12f, 10f)
                    reflectiveQuadToRelative(-1.77f, 0.72f)
                    reflectiveQuadTo(9.5f, 12.5f)
                    reflectiveQuadToRelative(0.73f, 1.77f)
                    reflectiveQuadTo(12f, 15f)
                    close()
                    moveToRelative(6.71f, 5.71f)
                    quadTo(19f, 20.43f, 19f, 20f)
                    reflectiveQuadTo(18.71f, 19.29f)
                    reflectiveQuadTo(18f, 19f)
                    reflectiveQuadToRelative(-0.71f, 0.29f)
                    reflectiveQuadTo(17f, 20f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(18f, 21f)
                    reflectiveQuadToRelative(0.71f, -0.29f)
                    close()
                    moveToRelative(3f, -10.5f)
                    quadTo(22f, 9.92f, 22f, 9.5f)
                    quadTo(22f, 9.07f, 21.71f, 8.79f)
                    reflectiveQuadTo(21f, 8.5f)
                    reflectiveQuadTo(20.29f, 8.79f)
                    reflectiveQuadTo(20f, 9.5f)
                    quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                    reflectiveQuadTo(21f, 10.5f)
                    quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                    close()
                    moveTo(12f, 3f)
                    close()
                    moveTo(3f, 9.5f)
                    close()
                    moveToRelative(9f, 3f)
                    close()
                    moveToRelative(9f, -3f)
                    close()
                    moveTo(6f, 20f)
                    close()
                    moveToRelative(12f, 0f)
                    close()
                }
            }
            .build()
    }

    public val moreVertical: ImageVector by lazy {
        ImageVector.Builder(
                name = "more_vert",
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
                    moveTo(12f, 20f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(10f, 18f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(12f, 16f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(14f, 17.18f, 14f, 18f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(12f, 20f)
                    close()
                    moveToRelative(0f, -6f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(10f, 12f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(12f, 10f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(14f, 11.18f, 14f, 12f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(12f, 14f)
                    close()
                    moveTo(12f, 8f)
                    quadTo(11.18f, 8f, 10.59f, 7.41f)
                    reflectiveQuadTo(10f, 6f)
                    reflectiveQuadTo(10.59f, 4.59f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    quadTo(14f, 5.18f, 14f, 6f)
                    reflectiveQuadTo(13.41f, 7.41f)
                    reflectiveQuadTo(12f, 8f)
                    close()
                }
            }
            .build()
    }

    public val settings: ImageVector by lazy {
        ImageVector.Builder(
                name = "settings",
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
                    moveTo(9.25f, 22f)
                    lineTo(8.85f, 18.8f)
                    quadTo(8.53f, 18.68f, 8.24f, 18.5f)
                    reflectiveQuadTo(7.68f, 18.13f)
                    lineTo(4.7f, 19.38f)
                    lineTo(1.95f, 14.63f)
                    lineTo(4.53f, 12.68f)
                    quadTo(4.5f, 12.5f, 4.5f, 12.34f)
                    quadToRelative(0f, -0.16f, 0f, -0.34f)
                    reflectiveQuadToRelative(0f, -0.34f)
                    reflectiveQuadTo(4.53f, 11.33f)
                    lineTo(1.95f, 9.38f)
                    lineTo(4.7f, 4.63f)
                    lineTo(7.68f, 5.88f)
                    quadTo(7.95f, 5.68f, 8.25f, 5.5f)
                    reflectiveQuadTo(8.85f, 5.2f)
                    lineTo(9.25f, 2f)
                    horizontalLineToRelative(5.5f)
                    lineToRelative(0.4f, 3.2f)
                    quadToRelative(0.33f, 0.13f, 0.61f, 0.3f)
                    reflectiveQuadToRelative(0.56f, 0.38f)
                    lineTo(19.3f, 4.63f)
                    lineToRelative(2.75f, 4.75f)
                    lineToRelative(-2.57f, 1.95f)
                    quadToRelative(0.02f, 0.18f, 0.02f, 0.34f)
                    reflectiveQuadToRelative(0f, 0.34f)
                    reflectiveQuadToRelative(0f, 0.34f)
                    reflectiveQuadToRelative(-0.05f, 0.34f)
                    lineToRelative(2.57f, 1.95f)
                    lineToRelative(-2.75f, 4.75f)
                    lineTo(16.33f, 18.13f)
                    quadToRelative(-0.27f, 0.2f, -0.57f, 0.38f)
                    reflectiveQuadToRelative(-0.6f, 0.3f)
                    lineTo(14.75f, 22f)
                    horizontalLineTo(9.25f)
                    close()
                    moveTo(11f, 20f)
                    horizontalLineToRelative(1.98f)
                    lineToRelative(0.35f, -2.65f)
                    quadToRelative(0.78f, -0.2f, 1.44f, -0.59f)
                    reflectiveQuadToRelative(1.21f, -0.94f)
                    lineToRelative(2.47f, 1.03f)
                    lineToRelative(0.98f, -1.7f)
                    lineTo(17.28f, 13.52f)
                    quadToRelative(0.13f, -0.35f, 0.17f, -0.74f)
                    reflectiveQuadTo(17.5f, 12f)
                    reflectiveQuadTo(17.45f, 11.21f)
                    quadTo(17.4f, 10.83f, 17.28f, 10.48f)
                    lineTo(19.43f, 8.85f)
                    lineTo(18.45f, 7.15f)
                    lineTo(15.98f, 8.2f)
                    quadTo(15.43f, 7.63f, 14.76f, 7.24f)
                    reflectiveQuadTo(13.33f, 6.65f)
                    lineTo(13f, 4f)
                    horizontalLineTo(11.03f)
                    lineTo(10.68f, 6.65f)
                    quadTo(9.9f, 6.85f, 9.24f, 7.24f)
                    reflectiveQuadTo(8.03f, 8.17f)
                    lineTo(5.55f, 7.15f)
                    lineTo(4.58f, 8.85f)
                    lineToRelative(2.15f, 1.6f)
                    quadTo(6.6f, 10.83f, 6.55f, 11.2f)
                    reflectiveQuadTo(6.5f, 12f)
                    quadToRelative(0f, 0.4f, 0.05f, 0.77f)
                    reflectiveQuadToRelative(0.17f, 0.75f)
                    lineTo(4.58f, 15.15f)
                    lineToRelative(0.98f, 1.7f)
                    lineTo(8.03f, 15.8f)
                    quadToRelative(0.55f, 0.58f, 1.21f, 0.96f)
                    reflectiveQuadToRelative(1.44f, 0.59f)
                    lineTo(11f, 20f)
                    close()
                    moveToRelative(1.05f, -4.5f)
                    quadToRelative(1.45f, 0f, 2.47f, -1.03f)
                    reflectiveQuadTo(15.55f, 12f)
                    reflectiveQuadTo(14.53f, 9.52f)
                    reflectiveQuadTo(12.05f, 8.5f)
                    quadToRelative(-1.47f, 0f, -2.49f, 1.02f)
                    reflectiveQuadTo(8.55f, 12f)
                    reflectiveQuadToRelative(1.01f, 2.47f)
                    reflectiveQuadToRelative(2.49f, 1.03f)
                    close()
                    moveTo(12f, 12f)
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

    public val sidebarToggle: ImageVector by lazy {
        ImageVector.Builder(
                name = "dock_to_left",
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
                    horizontalLineTo(19f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 5f)
                    verticalLineTo(19f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 21f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(16f, 19f)
                    horizontalLineToRelative(3f)
                    verticalLineTo(5f)
                    horizontalLineTo(16f)
                    verticalLineTo(19f)
                    close()
                    moveToRelative(-2f, 0f)
                    verticalLineTo(5f)
                    horizontalLineTo(5f)
                    verticalLineTo(19f)
                    horizontalLineToRelative(9f)
                    close()
                    moveToRelative(2f, 0f)
                    horizontalLineToRelative(3f)
                    horizontalLineTo(16f)
                    close()
                }
            }
            .build()
    }

    public val inspectorToggle: ImageVector by lazy {
        ImageVector.Builder(
                name = "dock_to_right",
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
                    horizontalLineTo(19f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(21f, 5f)
                    verticalLineTo(19f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 21f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(8f, 19f)
                    verticalLineTo(5f)
                    horizontalLineTo(5f)
                    verticalLineTo(19f)
                    horizontalLineTo(8f)
                    close()
                    moveToRelative(2f, 0f)
                    horizontalLineToRelative(9f)
                    verticalLineTo(5f)
                    horizontalLineTo(10f)
                    verticalLineTo(19f)
                    close()
                    moveTo(8f, 19f)
                    horizontalLineTo(5f)
                    horizontalLineTo(8f)
                    close()
                }
            }
            .build()
    }

    public val menu: ImageVector by lazy {
        ImageVector.Builder(
                name = "menu",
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
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(-2f)
                    horizontalLineTo(3f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(3f, 13f)
                    horizontalLineToRelative(18f)
                    verticalLineToRelative(-2f)
                    horizontalLineTo(3f)
                    verticalLineToRelative(2f)
                    close()
                    moveTo(3f, 6f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(18f)
                    verticalLineTo(6f)
                    horizontalLineTo(3f)
                    close()
                }
            }
            .build()
    }

    public val close: ImageVector by lazy {
        ImageVector.Builder(
                name = "close",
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
                    moveTo(6.4f, 19f)
                    lineTo(5f, 17.6f)
                    lineTo(10.6f, 12f)
                    lineTo(5f, 6.4f)
                    lineTo(6.4f, 5f)
                    lineTo(12f, 10.6f)
                    lineTo(17.6f, 5f)
                    lineTo(19f, 6.4f)
                    lineTo(13.4f, 12f)
                    lineTo(19f, 17.6f)
                    lineTo(17.6f, 19f)
                    lineTo(12f, 13.4f)
                    lineTo(6.4f, 19f)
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

    public val splitHorizontal: ImageVector by lazy {
        ImageVector.Builder(
                name = "vertical_split",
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
                    moveTo(3f, 15f)
                    verticalLineTo(13f)
                    horizontalLineToRelative(8f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveToRelative(0f, 4f)
                    verticalLineTo(17f)
                    horizontalLineToRelative(8f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 11f)
                    verticalLineTo(9f)
                    horizontalLineToRelative(8f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 7f)
                    verticalLineTo(5f)
                    horizontalLineToRelative(8f)
                    verticalLineTo(7f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(15f, 19f)
                    quadToRelative(-0.82f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(13f, 17f)
                    verticalLineTo(7f)
                    quadTo(13f, 6.18f, 13.59f, 5.59f)
                    reflectiveQuadTo(15f, 5f)
                    horizontalLineToRelative(4f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(21f, 6.18f, 21f, 7f)
                    verticalLineTo(17f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 19f)
                    horizontalLineTo(15f)
                    close()
                    moveToRelative(0f, -2f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(7f)
                    horizontalLineTo(15f)
                    verticalLineTo(17f)
                    close()
                    moveToRelative(2f, -5f)
                    close()
                }
            }
            .build()
    }

    public val splitVertical: ImageVector by lazy {
        ImageVector.Builder(
                name = "horizontal_split",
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
                    verticalLineTo(13f)
                    horizontalLineTo(21f)
                    verticalLineToRelative(6f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 11f)
                    verticalLineTo(9f)
                    horizontalLineTo(21f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(3f, 7f)
                    verticalLineTo(5f)
                    horizontalLineTo(21f)
                    verticalLineTo(7f)
                    horizontalLineTo(3f)
                    close()
                }
            }
            .build()
    }

    public val tearOff: ImageVector by lazy {
        ImageVector.Builder(
                name = "open_in_new",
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
                    horizontalLineToRelative(7f)
                    verticalLineTo(5f)
                    horizontalLineTo(5f)
                    verticalLineTo(19f)
                    horizontalLineTo(19f)
                    verticalLineTo(12f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(7f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(19f, 21f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(9.7f, 15.7f)
                    lineTo(8.3f, 14.3f)
                    lineTo(17.6f, 5f)
                    horizontalLineTo(14f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(7f)
                    verticalLineToRelative(7f)
                    horizontalLineTo(19f)
                    verticalLineTo(6.4f)
                    lineTo(9.7f, 15.7f)
                    close()
                }
            }
            .build()
    }

    public val qrCode: ImageVector by lazy {
        ImageVector.Builder(
                name = "qr_code_2",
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
                    moveTo(13f, 21f)
                    verticalLineTo(19f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(13f)
                    close()
                    moveTo(11f, 19f)
                    verticalLineTo(14f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(5f)
                    horizontalLineTo(11f)
                    close()
                    moveToRelative(8f, -3f)
                    verticalLineTo(12f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(4f)
                    horizontalLineTo(19f)
                    close()
                    moveTo(17f, 12f)
                    verticalLineTo(10f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(17f)
                    close()
                    moveTo(5f, 14f)
                    verticalLineTo(12f)
                    horizontalLineTo(7f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(5f)
                    close()
                    moveTo(3f, 12f)
                    verticalLineTo(10f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(12f, 5f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(5f)
                    horizontalLineTo(12f)
                    close()
                    moveTo(4.5f, 7.5f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(-3f)
                    horizontalLineToRelative(-3f)
                    verticalLineToRelative(3f)
                    close()
                    moveTo(3f, 9f)
                    verticalLineTo(3f)
                    horizontalLineTo(9f)
                    verticalLineTo(9f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(4.5f, 19.5f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(-3f)
                    horizontalLineToRelative(-3f)
                    verticalLineToRelative(3f)
                    close()
                    moveTo(3f, 21f)
                    verticalLineTo(15f)
                    horizontalLineTo(9f)
                    verticalLineToRelative(6f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(16.5f, 7.5f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(-3f)
                    horizontalLineToRelative(-3f)
                    verticalLineToRelative(3f)
                    close()
                    moveTo(15f, 9f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(9f)
                    horizontalLineTo(15f)
                    close()
                    moveToRelative(2f, 12f)
                    verticalLineTo(18f)
                    horizontalLineTo(15f)
                    verticalLineTo(16f)
                    horizontalLineToRelative(4f)
                    verticalLineToRelative(3f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(17f)
                    close()
                    moveTo(13f, 14f)
                    verticalLineTo(12f)
                    horizontalLineToRelative(4f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(13f)
                    close()
                    moveTo(9f, 14f)
                    verticalLineTo(12f)
                    horizontalLineTo(7f)
                    verticalLineTo(10f)
                    horizontalLineToRelative(6f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(11f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(9f)
                    close()
                    moveTo(10f, 9f)
                    verticalLineTo(5f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(7f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(9f)
                    horizontalLineTo(10f)
                    close()
                    moveTo(5.25f, 6.75f)
                    verticalLineTo(5.25f)
                    horizontalLineToRelative(1.5f)
                    verticalLineToRelative(1.5f)
                    horizontalLineTo(5.25f)
                    close()
                    moveToRelative(0f, 12f)
                    verticalLineToRelative(-1.5f)
                    horizontalLineToRelative(1.5f)
                    verticalLineToRelative(1.5f)
                    horizontalLineTo(5.25f)
                    close()
                    moveToRelative(12f, -12f)
                    verticalLineTo(5.25f)
                    horizontalLineToRelative(1.5f)
                    verticalLineToRelative(1.5f)
                    horizontalLineToRelative(-1.5f)
                    close()
                }
            }
            .build()
    }

    public val camera: ImageVector by lazy {
        ImageVector.Builder(
                name = "photo_camera",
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
                    moveTo(12f, 17.5f)
                    quadToRelative(1.88f, 0f, 3.19f, -1.31f)
                    reflectiveQuadTo(16.5f, 13f)
                    reflectiveQuadTo(15.19f, 9.81f)
                    reflectiveQuadTo(12f, 8.5f)
                    reflectiveQuadTo(8.81f, 9.81f)
                    reflectiveQuadTo(7.5f, 13f)
                    reflectiveQuadToRelative(1.31f, 3.19f)
                    reflectiveQuadTo(12f, 17.5f)
                    close()
                    moveToRelative(0f, -2f)
                    quadToRelative(-1.05f, 0f, -1.77f, -0.72f)
                    reflectiveQuadTo(9.5f, 13f)
                    reflectiveQuadToRelative(0.73f, -1.78f)
                    reflectiveQuadTo(12f, 10.5f)
                    reflectiveQuadToRelative(1.78f, 0.72f)
                    reflectiveQuadTo(14.5f, 13f)
                    reflectiveQuadToRelative(-0.72f, 1.78f)
                    reflectiveQuadTo(12f, 15.5f)
                    close()
                    moveTo(4f, 21f)
                    quadTo(3.18f, 21f, 2.59f, 20.41f)
                    reflectiveQuadTo(2f, 19f)
                    verticalLineTo(7f)
                    quadTo(2f, 6.18f, 2.59f, 5.59f)
                    reflectiveQuadTo(4f, 5f)
                    horizontalLineTo(7.15f)
                    lineTo(9f, 3f)
                    horizontalLineToRelative(6f)
                    lineToRelative(1.85f, 2f)
                    horizontalLineTo(20f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    quadTo(22f, 6.18f, 22f, 7f)
                    verticalLineTo(19f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 21f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(4f, 19f)
                    horizontalLineTo(20f)
                    verticalLineTo(7f)
                    horizontalLineTo(15.95f)
                    lineTo(14.13f, 5f)
                    horizontalLineTo(9.88f)
                    lineTo(8.05f, 7f)
                    horizontalLineTo(4f)
                    verticalLineTo(19f)
                    close()
                    moveToRelative(8f, -6f)
                    close()
                }
            }
            .build()
    }

    public val torch: ImageVector by lazy {
        ImageVector.Builder(
                name = "flashlight_on",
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
                    moveTo(8f, 22f)
                    verticalLineTo(11f)
                    lineTo(6f, 8f)
                    verticalLineTo(2f)
                    horizontalLineTo(18f)
                    verticalLineTo(8f)
                    lineToRelative(-2f, 3f)
                    verticalLineTo(22f)
                    horizontalLineTo(8f)
                    close()
                    moveToRelative(2.94f, -6.94f)
                    quadTo(10.5f, 14.63f, 10.5f, 14f)
                    reflectiveQuadToRelative(0.44f, -1.06f)
                    reflectiveQuadTo(12f, 12.5f)
                    reflectiveQuadToRelative(1.06f, 0.44f)
                    reflectiveQuadTo(13.5f, 14f)
                    reflectiveQuadToRelative(-0.44f, 1.06f)
                    reflectiveQuadTo(12f, 15.5f)
                    reflectiveQuadTo(10.94f, 15.06f)
                    close()
                    moveTo(8f, 5f)
                    horizontalLineToRelative(8f)
                    verticalLineTo(4f)
                    horizontalLineTo(8f)
                    verticalLineTo(5f)
                    close()
                    moveToRelative(8f, 2f)
                    horizontalLineTo(8f)
                    verticalLineTo(7.4f)
                    lineToRelative(2f, 3f)
                    verticalLineTo(20f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(10.4f)
                    lineToRelative(2f, -3f)
                    verticalLineTo(7f)
                    close()
                    moveToRelative(-4f, 5f)
                    close()
                }
            }
            .build()
    }

    public val deviceLaptop: ImageVector by lazy {
        ImageVector.Builder(
                name = "laptop",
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
                    verticalLineTo(19f)
                    horizontalLineTo(23f)
                    verticalLineToRelative(2f)
                    horizontalLineTo(1f)
                    close()
                    moveTo(4f, 18f)
                    quadTo(3.18f, 18f, 2.59f, 17.41f)
                    reflectiveQuadTo(2f, 16f)
                    verticalLineTo(5f)
                    quadTo(2f, 4.17f, 2.59f, 3.59f)
                    reflectiveQuadTo(4f, 3f)
                    horizontalLineTo(20f)
                    quadToRelative(0.83f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(22f, 5f)
                    verticalLineTo(16f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(20f, 18f)
                    horizontalLineTo(4f)
                    close()
                    moveTo(4f, 16f)
                    horizontalLineTo(20f)
                    verticalLineTo(5f)
                    horizontalLineTo(4f)
                    verticalLineTo(16f)
                    close()
                    moveToRelative(0f, 0f)
                    verticalLineTo(5f)
                    verticalLineTo(16f)
                    close()
                }
            }
            .build()
    }

    public val devicePhone: ImageVector by lazy {
        ImageVector.Builder(
                name = "smartphone",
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
                    moveTo(7f, 23f)
                    quadTo(6.18f, 23f, 5.59f, 22.41f)
                    reflectiveQuadTo(5f, 21f)
                    verticalLineTo(3f)
                    quadTo(5f, 2.17f, 5.59f, 1.59f)
                    reflectiveQuadTo(7f, 1f)
                    horizontalLineTo(17f)
                    quadToRelative(0.82f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(19f, 3f)
                    verticalLineTo(6.1f)
                    quadToRelative(0.45f, 0.18f, 0.73f, 0.55f)
                    reflectiveQuadTo(20f, 7.5f)
                    verticalLineToRelative(2f)
                    quadToRelative(0f, 0.47f, -0.27f, 0.85f)
                    reflectiveQuadTo(19f, 10.9f)
                    verticalLineTo(21f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(17f, 23f)
                    horizontalLineTo(7f)
                    close()
                    moveTo(7f, 21f)
                    horizontalLineTo(17f)
                    verticalLineTo(3f)
                    horizontalLineTo(7f)
                    verticalLineTo(21f)
                    close()
                    moveToRelative(0f, 0f)
                    verticalLineTo(3f)
                    verticalLineTo(21f)
                    close()
                    moveTo(12.71f, 5.71f)
                    quadTo(13f, 5.43f, 13f, 5f)
                    reflectiveQuadTo(12.71f, 4.29f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadTo(11.29f, 4.29f)
                    reflectiveQuadTo(11f, 5f)
                    reflectiveQuadToRelative(0.29f, 0.71f)
                    reflectiveQuadTo(12f, 6f)
                    reflectiveQuadTo(12.71f, 5.71f)
                    close()
                }
            }
            .build()
    }

    public val trash: ImageVector by lazy {
        ImageVector.Builder(
                name = "delete",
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
                    moveTo(7f, 21f)
                    quadTo(6.18f, 21f, 5.59f, 20.41f)
                    reflectiveQuadTo(5f, 19f)
                    verticalLineTo(6f)
                    horizontalLineTo(4f)
                    verticalLineTo(4f)
                    horizontalLineTo(9f)
                    verticalLineTo(3f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(4f)
                    horizontalLineToRelative(5f)
                    verticalLineTo(6f)
                    horizontalLineTo(19f)
                    verticalLineTo(19f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(17f, 21f)
                    horizontalLineTo(7f)
                    close()
                    moveTo(17f, 6f)
                    horizontalLineTo(7f)
                    verticalLineTo(19f)
                    horizontalLineTo(17f)
                    verticalLineTo(6f)
                    close()
                    moveTo(9f, 17f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(8f)
                    horizontalLineTo(9f)
                    verticalLineToRelative(9f)
                    close()
                    moveToRelative(4f, 0f)
                    horizontalLineToRelative(2f)
                    verticalLineTo(8f)
                    horizontalLineTo(13f)
                    verticalLineToRelative(9f)
                    close()
                    moveTo(7f, 6f)
                    verticalLineTo(19f)
                    verticalLineTo(6f)
                    close()
                }
            }
            .build()
    }

    public val shieldCheck: ImageVector by lazy {
        ImageVector.Builder(
                name = "verified_user",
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
                    moveTo(10.95f, 15.55f)
                    lineTo(16.6f, 9.9f)
                    lineTo(15.18f, 8.48f)
                    lineTo(10.95f, 12.7f)
                    lineTo(8.85f, 10.6f)
                    lineTo(7.43f, 12.02f)
                    lineToRelative(3.53f, 3.53f)
                    close()
                    moveTo(12f, 22f)
                    quadTo(8.53f, 21.13f, 6.26f, 18.01f)
                    reflectiveQuadTo(4f, 11.1f)
                    verticalLineTo(5f)
                    lineTo(12f, 2f)
                    lineToRelative(8f, 3f)
                    verticalLineToRelative(6.1f)
                    quadToRelative(0f, 3.8f, -2.26f, 6.91f)
                    reflectiveQuadTo(12f, 22f)
                    close()
                    moveToRelative(0f, -2.1f)
                    quadToRelative(2.6f, -0.82f, 4.3f, -3.3f)
                    reflectiveQuadTo(18f, 11.1f)
                    verticalLineTo(6.38f)
                    lineTo(12f, 4.13f)
                    lineTo(6f, 6.38f)
                    verticalLineTo(11.1f)
                    quadToRelative(0f, 3.03f, 1.7f, 5.5f)
                    reflectiveQuadTo(12f, 19.9f)
                    close()
                    moveTo(12f, 12f)
                    close()
                }
            }
            .build()
    }

    public val network: ImageVector by lazy {
        ImageVector.Builder(
                name = "lan",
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
                    verticalLineTo(15f)
                    horizontalLineTo(6f)
                    verticalLineTo(11f)
                    horizontalLineToRelative(5f)
                    verticalLineTo(9f)
                    horizontalLineTo(8f)
                    verticalLineTo(2f)
                    horizontalLineToRelative(8f)
                    verticalLineTo(9f)
                    horizontalLineTo(13f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(5f)
                    verticalLineToRelative(4f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(7f)
                    horizontalLineTo(13f)
                    verticalLineTo(15f)
                    horizontalLineToRelative(3f)
                    verticalLineTo(13f)
                    horizontalLineTo(8f)
                    verticalLineToRelative(2f)
                    horizontalLineToRelative(3f)
                    verticalLineToRelative(7f)
                    horizontalLineTo(3f)
                    close()
                    moveTo(10f, 7f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(4f)
                    horizontalLineTo(10f)
                    verticalLineTo(7f)
                    close()
                    moveTo(5f, 20f)
                    horizontalLineTo(9f)
                    verticalLineTo(17f)
                    horizontalLineTo(5f)
                    verticalLineToRelative(3f)
                    close()
                    moveToRelative(10f, 0f)
                    horizontalLineToRelative(4f)
                    verticalLineTo(17f)
                    horizontalLineTo(15f)
                    verticalLineToRelative(3f)
                    close()
                    moveTo(12f, 7f)
                    close()
                    moveTo(9f, 17f)
                    close()
                    moveToRelative(6f, 0f)
                    close()
                }
            }
            .build()
    }

    public val refresh: ImageVector by lazy {
        ImageVector.Builder(
                name = "refresh",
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
                    moveTo(12f, 20f)
                    quadTo(8.65f, 20f, 6.33f, 17.68f)
                    reflectiveQuadTo(4f, 12f)
                    reflectiveQuadTo(6.33f, 6.32f)
                    reflectiveQuadTo(12f, 4f)
                    quadToRelative(1.73f, 0f, 3.3f, 0.71f)
                    quadTo(16.88f, 5.43f, 18f, 6.75f)
                    verticalLineTo(4f)
                    horizontalLineToRelative(2f)
                    verticalLineToRelative(7f)
                    horizontalLineTo(13f)
                    verticalLineTo(9f)
                    horizontalLineToRelative(4.2f)
                    quadTo(16.4f, 7.6f, 15.01f, 6.8f)
                    reflectiveQuadTo(12f, 6f)
                    quadTo(9.5f, 6f, 7.75f, 7.75f)
                    reflectiveQuadTo(6f, 12f)
                    reflectiveQuadToRelative(1.75f, 4.25f)
                    reflectiveQuadTo(12f, 18f)
                    quadToRelative(1.93f, 0f, 3.48f, -1.1f)
                    reflectiveQuadTo(17.65f, 14f)
                    horizontalLineToRelative(2.1f)
                    quadToRelative(-0.7f, 2.65f, -2.85f, 4.32f)
                    reflectiveQuadTo(12f, 20f)
                    close()
                }
            }
            .build()
    }

    public val moreVert: ImageVector by lazy {
        ImageVector.Builder(
                name = "more_vert",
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
                    moveTo(12f, 20f)
                    quadToRelative(-0.83f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(10f, 18f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(12f, 16f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    reflectiveQuadTo(14f, 18f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(12f, 20f)
                    close()
                    moveTo(12f, 14f)
                    quadToRelative(-0.83f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(10f, 12f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(12f, 10f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    reflectiveQuadTo(14f, 12f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(12f, 14f)
                    close()
                    moveTo(12f, 8f)
                    quadToRelative(-0.83f, 0f, -1.41f, -0.59f)
                    reflectiveQuadTo(10f, 6f)
                    reflectiveQuadToRelative(0.59f, -1.41f)
                    reflectiveQuadTo(12f, 4f)
                    reflectiveQuadToRelative(1.41f, 0.59f)
                    reflectiveQuadTo(14f, 6f)
                    reflectiveQuadToRelative(-0.59f, 1.41f)
                    reflectiveQuadTo(12f, 8f)
                    close()
                }
            }
            .build()
    }

    public val chevronLeft: ImageVector by lazy {
        ImageVector.Builder(
                name = "chevron_left",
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
                    moveTo(14f, 18f)
                    lineTo(8f, 12f)
                    lineTo(14f, 6f)
                    lineToRelative(1.4f, 1.4f)
                    lineTo(10.8f, 12f)
                    lineToRelative(4.6f, 4.6f)
                    lineTo(14f, 18f)
                    close()
                }
            }
            .build()
    }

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

    public val lock: ImageVector by lazy {
        ImageVector.Builder(
                name = "lock",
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
                    moveTo(6f, 22f)
                    quadTo(5.18f, 22f, 4.59f, 21.41f)
                    reflectiveQuadTo(4f, 20f)
                    verticalLineTo(10f)
                    quadTo(4f, 9.17f, 4.59f, 8.59f)
                    reflectiveQuadTo(6f, 8f)
                    horizontalLineTo(7f)
                    verticalLineTo(6f)
                    quadTo(7f, 3.92f, 8.46f, 2.46f)
                    reflectiveQuadTo(12f, 1f)
                    reflectiveQuadToRelative(3.54f, 1.46f)
                    reflectiveQuadTo(17f, 6f)
                    verticalLineTo(8f)
                    horizontalLineToRelative(1f)
                    quadToRelative(0.82f, 0f, 1.41f, 0.59f)
                    reflectiveQuadTo(20f, 10f)
                    verticalLineTo(20f)
                    quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                    reflectiveQuadTo(18f, 22f)
                    horizontalLineTo(6f)
                    close()
                    moveTo(6f, 20f)
                    horizontalLineTo(18f)
                    verticalLineTo(10f)
                    horizontalLineTo(6f)
                    verticalLineTo(20f)
                    close()
                    moveToRelative(7.41f, -3.59f)
                    quadTo(14f, 15.83f, 14f, 15f)
                    reflectiveQuadTo(13.41f, 13.59f)
                    reflectiveQuadTo(12f, 13f)
                    reflectiveQuadToRelative(-1.41f, 0.59f)
                    quadTo(10f, 14.18f, 10f, 15f)
                    reflectiveQuadToRelative(0.59f, 1.41f)
                    reflectiveQuadTo(12f, 17f)
                    reflectiveQuadToRelative(1.41f, -0.59f)
                    close()
                    moveTo(9f, 8f)
                    horizontalLineToRelative(6f)
                    verticalLineTo(6f)
                    quadTo(15f, 4.75f, 14.13f, 3.88f)
                    reflectiveQuadTo(12f, 3f)
                    reflectiveQuadTo(9.88f, 3.88f)
                    reflectiveQuadTo(9f, 6f)
                    verticalLineTo(8f)
                    close()
                    moveTo(6f, 20f)
                    verticalLineTo(10f)
                    verticalLineTo(20f)
                    close()
                }
            }
            .build()
    }

    public val arrowBack: ImageVector by lazy {
        ImageVector.Builder(
                name = "arrow_back",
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
                    moveTo(7.82f, 13f)
                    horizontalLineTo(20f)
                    verticalLineTo(11f)
                    horizontalLineTo(7.82f)
                    lineTo(13.42f, 5.4f)
                    lineTo(12f, 4f)
                    lineToRelative(-8f, 8f)
                    lineToRelative(8f, 8f)
                    lineTo(13.42f, 18.6f)
                    lineTo(7.82f, 13f)
                    close()
                }
            }
            .build()
    }

    public val arrowForward: ImageVector by lazy {
        ImageVector.Builder(
                name = "arrow_forward",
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
                    moveTo(16.18f, 13f)
                    horizontalLineTo(4f)
                    verticalLineTo(11f)
                    horizontalLineTo(16.18f)
                    lineTo(10.58f, 5.4f)
                    lineTo(12f, 4f)
                    lineToRelative(8f, 8f)
                    lineToRelative(-8f, 8f)
                    lineTo(10.58f, 18.6f)
                    lineTo(16.18f, 13f)
                    close()
                }
            }
            .build()
    }

    public val globe: ImageVector by lazy {
        ImageVector.Builder(
                name = "language",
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
                    moveTo(8.13f, 21.21f)
                    quadTo(6.3f, 20.43f, 4.94f, 19.06f)
                    quadTo(3.58f, 17.7f, 2.79f, 15.88f)
                    reflectiveQuadTo(2f, 11.99f)
                    reflectiveQuadTo(2.79f, 8.11f)
                    reflectiveQuadTo(4.94f, 4.94f)
                    reflectiveQuadTo(8.13f, 2.79f)
                    reflectiveQuadTo(12.01f, 2f)
                    reflectiveQuadToRelative(3.88f, 0.79f)
                    reflectiveQuadToRelative(3.17f, 2.15f)
                    reflectiveQuadToRelative(2.15f, 3.17f)
                    reflectiveQuadTo(22f, 11.99f)
                    reflectiveQuadToRelative(-0.79f, 3.89f)
                    reflectiveQuadToRelative(-2.15f, 3.19f)
                    reflectiveQuadToRelative(-3.17f, 2.15f)
                    reflectiveQuadTo(12.01f, 22f)
                    reflectiveQuadTo(8.13f, 21.21f)
                    close()
                    moveTo(12f, 19.95f)
                    quadToRelative(0.65f, -0.9f, 1.13f, -1.88f)
                    reflectiveQuadTo(13.9f, 16f)
                    horizontalLineTo(10.1f)
                    quadToRelative(0.3f, 1.1f, 0.77f, 2.07f)
                    reflectiveQuadTo(12f, 19.95f)
                    close()
                    moveTo(9.4f, 19.55f)
                    quadTo(8.95f, 18.73f, 8.61f, 17.84f)
                    reflectiveQuadTo(8.05f, 16f)
                    horizontalLineTo(5.1f)
                    quadToRelative(0.72f, 1.25f, 1.81f, 2.18f)
                    reflectiveQuadTo(9.4f, 19.55f)
                    close()
                    moveToRelative(5.2f, 0f)
                    quadTo(16f, 19.1f, 17.09f, 18.18f)
                    reflectiveQuadTo(18.9f, 16f)
                    horizontalLineTo(15.95f)
                    quadToRelative(-0.22f, 0.95f, -0.56f, 1.84f)
                    quadToRelative(-0.34f, 0.89f, -0.79f, 1.71f)
                    close()
                    moveTo(4.25f, 14f)
                    horizontalLineToRelative(3.4f)
                    quadTo(7.58f, 13.5f, 7.54f, 13.01f)
                    reflectiveQuadTo(7.5f, 12f)
                    reflectiveQuadTo(7.54f, 10.99f)
                    reflectiveQuadTo(7.65f, 10f)
                    horizontalLineTo(4.25f)
                    quadTo(4.13f, 10.5f, 4.06f, 10.99f)
                    quadTo(4f, 11.48f, 4f, 12f)
                    quadToRelative(0f, 0.52f, 0.06f, 1.01f)
                    reflectiveQuadTo(4.25f, 14f)
                    close()
                    moveToRelative(5.4f, 0f)
                    horizontalLineToRelative(4.7f)
                    quadToRelative(0.07f, -0.5f, 0.11f, -0.99f)
                    reflectiveQuadTo(14.5f, 12f)
                    reflectiveQuadTo(14.46f, 10.99f)
                    reflectiveQuadTo(14.35f, 10f)
                    horizontalLineTo(9.65f)
                    quadTo(9.58f, 10.5f, 9.54f, 10.99f)
                    quadTo(9.5f, 11.48f, 9.5f, 12f)
                    quadToRelative(0f, 0.52f, 0.04f, 1.01f)
                    quadTo(9.58f, 13.5f, 9.65f, 14f)
                    close()
                    moveToRelative(6.7f, 0f)
                    horizontalLineToRelative(3.4f)
                    quadToRelative(0.13f, -0.5f, 0.19f, -0.99f)
                    reflectiveQuadTo(20f, 12f)
                    reflectiveQuadTo(19.94f, 10.99f)
                    reflectiveQuadTo(19.75f, 10f)
                    horizontalLineToRelative(-3.4f)
                    quadToRelative(0.07f, 0.5f, 0.11f, 0.99f)
                    quadTo(16.5f, 11.48f, 16.5f, 12f)
                    quadToRelative(0f, 0.52f, -0.04f, 1.01f)
                    reflectiveQuadTo(16.35f, 14f)
                    close()
                    moveTo(15.95f, 8f)
                    horizontalLineTo(18.9f)
                    quadTo(18.18f, 6.75f, 17.09f, 5.82f)
                    reflectiveQuadTo(14.6f, 4.45f)
                    quadToRelative(0.45f, 0.82f, 0.79f, 1.71f)
                    reflectiveQuadTo(15.95f, 8f)
                    close()
                    moveTo(10.1f, 8f)
                    horizontalLineToRelative(3.8f)
                    quadTo(13.6f, 6.9f, 13.13f, 5.93f)
                    reflectiveQuadTo(12f, 4.05f)
                    quadToRelative(-0.65f, 0.9f, -1.13f, 1.88f)
                    reflectiveQuadTo(10.1f, 8f)
                    close()
                    moveToRelative(-5f, 0f)
                    horizontalLineTo(8.05f)
                    quadTo(8.28f, 7.05f, 8.61f, 6.16f)
                    reflectiveQuadTo(9.4f, 4.45f)
                    quadTo(8f, 4.9f, 6.91f, 5.82f)
                    reflectiveQuadTo(5.1f, 8f)
                    close()
                }
            }
            .build()
    }

    public val expandAll: ImageVector by lazy {
        ImageVector.Builder(
                name = "expand_all",
                defaultWidth = 16.dp,
                defaultHeight = 16.dp,
                viewportWidth = 16f,
                viewportHeight = 16f,
            )
            .apply {
                path(
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(4.5f, 5.5f)
                    lineTo(8f, 2f)
                    lineTo(11.5f, 5.5f)
                }
                path(
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(4.5f, 10.5f)
                    lineTo(8f, 14f)
                    lineTo(11.5f, 10.5f)
                }
            }
            .build()
    }

    public val collapseAll: ImageVector by lazy {
        ImageVector.Builder(
                name = "collapse_all",
                defaultWidth = 16.dp,
                defaultHeight = 16.dp,
                viewportWidth = 16f,
                viewportHeight = 16f,
            )
            .apply {
                path(
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(4.5f, 2.5f)
                    lineTo(8f, 6f)
                    lineTo(11.5f, 2.5f)
                }
                path(
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeAlpha = 1f,
                    strokeLineWidth = 1f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    strokeLineMiter = 1f,
                    pathFillType = PathFillType.Companion.NonZero,
                ) {
                    moveTo(4.5f, 13.5f)
                    lineTo(8f, 10f)
                    lineTo(11.5f, 13.5f)
                }
            }
            .build()
    }
}

public val LavaLogoImageVector: ImageVector by lazy {
    ImageVector.Builder(
            name = "lava_logo",
            defaultWidth = 89.45706f.dp,
            defaultHeight = 86.17494f.dp,
            viewportWidth = 89.45706f,
            viewportHeight = 86.17494f,
        )
        .apply {
            group(
                translationX = -33.51561f,
                translationY = -105.61736f,
            ) {
                path(
                    fill =
                        Brush.linearGradient(
                            0f to Color(0xFF7D89BD),
                            1f to Color(0xFF6ED3BF),
                            start = Offset(109.32968f, 162.43358f),
                            end = Offset(75.978935f, 132.62224f),
                        ),
                    fillAlpha = 1f,
                    pathFillType = PathFillType.NonZero,
                ) {
                    moveTo(38.45198f, 138.91133f)
                    curveToRelative(
                        8.034175f,
                        -14.81492f,
                        24.172178f,
                        -26.00752f,
                        45.276088f,
                        -31.89458f,
                    )
                    curveToRelative(
                        25.870821f,
                        -7.216835f,
                        40.617291f,
                        14.67976f,
                        39.143711f,
                        38.15152f,
                    )
                    curveToRelative(
                        -1.47357f,
                        23.47176f,
                        -27.930221f,
                        47.35075f,
                        -61.275175f,
                        39.99631f,
                    )
                    curveToRelative(
                        -33.036109f,
                        -7.28632f,
                        -31.178799f,
                        -31.43833f,
                        -23.144624f,
                        -46.25325f,
                    )
                    close()
                }
                path(
                    fill =
                        Brush.linearGradient(
                            0f to Color(0xFF8134CF),
                            1f to Color(0xFF54CFB3),
                            start = Offset(104.7604f, 187.70221f),
                            end = Offset(66.207626f, 142.6044f),
                        ),
                    fillAlpha = 0.850837f,
                    pathFillType = PathFillType.NonZero,
                ) {
                    moveTo(115.25174f, 179.34638f)
                    curveToRelative(
                        9.35067f,
                        -14.89736f,
                        5.84359f,
                        -34.42296f,
                        -0.1311f,
                        -46.62892f,
                    )
                    curveToRelative(
                        -2.98734f,
                        -6.10298f,
                        -12.01922f,
                        -15.82513f,
                        -25.520171f,
                        -18.81511f,
                    )
                    curveToRelative(
                        -13.500949f,
                        -2.98998f,
                        -31.470953f,
                        0.75222f,
                        -40.179395f,
                        13.29974f,
                    )
                    curveToRelative(
                        -17.416886f,
                        25.09505f,
                        -3.08724f,
                        44.51713f,
                        2.020486f,
                        49.05295f,
                    )
                    curveToRelative(
                        5.107724f,
                        4.5358f,
                        19.435036f,
                        14.90011f,
                        34.890039f,
                        15.48486f,
                    )
                    curveToRelative(
                        15.455001f,
                        0.58475f,
                        22.559301f,
                        -3.73552f,
                        28.920141f,
                        -12.39352f,
                    )
                    close()
                }
                path(
                    fill = SolidColor(Color(0xFFFFF4F4)),
                    fillAlpha = 1f,
                    pathFillType = PathFillType.NonZero,
                ) {
                    moveTo(87.56998f, 123.27072f)
                    arcToRelative(
                        6.747981f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -6.747913f,
                        6.65539f,
                    )
                    arcToRelative(
                        6.747981f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        0.869714f,
                        3.26337f,
                    )
                    lineToRelative(-14.388269f, 13.16717f)
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -4.378027f,
                        -1.64281f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -6.655408f,
                        6.65541f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        6.655408f,
                        6.65489f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        5.449796f,
                        -2.83962f,
                    )
                    lineToRelative(18.888769f, 7.91528f)
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -0.18965f,
                        1.56528f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        6.65541f,
                        6.65489f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        6.654891f,
                        -6.65489f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -6.654891f,
                        -6.6554f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -5.36918f,
                        2.73059f,
                    )
                    lineToRelative(-18.948203f, -7.88531f)
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        0.168466f,
                        -1.48571f,
                    )
                    arcToRelative(
                        6.655297f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -0.867648f,
                        -3.28507f,
                    )
                    lineToRelative(14.574825f, -13.01833f)
                    arcToRelative(
                        6.747981f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        4.28191f,
                        1.51567f,
                    )
                    arcToRelative(
                        6.747981f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        6.7479f,
                        -6.6554f,
                    )
                    arcToRelative(
                        6.747981f,
                        6.655297f,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = false,
                        -6.7479f,
                        -6.6554f,
                    )
                    close()
                }
            }
        }
        .build()
}
