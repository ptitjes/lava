package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.ui.kit.CompactChromeState
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

val EditorCompactToolbarTapUiTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    fun CompactChromeState.hideByScroll() {
        repeat(16) { frame ->
            onScrollDelta(deltaY = -12f, density = 1f, timestampMs = frame * 16L)
        }
        assertFalse(areToolbarsVisible)
        assertEquals(0f, toolbarVisibility)
    }

    testSuite("TextEditorView") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("schedules animated reveal for hidden island toolbars when tapping text in Edit mode.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Tap to reveal toolbars") }
            val controller = TextEditorController(document = doc)
            val compactChromeState = CompactChromeState()

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                            LocalCompactChromeState provides compactChromeState,
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                TextEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                compactChromeState.hideByScroll()

                onNodeWithText("Tap to reveal toolbars").performTouchInput { click() }
                waitForIdle()

                assertEquals(1f, compactChromeState.settleTarget)
                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)

                // Even when already focused, a subsequent scroll-hide + tap schedules the slide-in again.
                compactChromeState.completeSettle(1f)
                compactChromeState.hideByScroll()
                onNodeWithText("Tap to reveal toolbars").performTouchInput { click() }
                waitForIdle()

                assertEquals(1f, compactChromeState.settleTarget)
                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("keeps hidden island toolbars hidden when tapping text in View mode.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Read only text") }
            val controller = TextEditorController(document = doc)
            controller.setMode(EditorMode.View)
            val compactChromeState = CompactChromeState()

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                            LocalCompactChromeState provides compactChromeState,
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                TextEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                compactChromeState.hideByScroll()

                onNodeWithText("Read only text").performTouchInput { click() }
                waitForIdle()

                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)
                assertNull(compactChromeState.settleTarget)
            } finally {
                controller.close()
            }
        }
    }

    testSuite("MdEditorView") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("schedules animated reveal for hidden island toolbars when tapping text in Edit mode.") {
            val doc = MarkdownCodec.parse("peer-a", "Markdown tap target")
            val controller = MdEditorController(document = doc)
            val compactChromeState = CompactChromeState()

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                            LocalCompactChromeState provides compactChromeState,
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                compactChromeState.hideByScroll()

                onNodeWithText("Markdown tap target").performTouchInput { click() }
                waitForIdle()

                assertEquals(1f, compactChromeState.settleTarget)
                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("keeps hidden island toolbars hidden when tapping text in View mode.") {
            val doc = MarkdownCodec.parse("peer-a", "Markdown read only")
            val controller = MdEditorController(document = doc)
            controller.setMode(EditorMode.View)
            val compactChromeState = CompactChromeState()

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                            LocalCompactChromeState provides compactChromeState,
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                compactChromeState.hideByScroll()

                onNodeWithText("Markdown read only").performTouchInput { click() }
                waitForIdle()

                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)
                assertNull(compactChromeState.settleTarget)
            } finally {
                controller.close()
            }
        }
    }

    testSuite("MdLdEditorView") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("schedules animated reveal for hidden island toolbars when tapping text in Edit mode.") {
            val doc = MDLDCodec.parse("peer-a", "MDLD tap target")
            val controller = MdLdEditorController(document = doc)
            val compactChromeState = CompactChromeState()

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                            LocalCompactChromeState provides compactChromeState,
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdLdEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                compactChromeState.hideByScroll()

                onNodeWithText("MDLD tap target").performTouchInput { click() }
                waitForIdle()

                assertEquals(1f, compactChromeState.settleTarget)
                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("keeps hidden island toolbars hidden when tapping text in View mode.") {
            val doc = MDLDCodec.parse("peer-a", "MDLD read only")
            val controller = MdLdEditorController(document = doc)
            controller.setMode(EditorMode.View)
            val compactChromeState = CompactChromeState()

            try {
                setContent {
                    LavaTheme {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(
                                    widthClass = LavaWidthClass.Compact,
                                    isTouchPlatform = true,
                                ),
                            LocalCompactChromeState provides compactChromeState,
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdLdEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                compactChromeState.hideByScroll()

                onNodeWithText("MDLD read only").performTouchInput { click() }
                waitForIdle()

                assertFalse(compactChromeState.areToolbarsVisible)
                assertEquals(0f, compactChromeState.toolbarVisibility)
                assertNull(compactChromeState.settleTarget)
            } finally {
                controller.close()
            }
        }
    }
}
