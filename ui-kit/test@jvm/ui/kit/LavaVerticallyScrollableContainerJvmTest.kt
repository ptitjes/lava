package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.core.foundation.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val LavaVerticallyScrollableContainerJvmTest by
    testSuite(testConfig = TestConfig.composeUiTest()) {
        composeUiTest("hides Jewel vertical scrollbar when content fits inside viewport") {
            setContent {
                LavaTheme(themeMode = ThemeMode.DARK) {
                    val listState = rememberLazyListState()
                    LavaVerticallyScrollableContainer(
                        scrollState = listState,
                        modifier = Modifier.size(width = 320.dp, height = 240.dp),
                        scrollbarModifier = Modifier.testTag("vertical_scrollbar"),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(2) {
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp))
                            }
                        }
                    }
                }
            }

            waitForIdle()
            val bounds =
                onNodeWithTag("vertical_scrollbar", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .boundsInRoot
            assertEquals(0f, bounds.width)
            assertEquals(0f, bounds.height)
        }

        composeUiTest("shows Jewel vertical scrollbar when content overflows viewport") {
            setContent {
                LavaTheme(themeMode = ThemeMode.DARK) {
                    val listState = rememberLazyListState()
                    LavaVerticallyScrollableContainer(
                        scrollState = listState,
                        modifier = Modifier.size(width = 320.dp, height = 240.dp),
                        scrollbarModifier = Modifier.testTag("vertical_scrollbar"),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(20) {
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp))
                            }
                        }
                    }
                }
            }

            waitForIdle()
            val bounds =
                onNodeWithTag("vertical_scrollbar", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .boundsInRoot
            assertTrue(bounds.width > 0f, "Expected positive scrollbar width, got ${bounds.width}")
            assertTrue(
                bounds.height > 0f,
                "Expected positive scrollbar height, got ${bounds.height}",
            )
        }
    }
