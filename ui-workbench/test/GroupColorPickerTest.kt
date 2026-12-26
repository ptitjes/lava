package io.github.ptitjes.lava.ui.workbench

import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

val GroupColorPickerTest by testSuite {
    testSuite("Hex parsing and formatting") {
        test("parses six-digit hex colors with or without leading hash.") {
            assertEquals(0xFF1A237EL, parseColorHex("#1A237E"))
            assertEquals(0xFF1A237EL, parseColorHex("1a237e"))
            assertEquals(0xFF000000L, parseColorHex("  #000000  "))
            assertEquals(0xFFFFFFFFL, parseColorHex("FFFFFF"))
        }

        test("rejects malformed hex color inputs.") {
            assertNull(parseColorHex(""))
            assertNull(parseColorHex("#"))
            assertNull(parseColorHex("#123"))
            assertNull(parseColorHex("#12345"))
            assertNull(parseColorHex("#1234567"))
            assertNull(parseColorHex("#GGGGGG"))
        }

        test("formats opaque ARGB values as uppercase #RRGGBB.") {
            assertEquals("#1A237E", formatColorHex(0xFF1A237EL))
            assertEquals("#000000", formatColorHex(0x00000000L))
            assertEquals("#050A0F", formatColorHex(0xFF050A0FL))
            assertEquals("#F06292", formatColorHex(0xFFF06292L))
        }
    }

    testSuite("HSV conversion") {
        test("round-trips preset and primary colors through HSV.") {
            val samples =
                listOf(
                    Color(0xFFFF0000),
                    Color(0xFF00FF00),
                    Color(0xFF0000FF),
                    Color(0xFF000000),
                    Color(0xFFFFFFFF),
                    Color(0xFF808080),
                ) + GroupColorPresets.map { it.color }

            for (sample in samples) {
                val hsv = colorToHsv(sample)
                val restored = hsvToColor(hsv.hue, hsv.saturation, hsv.value)
                assertTrue(abs(sample.red - restored.red) < 0.01f)
                assertTrue(abs(sample.green - restored.green) < 0.01f)
                assertTrue(abs(sample.blue - restored.blue) < 0.01f)
            }
        }
    }

    testSuite("Group color selection") {
        test("resolves preset colors with wraparound.") {
            val presetGroup =
                DocumentTabGroup(
                    id = "g1",
                    name = "Work",
                    color = GroupColorSelection.Preset(2),
                )
            assertEquals(GroupColorPresets[2].color, presetGroup.color.resolveColor())

            val wrappedGroup =
                DocumentTabGroup(
                    id = "g2",
                    name = "Wrapped",
                    color = GroupColorSelection.Preset(GroupColorPresets.size + 1),
                )
            assertEquals(GroupColorPresets[1].color, wrappedGroup.color.resolveColor())
        }

        test("resolves custom ARGB color with full opacity.") {
            val customGroup =
                DocumentTabGroup(
                    id = "g1",
                    name = "Custom",
                    color = GroupColorSelection.Custom(0x551A237EL),
                )
            assertEquals(Color(0xFF1A237E), customGroup.color.resolveColor())
        }

        test("keeps dark label text on presets and switches to white on dark custom colors.") {
            for (preset in GroupColorPresets) {
                assertEquals(Color(0xFF1A1A1A), contrastingHeaderTextColor(preset.color))
            }
            assertEquals(Color.White, contrastingHeaderTextColor(Color(0xFF1A237E)))
            assertEquals(Color.White, contrastingHeaderTextColor(Color(0xFF000000)))
            assertEquals(Color(0xFF1A1A1A), contrastingHeaderTextColor(Color(0xFFFFFFFF)))
        }

        test("round-trips preset and custom selections through GroupColorSelectionSaver.") {
            val saveScope = androidx.compose.runtime.saveable.SaverScope { true }
            with(GroupColorSelectionSaver) {
                val preset = GroupColorSelection.Preset(3)
                assertEquals(preset, saveScope.save(preset)?.let(::restore))

                val custom = GroupColorSelection.Custom(0x551A237EL)
                assertEquals(
                    GroupColorSelection.Custom(0xFF1A237EL),
                    saveScope.save(custom)?.let(::restore),
                )

                assertNull(restore("invalid"))
                assertNull(restore(42))
            }
        }
    }
}
