package io.github.ptitjes.lava.core.foundation

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.TestSession
import de.infix.testBalloon.framework.core.aroundAll
import kotlinx.coroutines.delay

class WasmJsTestSession :
    TestSession(
        testConfig =
            DefaultConfiguration.aroundAll { elementAction ->
                delay(10)
                elementAction()
            },
    )
