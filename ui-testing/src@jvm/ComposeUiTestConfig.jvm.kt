package io.github.ptitjes.lava.ui.testing

import de.infix.testBalloon.framework.core.TestConfig
import kotlinx.coroutines.test.TestResult

actual fun TestConfig.composeUiTest(): TestConfig = this

internal actual suspend fun TestResult.awaitCompletion() = Unit
