package io.github.ptitjes.lava.ui.testing

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.Test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.TestFixture
import de.infix.testBalloon.framework.core.TestSuiteScope
import de.infix.testBalloon.framework.shared.TestElementName
import de.infix.testBalloon.framework.shared.TestRegistering
import kotlin.jvm.JvmName
import kotlinx.coroutines.test.TestResult

/**
 * Configures a TestBalloon suite that depends on Compose UI (`composeUiTest`) or Compose Runtime
 * (`presenter.test` / Molecule).
 *
 * On Android host-JVM unit tests, Compose UI and Compose Runtime require Android framework APIs
 * (`android.os.Looper`, `android.os.Trace`, `android.util.Log`) that are unmocked on
 * `mockable-android.jar`, so this unconditionally disables execution on `@android` (reporting tests
 * as ignored while keeping them compiled). On JVM, iOS, and WasmJS, suites execute normally via
 * Skiko.
 */
expect fun TestConfig.composeUiTest(): TestConfig

/**
 * Suspends until a [TestResult] returned by `runComposeUiTest` finishes executing.
 *
 * On JVM, Android, and iOS, [TestResult] is `Unit` and the test has already completed
 * synchronously. On WasmJS, [TestResult] is a JavaScript `Promise` that must be awaited inside a
 * TestBalloon suspending `test { ... }` block so async work completes and assertion failures
 * surface directly as test failures instead of unhandled page rejections.
 */
internal expect suspend fun TestResult.awaitCompletion()

/**
 * Registers a Compose UI test inside a [TestSuiteScope], applying [TestConfig.composeUiTest]
 * automatically and awaiting `runComposeUiTest`'s [TestResult] (required on WasmJS).
 */
@OptIn(ExperimentalTestApi::class)
@TestRegistering
fun TestSuiteScope.composeUiTest(
    @TestElementName name: String,
    testConfig: TestConfig = TestConfig,
    action: suspend ComposeUiTest.() -> Unit,
) {
    test(name = name, testConfig = testConfig.composeUiTest()) {
        runComposeUiTest { action() }.awaitCompletion()
    }
}

/**
 * Registers a Compose UI test inside a test-level [TestFixture.Scope] configured with
 * `asParameterForEach`, applying [TestConfig.composeUiTest] automatically and awaiting
 * `runComposeUiTest`'s [TestResult].
 */
@OptIn(ExperimentalTestApi::class)
@TestRegistering
@JvmName("composeUiTestFixtureParameter")
fun <Value> TestFixture.Scope<suspend Test.ExecutionScope.(value: Value) -> Unit>.composeUiTest(
    @TestElementName name: String,
    testConfig: TestConfig = TestConfig,
    action: suspend ComposeUiTest.(value: Value) -> Unit,
) {
    test(name = name, testConfig = testConfig.composeUiTest()) { value ->
        runComposeUiTest { action(value) }.awaitCompletion()
    }
}

/**
 * Registers a Compose UI test inside a test-level [TestFixture.Scope] configured with
 * `asContextForEach`, applying [TestConfig.composeUiTest] automatically and awaiting
 * `runComposeUiTest`'s [TestResult].
 */
@OptIn(ExperimentalTestApi::class)
@TestRegistering
@JvmName("composeUiTestFixtureContext")
fun <Value> TestFixture.Scope<suspend Value.(testExecutionScope: Test.ExecutionScope) -> Unit>
    .composeUiTest(
    @TestElementName name: String,
    testConfig: TestConfig = TestConfig,
    action: suspend Value.(composeUiTest: ComposeUiTest) -> Unit,
) {
    test(name = name, testConfig = testConfig.composeUiTest()) { _ ->
        runComposeUiTest { action(this) }.awaitCompletion()
    }
}
