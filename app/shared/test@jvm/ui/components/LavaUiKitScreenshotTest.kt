package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaSelectableIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.kit.LavaToggleableIconButton
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorIcons
import io.github.ptitjes.lava.ui.theme.ThemeMode

val LavaUiKitScreenshotTest by testSuite {
    test("renders buttons in dark theme.") {
        runDesktopScreenshotTest(
            name = "kit/buttons_dark",
            width = 420,
            height = 120,
            themeMode = ThemeMode.DARK,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaButton(onClick = {}) { LavaText("Primary") }
                LavaOutlinedButton(onClick = {}) { LavaText("Outlined") }
                LavaButton(onClick = {}, enabled = false) { LavaText("Disabled") }
            }
        }
    }

    test("renders buttons in light theme.") {
        runDesktopScreenshotTest(
            name = "kit/buttons_light",
            width = 420,
            height = 120,
            themeMode = ThemeMode.LIGHT,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaButton(onClick = {}) { LavaText("Primary") }
                LavaOutlinedButton(onClick = {}) { LavaText("Outlined") }
                LavaButton(onClick = {}, enabled = false) { LavaText("Disabled") }
            }
        }
    }

    test("renders text fields in dark theme.") {
        runDesktopScreenshotTest(
            name = "kit/text_fields_dark",
            width = 420,
            height = 180,
            themeMode = ThemeMode.DARK,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaTextField(
                    state = rememberSyncedTextFieldState(value = "", onValueChange = {}),
                    placeholder = { LavaText("Enter workspace name") },
                )
                LavaTextField(
                    state =
                        rememberSyncedTextFieldState(
                            value = "Lava Workspace",
                            onValueChange = {},
                        ),
                )
            }
        }
    }

    test("renders primary button hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "kit/buttons_primary_hovered_dark",
            width = 420,
            height = 120,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverText("Primary") },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaButton(onClick = {}) { LavaText("Primary") }
                LavaOutlinedButton(onClick = {}) { LavaText("Outlined") }
                LavaButton(onClick = {}, enabled = false) { LavaText("Disabled") }
            }
        }
    }

    test("renders outlined button hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "kit/buttons_outlined_hovered_dark",
            width = 420,
            height = 120,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverText("Outlined") },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaButton(onClick = {}) { LavaText("Primary") }
                LavaOutlinedButton(onClick = {}) { LavaText("Outlined") }
                LavaButton(onClick = {}, enabled = false) { LavaText("Disabled") }
            }
        }
    }

    test("renders primary button hovered in light theme.") {
        runDesktopScreenshotTest(
            name = "kit/buttons_primary_hovered_light",
            width = 420,
            height = 120,
            themeMode = ThemeMode.LIGHT,
            beforeCapture = { hoverText("Primary") },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaButton(onClick = {}) { LavaText("Primary") }
                LavaOutlinedButton(onClick = {}) { LavaText("Outlined") }
                LavaButton(onClick = {}, enabled = false) { LavaText("Disabled") }
            }
        }
    }

    test("renders segmented control in dark theme.") {
        runDesktopScreenshotTest(
            name = "kit/segmented_control_dark",
            width = 360,
            height = 100,
            themeMode = ThemeMode.DARK,
        ) {
            LavaSegmentedControl(
                segments =
                    listOf(
                        LavaSegment(value = "System", label = "System"),
                        LavaSegment(value = "Dark", label = "Dark"),
                        LavaSegment(value = "Light", label = "Light"),
                    ),
                selected = "Dark",
                onSelect = {},
            )
        }
    }

    test("renders segmented control in light theme.") {
        runDesktopScreenshotTest(
            name = "kit/segmented_control_light",
            width = 360,
            height = 100,
            themeMode = ThemeMode.LIGHT,
        ) {
            LavaSegmentedControl(
                segments =
                    listOf(
                        LavaSegment(value = "System", label = "System"),
                        LavaSegment(value = "Dark", label = "Dark"),
                        LavaSegment(value = "Light", label = "Light"),
                    ),
                selected = "Light",
                onSelect = {},
            )
        }
    }

    test("renders icon buttons in dark theme.") {
        runDesktopScreenshotTest(
            name = "kit/icon_buttons_dark",
            width = 320,
            height = 100,
            themeMode = ThemeMode.DARK,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaIconButton(onClick = {}) {
                    LavaIcon(EditorIcons.undo, contentDescription = "Undo")
                }
                LavaSelectableIconButton(selected = true, onClick = {}) {
                    LavaIcon(EditorIcons.redo, contentDescription = "Redo")
                }
                LavaToggleableIconButton(checked = true, onCheckedChange = {}) {
                    LavaIcon(EditorIcons.undo, contentDescription = "Cut")
                }
                LavaIconButton(onClick = {}, enabled = false) {
                    LavaIcon(EditorIcons.redo, contentDescription = "Copy")
                }
            }
        }
    }

    test("renders icon buttons in light theme.") {
        runDesktopScreenshotTest(
            name = "kit/icon_buttons_light",
            width = 320,
            height = 100,
            themeMode = ThemeMode.LIGHT,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LavaIconButton(onClick = {}) {
                    LavaIcon(EditorIcons.undo, contentDescription = "Undo")
                }
                LavaSelectableIconButton(selected = true, onClick = {}) {
                    LavaIcon(EditorIcons.redo, contentDescription = "Redo")
                }
                LavaToggleableIconButton(checked = true, onCheckedChange = {}) {
                    LavaIcon(EditorIcons.undo, contentDescription = "Cut")
                }
                LavaIconButton(onClick = {}, enabled = false) {
                    LavaIcon(EditorIcons.redo, contentDescription = "Copy")
                }
            }
        }
    }
}
