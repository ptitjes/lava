package io.github.ptitjes.lava.ui.testing

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.Test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable

public actual fun TestConfig.composeUiTest(): TestConfig = disable()

@OptIn(ExperimentalTestApi::class)
internal actual suspend fun Test.ExecutionScope.runComposeTest(
    config: ComposeUiTestConfig,
    action: suspend ComposeUiTest.() -> Unit,
) {
    runComposeUiTest(config = config) { action() }
}
