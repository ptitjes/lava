package io.github.ptitjes.lava.ui.testing

import de.infix.testBalloon.framework.core.TestConfig
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.js.unsafeCast
import kotlinx.coroutines.await
import kotlinx.coroutines.test.TestResult

actual fun TestConfig.composeUiTest(): TestConfig = this

@OptIn(ExperimentalWasmJsInterop::class)
internal actual suspend fun TestResult.awaitCompletion() {
    this.unsafeCast<Promise<JsAny?>>().await<JsAny?>()
}
