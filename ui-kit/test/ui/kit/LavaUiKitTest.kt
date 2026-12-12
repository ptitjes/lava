package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.icons.EditorIcons
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.theme.ThemeMode
import io.github.ptitjes.lava.ui.util.rememberSyncedTextFieldState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val LavaUiKitTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("LavaTheme ThemeMode resolution") {
        test("resolves DARK, LIGHT, and SYSTEM modes without NucleusApplicationScope.") {
            var darkIsDark = false
            var lightIsDark = true

            runComposeUiTest {
                setContent {
                    Column {
                        LavaTheme(themeMode = ThemeMode.DARK) {
                            darkIsDark = LavaTheme.colors.isDark
                            LavaText("Dark Theme", modifier = Modifier.testTag("dark_text"))
                        }
                        LavaTheme(themeMode = ThemeMode.LIGHT) {
                            lightIsDark = LavaTheme.colors.isDark
                            LavaText("Light Theme", modifier = Modifier.testTag("light_text"))
                        }
                        LavaTheme(themeMode = ThemeMode.SYSTEM) {
                            LavaText("System Theme", modifier = Modifier.testTag("system_text"))
                        }
                    }
                }

                onNodeWithTag("dark_text").assertIsDisplayed()
                onNodeWithTag("light_text").assertIsDisplayed()
                onNodeWithTag("system_text").assertIsDisplayed()
                assertTrue(darkIsDark)
                assertFalse(lightIsDark)
            }
        }
    }

    testSuite("LavaUiKit primitives") {
        test("LavaButton and LavaOutlinedButton handle clicks.") {
            var primaryClicks = 0
            var outlinedClicks = 0

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        Column {
                            LavaButton(
                                onClick = { primaryClicks++ },
                                modifier = Modifier.testTag("primary_button"),
                            ) {
                                LavaText("Primary")
                            }
                            LavaOutlinedButton(
                                onClick = { outlinedClicks++ },
                                modifier = Modifier.testTag("outlined_button"),
                            ) {
                                LavaText("Outlined")
                            }
                        }
                    }
                }

                onNodeWithTag("primary_button").performClick()
                onNodeWithTag("outlined_button").performClick()

                assertEquals(1, primaryClicks)
                assertEquals(1, outlinedClicks)
            }
        }

        test("LavaTextField accepts and updates text input.") {
            var latestValue = ""

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.LIGHT) {
                        var text by remember { mutableStateOf("") }
                        val textFieldState =
                            rememberSyncedTextFieldState(
                                value = text,
                                onValueChange = {
                                    text = it
                                    latestValue = it
                                },
                            )
                        LavaTextField(
                            state = textFieldState,
                            modifier = Modifier.testTag("text_field"),
                            placeholder = { LavaText("Enter name") },
                        )
                    }
                }

                onNodeWithTag("text_field").performTextInput("Hello Lava")
                waitForIdle()
                assertEquals("Hello Lava", latestValue)
            }
        }

        test("LavaDropdownMenu opens and handles item selection.") {
            var selected = ""

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            LavaButton(
                                onClick = { expanded = true },
                                modifier = Modifier.testTag("dropdown_trigger"),
                            ) {
                                LavaText("Open Menu")
                            }
                            LavaDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                            ) {
                                item(
                                    modifier = Modifier.testTag("item_a"),
                                    onClick = {
                                        selected = "Option A"
                                        expanded = false
                                    },
                                ) {
                                    LavaText("Option A")
                                }
                                separator()
                                selectableItem(
                                    selected = selected == "Option B",
                                    modifier = Modifier.testTag("item_b"),
                                    onClick = {
                                        selected = "Option B"
                                        expanded = false
                                    },
                                ) {
                                    LavaText("Option B")
                                }
                            }
                        }
                    }
                }

                onNodeWithTag("dropdown_trigger").performClick()
                onNodeWithTag("item_a", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithTag("item_b", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithTag("item_b", useUnmergedTree = true).performClick()

                assertEquals("Option B", selected)
            }
        }

        test("StatusBadge handles optional onClick.") {
            var clicks = 0

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        StatusBadge(
                            text = "Share",
                            modifier = Modifier.testTag("clickable_badge"),
                            onClick = { clicks++ },
                        )
                    }
                }

                onNodeWithTag("clickable_badge").performClick()
                assertEquals(1, clicks)
            }
        }

        test("LavaProgressIndicator and LavaSurface render.") {
            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        LavaSurface(
                            modifier = Modifier.testTag("surface"),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, LavaTheme.colors.borderDefault),
                        ) {
                            Column {
                                LavaText("Inside Surface", modifier = Modifier.testTag("surface_text"))
                                LavaProgressIndicator(modifier = Modifier.testTag("progress"))
                            }
                        }
                    }
                }

                onNodeWithTag("surface").assertIsDisplayed()
                onNodeWithTag("surface_text").assertTextEquals("Inside Surface")
                onNodeWithTag("progress").assertIsDisplayed()
            }
        }

        test("LavaTextButton, compact LavaOutlinedButton, ProvideLavaContentColor, LavaIcon, and LavaTooltip work.") {
            var textButtonClicks = 0
            var slimOutlinedClicks = 0
            var observedColor = Color.Unspecified

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        Column {
                            LavaTextButton(
                                onClick = { textButtonClicks++ },
                                modifier = Modifier.testTag("text_button"),
                            ) {
                                LavaText("Close")
                            }
                            LavaOutlinedButton(
                                onClick = { slimOutlinedClicks++ },
                                compact = true,
                                modifier = Modifier.testTag("compact_outlined_button"),
                            ) {
                                LavaText("Jump")
                            }
                            ProvideLavaContentColor(Color.Cyan) {
                                observedColor = lavaContentColor()
                                LavaTooltip(
                                    tooltip = { LavaText("Undo Tooltip") },
                                ) {
                                    LavaIcon(
                                        imageVector = EditorIcons.undo,
                                        contentDescription = "Undo",
                                        modifier = Modifier.testTag("lava_icon"),
                                    )
                                }
                            }
                        }
                    }
                }

                onNodeWithTag("text_button").performClick()
                onNodeWithTag("compact_outlined_button").performClick()
                onNodeWithTag("lava_icon").assertIsDisplayed()

                assertEquals(1, textButtonClicks)
                assertEquals(1, slimOutlinedClicks)
                assertEquals(Color.Cyan, observedColor)
            }
        }

        test("LavaSegmentedControl renders segments and invokes onSelect.") {
            var selectedSegment by mutableStateOf("System")

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        LavaSegmentedControl(
                            segments =
                                listOf(
                                    LavaSegment(value = "System", label = "System", testTag = "seg_system"),
                                    LavaSegment(value = "Dark", label = "Dark", testTag = "seg_dark"),
                                    LavaSegment(value = "Light", label = "Light", testTag = "seg_light"),
                                ),
                            selected = selectedSegment,
                            onSelect = { selectedSegment = it },
                        )
                    }
                }

                onNodeWithTag("seg_system", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithTag("seg_dark", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithTag("seg_light", useUnmergedTree = true).assertIsDisplayed()

                onNodeWithTag("seg_dark", useUnmergedTree = true).performClick()
                assertEquals("Dark", selectedSegment)

                onNodeWithTag("seg_light", useUnmergedTree = true).performClick()
                assertEquals("Light", selectedSegment)
            }
        }

        test("LavaIconButton, LavaSelectableIconButton, and LavaToggleableIconButton handle clicks and state.") {
            var iconClicks = 0
            var selected = false
            var checked = false

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        Column {
                            io.github.ptitjes.lava.ui.kit.LavaIconButton(
                                onClick = { iconClicks++ },
                                modifier = Modifier.testTag("icon_button"),
                            ) {
                                LavaIcon(EditorIcons.undo, contentDescription = "Undo")
                            }
                            io.github.ptitjes.lava.ui.kit.LavaSelectableIconButton(
                                selected = selected,
                                onClick = { selected = !selected },
                                modifier = Modifier.testTag("selectable_icon_button"),
                            ) {
                                LavaIcon(EditorIcons.redo, contentDescription = "Redo")
                            }
                            io.github.ptitjes.lava.ui.kit.LavaToggleableIconButton(
                                checked = checked,
                                onCheckedChange = { checked = it },
                                modifier = Modifier.testTag("toggleable_icon_button"),
                            ) {
                                LavaIcon(EditorIcons.undo, contentDescription = "Cut")
                            }
                        }
                    }
                }

                onNodeWithTag("icon_button").performClick()
                onNodeWithTag("selectable_icon_button").performClick()
                onNodeWithTag("toggleable_icon_button").performClick()

                assertEquals(1, iconClicks)
                assertEquals(true, selected)
                assertEquals(true, checked)
            }
        }

        test("LavaCheckbox and LavaSwitch toggle checked state on click.") {
            var checkboxChecked = false
            var switchChecked = false

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        Column {
                            LavaCheckbox(
                                checked = checkboxChecked,
                                onCheckedChange = { checkboxChecked = it },
                                modifier = Modifier.testTag("lava_checkbox"),
                            )
                            LavaSwitch(
                                checked = switchChecked,
                                onCheckedChange = { switchChecked = it },
                                modifier = Modifier.testTag("lava_switch"),
                            )
                        }
                    }
                }

                onNodeWithTag("lava_checkbox").performClick()
                onNodeWithTag("lava_switch").performClick()

                assertTrue(checkboxChecked)
                assertTrue(switchChecked)
            }
        }

        test("LavaDialog delegates to LocalLavaDialogHost when provided and falls back to modal Dialog when absent.") {
            var hostedTitle: String? = null
            var dismissedCount = 0

            val customHost =
                object : LavaDialogHost {
                    @androidx.compose.runtime.Composable
                    override fun Dialog(
                        onDismissRequest: () -> Unit,
                        title: String,
                        subtitle: String?,
                        width: androidx.compose.ui.unit.Dp,
                        modifier: Modifier,
                        content: @androidx.compose.runtime.Composable () -> Unit,
                    ) {
                        hostedTitle = title
                        LavaSurface(modifier = modifier.testTag("hosted_dialog")) {
                            content()
                        }
                    }
                }

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            LocalLavaDialogHost provides customHost,
                        ) {
                            LavaDialog(
                                onDismissRequest = { dismissedCount++ },
                                title = "Hosted Dialog",
                            ) {
                                LavaText("Hosted Body", modifier = Modifier.testTag("hosted_body"))
                            }
                        }
                    }
                }

                onNodeWithTag("hosted_dialog").assertIsDisplayed()
                onNodeWithTag("hosted_body").assertIsDisplayed()
                assertEquals("Hosted Dialog", hostedTitle)
            }

            runComposeUiTest {
                setContent {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        LavaDialog(
                            onDismissRequest = { dismissedCount++ },
                            title = "Fallback Dialog",
                            subtitle = "Fallback Subtitle",
                            modifier = Modifier.testTag("fallback_dialog"),
                        ) {
                            LavaText("Fallback Body", modifier = Modifier.testTag("fallback_body"))
                        }
                    }
                }

                onNodeWithTag("fallback_dialog").assertIsDisplayed()
                onNodeWithTag("fallback_body").assertIsDisplayed()
            }
        }
    }
}
