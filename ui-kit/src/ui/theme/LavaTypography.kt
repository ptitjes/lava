package io.github.ptitjes.lava.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.resources.Res
import io.github.ptitjes.lava.resources.inter_bold
import io.github.ptitjes.lava.resources.inter_bold_italic
import io.github.ptitjes.lava.resources.inter_italic
import io.github.ptitjes.lava.resources.inter_medium
import io.github.ptitjes.lava.resources.inter_medium_italic
import io.github.ptitjes.lava.resources.inter_regular
import io.github.ptitjes.lava.resources.inter_semibold
import io.github.ptitjes.lava.resources.inter_semibold_italic
import io.github.ptitjes.lava.resources.jetbrains_mono_bold
import io.github.ptitjes.lava.resources.jetbrains_mono_bold_italic
import io.github.ptitjes.lava.resources.jetbrains_mono_italic
import io.github.ptitjes.lava.resources.jetbrains_mono_medium
import io.github.ptitjes.lava.resources.jetbrains_mono_medium_italic
import io.github.ptitjes.lava.resources.jetbrains_mono_regular
import io.github.ptitjes.lava.resources.jetbrains_mono_semibold
import io.github.ptitjes.lava.resources.jetbrains_mono_semibold_italic
import org.jetbrains.compose.resources.Font

@Composable
public fun interFontFamily(): FontFamily =
    FontFamily(
        Font(Res.font.inter_regular, FontWeight.Normal, FontStyle.Normal),
        Font(Res.font.inter_italic, FontWeight.Normal, FontStyle.Italic),
        Font(Res.font.inter_medium, FontWeight.Medium, FontStyle.Normal),
        Font(Res.font.inter_medium_italic, FontWeight.Medium, FontStyle.Italic),
        Font(Res.font.inter_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(Res.font.inter_semibold_italic, FontWeight.SemiBold, FontStyle.Italic),
        Font(Res.font.inter_bold, FontWeight.Bold, FontStyle.Normal),
        Font(Res.font.inter_bold_italic, FontWeight.Bold, FontStyle.Italic),
    )

@Composable
public fun jetbrainsMonoFontFamily(): FontFamily =
    FontFamily(
        Font(Res.font.jetbrains_mono_regular, FontWeight.Normal, FontStyle.Normal),
        Font(Res.font.jetbrains_mono_italic, FontWeight.Normal, FontStyle.Italic),
        Font(Res.font.jetbrains_mono_medium, FontWeight.Medium, FontStyle.Normal),
        Font(Res.font.jetbrains_mono_medium_italic, FontWeight.Medium, FontStyle.Italic),
        Font(Res.font.jetbrains_mono_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(Res.font.jetbrains_mono_semibold_italic, FontWeight.SemiBold, FontStyle.Italic),
        Font(Res.font.jetbrains_mono_bold, FontWeight.Bold, FontStyle.Normal),
        Font(Res.font.jetbrains_mono_bold_italic, FontWeight.Bold, FontStyle.Italic),
    )

public const val FONT_FEATURE_LIGATURES_ON: String = "'liga' 1, 'calt' 1"
public const val FONT_FEATURE_LIGATURES_OFF: String = "'liga' 0, 'calt' 0"

@Suppress("LongMethod")
@Composable
public fun defaultLavaTypography(
    defaultFontFamily: FontFamily = interFontFamily(),
    monoFontFamily: FontFamily = jetbrainsMonoFontFamily(),
    codeLigatures: Boolean = true,
): LavaTypography =
    LavaTypography(
        titleLarge =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 18.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                lineHeight = 16.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        bodySmall =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 14.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                lineHeight = 13.sp,
            ),
        statusLabel =
            TextStyle(
                fontFamily = defaultFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                lineHeight = 13.sp,
            ),
        codeMono =
            TextStyle(
                fontFamily = monoFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFeatureSettings =
                    if (codeLigatures) FONT_FEATURE_LIGATURES_ON else FONT_FEATURE_LIGATURES_OFF,
            ),
    )

@Immutable
public data class LavaTypography(
    val titleLarge: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 22.sp,
        ),
    val titleMedium: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 18.sp,
        ),
    val titleSmall: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 16.sp,
        ),
    val bodyLarge: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
    val bodyMedium: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        ),
    val bodySmall: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
    val labelMedium: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 14.sp,
        ),
    val labelSmall: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            lineHeight = 13.sp,
        ),
    val statusLabel: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            lineHeight = 13.sp,
        ),
    val codeMono: TextStyle =
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontFeatureSettings = FONT_FEATURE_LIGATURES_ON,
        ),
)

internal val LocalLavaTypography = staticCompositionLocalOf { LavaTypography() }
