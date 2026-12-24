package io.github.ptitjes.lava.ui.editor

import androidx.compose.ui.text.font.FontFamily
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns
import io.github.ptitjes.lava.core.editor.style.InlineStyleRun
import io.github.ptitjes.lava.ui.editor.canvas.buildBlockAnnotatedString
import io.github.ptitjes.lava.ui.theme.FONT_FEATURE_LIGATURES_OFF
import io.github.ptitjes.lava.ui.theme.FONT_FEATURE_LIGATURES_ON
import io.github.ptitjes.lava.ui.theme.LavaColors
import kotlin.test.assertEquals
import kotlin.test.assertNull

val BlockTextCanvasLigaturesTest by testSuite {
    test("applies configured mono fontFamily and fontFeatureSettings only to inline code runs") {
        val text = "plain a -> b tail"
        val codeRange = 6..11
        val styledRuns =
            BlockStyledRuns(
                inlineRuns =
                    listOf(
                        InlineStyleRun(localRange = 0..4),
                        InlineStyleRun(localRange = codeRange, inlineCode = true),
                    ),
            )

        val enabled =
            buildBlockAnnotatedString(
                rawBlockText = text,
                styledRuns = styledRuns,
                imeOverlay = null,
                colors = LavaColors.Light,
                codeMonoFontFamily = FontFamily.Cursive,
                codeFontFeatureSettings = FONT_FEATURE_LIGATURES_ON,
            )
        val plainSpan = enabled.spanStyles.first { it.start == 0 && it.end == 5 }.item
        val codeSpanOn = enabled.spanStyles.first { it.start == 6 && it.end == 12 }.item

        assertNull(plainSpan.fontFamily)
        assertNull(plainSpan.fontFeatureSettings)
        assertEquals(FontFamily.Cursive, codeSpanOn.fontFamily)
        assertEquals(FONT_FEATURE_LIGATURES_ON, codeSpanOn.fontFeatureSettings)

        val disabled =
            buildBlockAnnotatedString(
                rawBlockText = text,
                styledRuns = styledRuns,
                imeOverlay = null,
                colors = LavaColors.Light,
                codeMonoFontFamily = FontFamily.Cursive,
                codeFontFeatureSettings = FONT_FEATURE_LIGATURES_OFF,
            )
        val codeSpanOff = disabled.spanStyles.first { it.start == 6 && it.end == 12 }.item

        assertEquals(FontFamily.Cursive, codeSpanOff.fontFamily)
        assertEquals(FONT_FEATURE_LIGATURES_OFF, codeSpanOff.fontFeatureSettings)
    }
}
