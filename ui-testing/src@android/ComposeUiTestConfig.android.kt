package io.github.ptitjes.lava.ui.testing

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable

actual fun TestConfig.composeUiTest(): TestConfig = disable()
