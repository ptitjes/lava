package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaSpacing
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val EditorCompactMarginUiTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("Compact editor horizontal margins") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "TextEditorView insets blocks by island toolbar padding plus md margin on compact viewport.",
        ) {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Compact text block") }
            val controller = TextEditorController(document = doc)
            val spacing = LavaSpacing()
            var expectedMarginPx = 0f

            try {
                setContent {
                    val density = LocalDensity.current
                    expectedMarginPx =
                        with(density) { (spacing.compactIslandHorizontalPadding + spacing.md).toPx() }
                    LavaTheme(spacing = spacing) {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                TextEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                val viewportBounds = onNodeWithTag("text_editor_viewport").fetchSemanticsNode().boundsInRoot
                val blockBounds = onNodeWithText("Compact text block").fetchSemanticsNode().boundsInRoot
                val leftMargin = blockBounds.left - viewportBounds.left
                val rightMargin = viewportBounds.right - blockBounds.right
                assertTrue(
                    abs(leftMargin - expectedMarginPx) <= 1f,
                    "Expected left margin $expectedMarginPx px, got $leftMargin px",
                )
                assertTrue(
                    abs(rightMargin - expectedMarginPx) <= 1f,
                    "Expected right margin $expectedMarginPx px, got $rightMargin px",
                )
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "MdEditorView insets blocks by island toolbar padding plus md margin on compact viewport.",
        ) {
            val doc = MarkdownCodec.parse("peer-a", "Compact markdown block")
            val controller = MdEditorController(document = doc)
            val spacing = LavaSpacing()
            var expectedMarginPx = 0f

            try {
                setContent {
                    val density = LocalDensity.current
                    expectedMarginPx =
                        with(density) { (spacing.compactIslandHorizontalPadding + spacing.md).toPx() }
                    LavaTheme(spacing = spacing) {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                val viewportBounds = onNodeWithTag("md_editor_viewport").fetchSemanticsNode().boundsInRoot
                val blockBounds = onNodeWithText("Compact markdown block").fetchSemanticsNode().boundsInRoot
                val leftMargin = blockBounds.left - viewportBounds.left
                val rightMargin = viewportBounds.right - blockBounds.right
                assertTrue(
                    abs(leftMargin - expectedMarginPx) <= 1f,
                    "Expected left margin $expectedMarginPx px, got $leftMargin px",
                )
                assertTrue(
                    abs(rightMargin - expectedMarginPx) <= 1f,
                    "Expected right margin $expectedMarginPx px, got $rightMargin px",
                )
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "MdLdEditorView insets blocks by island toolbar padding plus md margin on compact viewport.",
        ) {
            val doc = MDLDCodec.parse("peer-a", "Compact mdld block")
            val controller = MdLdEditorController(document = doc, docId = "doc-compact")
            val spacing = LavaSpacing()
            var expectedMarginPx = 0f

            try {
                setContent {
                    val density = LocalDensity.current
                    expectedMarginPx =
                        with(density) { (spacing.compactIslandHorizontalPadding + spacing.md).toPx() }
                    LavaTheme(spacing = spacing) {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdLdEditorView(controller = controller)
                            }
                        }
                    }
                }

                waitForIdle()
                val viewportBounds = onNodeWithTag("mdld_editor_viewport").fetchSemanticsNode().boundsInRoot
                val blockBounds = onNodeWithText("Compact mdld block").fetchSemanticsNode().boundsInRoot
                val leftMargin = blockBounds.left - viewportBounds.left
                val rightMargin = viewportBounds.right - blockBounds.right
                assertTrue(
                    abs(leftMargin - expectedMarginPx) <= 1f,
                    "Expected left margin $expectedMarginPx px, got $leftMargin px",
                )
                assertTrue(
                    abs(rightMargin - expectedMarginPx) <= 1f,
                    "Expected right margin $expectedMarginPx px, got $rightMargin px",
                )
            } finally {
                controller.close()
            }
        }
    }

    testSuite("Compact editor bottom margin") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "TextEditorView sets LazyColumn bottom margin to half the safe viewport height on compact viewport.",
        ) {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Compact text block") }
            val controller = TextEditorController(document = doc)
            val spacing = LavaSpacing()
            var listState: LazyListState? = null
            var expectedBottomMarginPx = 0f

            try {
                setContent {
                    val density = LocalDensity.current
                    expectedBottomMarginPx = with(density) { (640.dp / 2f).toPx() }
                    val state = rememberLazyListState()
                    listState = state
                    LavaTheme(spacing = spacing) {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                TextEditorView(controller = controller, listState = state)
                            }
                        }
                    }
                }

                waitForIdle()
                val actualBottomPadding = requireNotNull(listState).layoutInfo.afterContentPadding.toFloat()
                assertTrue(
                    abs(actualBottomPadding - expectedBottomMarginPx) <= 1f,
                    "Expected bottom margin $expectedBottomMarginPx px, got $actualBottomPadding px",
                )
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "MdEditorView sets LazyColumn bottom margin to half the safe viewport height on compact viewport.",
        ) {
            val doc = MarkdownCodec.parse("peer-a", "Compact markdown block")
            val controller = MdEditorController(document = doc)
            val spacing = LavaSpacing()
            var listState: LazyListState? = null
            var expectedBottomMarginPx = 0f

            try {
                setContent {
                    val density = LocalDensity.current
                    expectedBottomMarginPx = with(density) { (640.dp / 2f).toPx() }
                    val state = rememberLazyListState()
                    listState = state
                    LavaTheme(spacing = spacing) {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdEditorView(controller = controller, listState = state)
                            }
                        }
                    }
                }

                waitForIdle()
                val actualBottomPadding = requireNotNull(listState).layoutInfo.afterContentPadding.toFloat()
                assertTrue(
                    abs(actualBottomPadding - expectedBottomMarginPx) <= 1f,
                    "Expected bottom margin $expectedBottomMarginPx px, got $actualBottomPadding px",
                )
            } finally {
                controller.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "MdLdEditorView sets LazyColumn bottom margin to half the safe viewport height on compact viewport.",
        ) {
            val doc = MDLDCodec.parse("peer-a", "Compact mdld block")
            val controller = MdLdEditorController(document = doc, docId = "doc-compact")
            val spacing = LavaSpacing()
            var listState: LazyListState? = null
            var expectedBottomMarginPx = 0f

            try {
                setContent {
                    val density = LocalDensity.current
                    expectedBottomMarginPx = with(density) { (640.dp / 2f).toPx() }
                    val state = rememberLazyListState()
                    listState = state
                    LavaTheme(spacing = spacing) {
                        CompositionLocalProvider(
                            LocalLavaUiCapabilities provides
                                LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                        ) {
                            Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                                MdLdEditorView(controller = controller, listState = state)
                            }
                        }
                    }
                }

                waitForIdle()
                val actualBottomPadding = requireNotNull(listState).layoutInfo.afterContentPadding.toFloat()
                assertTrue(
                    abs(actualBottomPadding - expectedBottomMarginPx) <= 1f,
                    "Expected bottom margin $expectedBottomMarginPx px, got $actualBottomPadding px",
                )
            } finally {
                controller.close()
            }
        }
    }

    testSuite("Editor bottom margin with keyboard insets") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "uses half of the safe visible height above the navigation bar when keyboard is closed.",
        ) {
            val spacing = LavaSpacing()
            var result: PaddingValues? = null

            setContent {
                result =
                    editorContentPadding(
                        isCompact = true,
                        viewportHeight = 800.dp,
                        spacing = spacing,
                        statusBarInsets = WindowInsets(top = 40.dp),
                        safeDrawingInsets = WindowInsets(top = 40.dp, bottom = 20.dp),
                        imeInsets = WindowInsets(bottom = 0.dp),
                    )
            }

            waitForIdle()
            assertEquals(370.dp, requireNotNull(result).calculateBottomPadding())
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "excludes keyboard height already removed by imePadding when keyboard is open.",
        ) {
            val spacing = LavaSpacing()
            var result: PaddingValues? = null

            setContent {
                result =
                    editorContentPadding(
                        isCompact = true,
                        viewportHeight = 500.dp,
                        spacing = spacing,
                        statusBarInsets = WindowInsets(top = 40.dp),
                        safeDrawingInsets = WindowInsets(top = 40.dp, bottom = 300.dp),
                        imeInsets = WindowInsets(bottom = 300.dp),
                    )
            }

            waitForIdle()
            assertEquals(230.dp, requireNotNull(result).calculateBottomPadding())
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "preserves remaining navigation bar inset while keyboard is animating open.",
        ) {
            val spacing = LavaSpacing()
            var result: PaddingValues? = null

            setContent {
                result =
                    editorContentPadding(
                        isCompact = true,
                        viewportHeight = 790.dp,
                        spacing = spacing,
                        statusBarInsets = WindowInsets(top = 40.dp),
                        safeDrawingInsets = WindowInsets(top = 40.dp, bottom = 20.dp),
                        imeInsets = WindowInsets(bottom = 10.dp),
                    )
            }

            waitForIdle()
            assertEquals(370.dp, requireNotNull(result).calculateBottomPadding())
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest(
            "keeps a positive bottom margin when keyboard height equals the remaining viewport.",
        ) {
            val spacing = LavaSpacing()
            var result: PaddingValues? = null

            setContent {
                result =
                    editorContentPadding(
                        isCompact = true,
                        viewportHeight = 320.dp,
                        spacing = spacing,
                        statusBarInsets = WindowInsets(top = 40.dp),
                        safeDrawingInsets = WindowInsets(top = 40.dp, bottom = 320.dp),
                        imeInsets = WindowInsets(bottom = 320.dp),
                    )
            }

            waitForIdle()
            assertEquals(140.dp, requireNotNull(result).calculateBottomPadding())
        }
    }
}
