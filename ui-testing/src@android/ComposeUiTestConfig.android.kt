package io.github.ptitjes.lava.ui.testing

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable
import kotlinx.coroutines.test.TestResult

actual fun TestConfig.composeUiTest(): TestConfig = disable()

internal actual suspend fun TestResult.awaitCompletion() = Unit
