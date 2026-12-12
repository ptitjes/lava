package io.github.ptitjes.lava.ui.kit

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class SampleResource(val label: String) {
    var closed = false
}

@OptIn(ExperimentalTestApi::class)
val ComposeUiTestFixtureTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("TestFixture.Scope asParameterForEach") {
        var lastClosed: SampleResource? = null

        testFixture {
            SampleResource("param-fixture")
        } closeWith {
            closed = true
            lastClosed = this
        } asParameterForEach {
            composeUiTest("provides fixture parameter and closes after awaited Compose UI test.") { resource ->
                setContent {
                    Layout(
                        modifier = Modifier.semantics { contentDescription = resource.label },
                    ) { _, _ ->
                        layout(10, 10) {}
                    }
                }
                onNodeWithContentDescription("param-fixture").assertIsDisplayed()
                assertEquals("param-fixture", resource.label)
            }
        }

        test("verifies parameter fixture was closed.") {
            assertTrue(lastClosed?.closed == true)
        }
    }

    testSuite("TestFixture.Scope asContextForEach") {
        var lastClosed: SampleResource? = null

        testFixture {
            SampleResource("context-fixture")
        } closeWith {
            closed = true
            lastClosed = this
        } asContextForEach {
            composeUiTest("provides fixture context and closes after awaited Compose UI test.") { uiTest ->
                uiTest.setContent {
                    Layout(
                        modifier = Modifier.semantics { contentDescription = label },
                    ) { _, _ ->
                        layout(10, 10) {}
                    }
                }
                uiTest.onNodeWithContentDescription("context-fixture").assertIsDisplayed()
                assertEquals("context-fixture", label)
            }
        }

        test("verifies context fixture was closed.") {
            assertTrue(lastClosed?.closed == true)
        }
    }
}
