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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.icons.EditorIcons
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.util.rememberSyncedTextFieldState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val LavaUiKitTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("LavaTheme ThemeMode resolution") {
        composeUiTest("resolves DARK, LIGHT, and SYSTEM modes without NucleusApplicationScope.") {
            var darkIsDark = false
            var lightIsDark = true

            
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

    testSuite("LavaUiKit primitives") {
        composeUiTest("LavaButton and LavaOutlinedButton handle clicks.") {
            var primaryClicks = 0
            var outlinedClicks = 0

            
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

        composeUiTest("LavaTextField accepts and updates text input.") {
            var latestValue = ""

            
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

        composeUiTest("LavaDropdownMenu opens and handles item selection.") {
            var selected = ""

            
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

        composeUiTest("StatusBadge handles optional onClick.") {
            var clicks = 0

            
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

        composeUiTest("LavaProgressIndicator and LavaSurface render.") {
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

        composeUiTest("LavaTextButton, compact LavaOutlinedButton, ProvideLavaContentColor, LavaIcon, and LavaTooltip work.") {
            var textButtonClicks = 0
            var slimOutlinedClicks = 0
            var observedColor = Color.Unspecified

            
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

        composeUiTest("LavaSegmentedControl renders segments and invokes onSelect.") {
            var selectedSegment by mutableStateOf("System")

            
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

        composeUiTest("LavaIconButton, LavaSelectableIconButton, and LavaToggleableIconButton handle clicks and state.") {
            var iconClicks = 0
            var selected = false
            var checked = false

            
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

        composeUiTest("LavaCheckbox and LavaSwitch toggle checked state on click.") {
            var checkboxChecked = false
            var switchChecked = false

            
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

        composeUiTest("LavaDialog delegates to LocalLavaDialogHost when provided.") {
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

        composeUiTest("LavaDialog falls back to modal Dialog when LocalLavaDialogHost is absent.") {
            var dismissedCount = 0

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
            assertEquals(0, dismissedCount)
        }

        composeUiTest("LavaDialog fallback dismisses on backdrop tap but not on card tap.") {
            var dismissedCount = 0

            setContent {
                LavaTheme(themeMode = ThemeMode.DARK) {
                    LavaDialog(
                        onDismissRequest = { dismissedCount++ },
                        title = "Backdrop Test",
                        modifier = Modifier.testTag("backdrop_dialog_card"),
                    ) {
                        LavaText("Dialog Body", modifier = Modifier.testTag("backdrop_dialog_body"))
                    }
                }
            }

            waitForIdle()
            onNodeWithTag("backdrop_dialog_card").performTouchInput { click(center) }
            waitForIdle()
            assertEquals(0, dismissedCount)

            onNode(isDialog()).performTouchInput { click(Offset(2f, 2f)) }
            waitForIdle()
            assertEquals(1, dismissedCount)
        }
    }

    testSuite("LavaWidthClass fromWidth breakpoint calculations") {
        composeUiTest("resolves Compact for widths < 600.dp") {
            assertEquals(LavaWidthClass.Compact, LavaWidthClass.fromWidth(0.dp))
            assertEquals(LavaWidthClass.Compact, LavaWidthClass.fromWidth(360.dp))
            assertEquals(LavaWidthClass.Compact, LavaWidthClass.fromWidth(599.dp))
        }

        composeUiTest("resolves Medium for widths between 600.dp and 839.dp") {
            assertEquals(LavaWidthClass.Medium, LavaWidthClass.fromWidth(600.dp))
            assertEquals(LavaWidthClass.Medium, LavaWidthClass.fromWidth(720.dp))
            assertEquals(LavaWidthClass.Medium, LavaWidthClass.fromWidth(839.dp))
        }

        composeUiTest("resolves Expanded for widths >= 840.dp") {
            assertEquals(LavaWidthClass.Expanded, LavaWidthClass.fromWidth(840.dp))
            assertEquals(LavaWidthClass.Expanded, LavaWidthClass.fromWidth(1024.dp))
            assertEquals(LavaWidthClass.Expanded, LavaWidthClass.fromWidth(1440.dp))
        }
    }

    testSuite("LavaUiCapabilities properties and composition local resolution") {
        composeUiTest("exposes isCompact, isMedium, isExpanded helpers") {
            val compact = LavaUiCapabilities(widthClass = LavaWidthClass.Compact, isTouchPlatform = true)
            assertTrue(compact.isCompact)
            assertFalse(compact.isMedium)
            assertFalse(compact.isExpanded)
            assertTrue(compact.isTouchPlatform)

            val medium = LavaUiCapabilities(widthClass = LavaWidthClass.Medium, isTouchPlatform = false)
            assertFalse(medium.isCompact)
            assertTrue(medium.isMedium)
            assertFalse(medium.isExpanded)
            assertFalse(medium.isTouchPlatform)

            val expanded = LavaUiCapabilities(widthClass = LavaWidthClass.Expanded, isTouchPlatform = true)
            assertFalse(expanded.isCompact)
            assertFalse(expanded.isMedium)
            assertTrue(expanded.isExpanded)
        }

        composeUiTest("allows overriding via CompositionLocalProvider and accessing via LavaTheme.capabilities") {
            var resolvedCapabilities: LavaUiCapabilities? = null

            setContent {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        resolvedCapabilities = LavaTheme.capabilities
                        LavaText("Content", modifier = Modifier.testTag("capabilities_content"))
                    }
                }
            }

            onNodeWithTag("capabilities_content").assertIsDisplayed()
            assertEquals(LavaWidthClass.Compact, resolvedCapabilities?.widthClass)
            assertEquals(true, resolvedCapabilities?.isTouchPlatform)
            assertEquals(true, resolvedCapabilities?.isCompact)
        }
    }

    testSuite("LavaActionSheet") {
        composeUiTest("renders as ModalBottomSheet on touch platform with items, headers, and destructive actions") {
            var shareClicked = 0
            var deleteClicked = 0
            var selectOptionClicked = 0
            var dismissed = 0

            setContent {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        var expanded by remember { mutableStateOf(true) }

                        LavaActionSheet(
                            expanded = expanded,
                            onDismissRequest = {
                                dismissed++
                                expanded = false
                            },
                            title = "Document Actions",
                            subtitle = "Select an operation for this file",
                        ) {
                            item(
                                modifier = Modifier.testTag("action_share"),
                                onClick = { shareClicked++ },
                            ) {
                                LavaText("Share Document")
                            }

                            selectableItem(
                                selected = true,
                                modifier = Modifier.testTag("action_pin"),
                                onClick = { selectOptionClicked++ },
                            ) {
                                LavaText("Pin to Top")
                            }

                            separator()

                            item(
                                modifier = Modifier.testTag("action_delete"),
                                destructive = true,
                                onClick = { deleteClicked++ },
                            ) {
                                LavaText("Delete Document")
                            }
                        }
                    }
                }
            }

            onNodeWithText("Document Actions").assertIsDisplayed()
            onNodeWithText("Select an operation for this file").assertIsDisplayed()
            onNodeWithText("Share Document").assertIsDisplayed()
            onNodeWithText("Pin to Top").assertIsDisplayed()
            onNodeWithText("Delete Document").assertIsDisplayed()

            onNodeWithTag("action_share").performClick()
            assertEquals(1, shareClicked)

            onNodeWithTag("action_pin").performClick()
            assertEquals(1, selectOptionClicked)

            onNodeWithTag("action_delete").performClick()
            assertEquals(1, deleteClicked)
        }

        composeUiTest("delegates to LavaDropdownMenu when isTouchPlatform is false") {
            var itemClicked = 0
            var dismissed = 0

            setContent {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Expanded,
                            isTouchPlatform = false,
                        ),
                ) {
                    LavaTheme(themeMode = ThemeMode.DARK) {
                        var expanded by remember { mutableStateOf(true) }

                        LavaActionSheet(
                            expanded = expanded,
                            onDismissRequest = {
                                dismissed++
                                expanded = false
                            },
                            title = "Desktop Menu",
                            modifier = Modifier.testTag("desktop_action_sheet"),
                        ) {
                            item(
                                modifier = Modifier.testTag("desktop_item"),
                                onClick = { itemClicked++ },
                            ) {
                                LavaText("Desktop Action")
                            }
                        }
                    }
                }
            }

            onNodeWithText("Desktop Action").assertIsDisplayed()
            onNodeWithTag("desktop_item", useUnmergedTree = true).performClick()
            assertEquals(1, itemClicked)
        }
    }

    testSuite("LavaBackHandler") {
        composeUiTest("renders and compiles cleanly on desktop / JVM without side effects") {
            var backTriggered = 0

            setContent {
                LavaTheme(themeMode = ThemeMode.DARK) {
                    Column {
                        LavaBackHandler(enabled = true) {
                            backTriggered++
                        }
                        LavaText("Back Handler Ready", modifier = Modifier.testTag("back_ready"))
                    }
                }
            }

            onNodeWithTag("back_ready").assertIsDisplayed()
            assertEquals(0, backTriggered)
        }
    }
}
