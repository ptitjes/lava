@file:OptIn(ObsoleteWorkersApi::class)

package io.github.ptitjes.lava.ui.testing

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.Test
import de.infix.testBalloon.framework.core.TestConfig
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.Worker
import kotlinx.coroutines.suspendCancellableCoroutine

public actual fun TestConfig.composeUiTest(): TestConfig = this

// WORKAROUND https://github.com/infix-de/testBalloon/issues/108
// `runComposeUiTest` on iOS will block the startup thread unless invoked on that thread. We do this in a
// way that avoids a deadlock with TestBalloon's top-level `runBlocking` invocation.
// https://github.com/JetBrains/compose-multiplatform-core/blob/0cc79f170afcbba03fa52c60ff22a0b14735a2df/compose/ui/ui-test/src/darwinMain/kotlin/androidx/compose/ui/test/Synchronization.darwinMain.kt#L35-L48
@OptIn(ExperimentalTestApi::class)
internal actual suspend fun Test.ExecutionScope.runComposeTest(
    config: ComposeUiTestConfig,
    action: suspend ComposeUiTest.() -> Unit,
) = suspendCancellableCoroutine { continuation ->
    uiThreadWorker.executeAfter {
        if (!continuation.isActive) return@executeAfter
        continuation.resumeWith(
            runCatching {
                runComposeUiTest(config = ComposeUiTestConfig(testTimeout = config.testTimeout)) {
                    action()
                }
            },
        )
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
private val uiThreadWorker = Worker.current // The startup thread will become the UI thread
