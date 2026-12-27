package io.github.ptitjes.lava.ui.testing

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import de.infix.testBalloon.framework.core.Test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.TestFixture
import de.infix.testBalloon.framework.core.TestSuiteScope
import de.infix.testBalloon.framework.shared.TestElementName
import de.infix.testBalloon.framework.shared.TestRegistering
import kotlin.jvm.JvmName
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineExceptionHandler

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
public expect fun TestConfig.composeUiTest(): TestConfig

/**
 * Executes a Compose UI test inside a TestBalloon [Test.ExecutionScope], forwarding the scope's
 * coroutine context (without [CoroutineExceptionHandler]) and timeout on platforms that support it,
 * running on the startup UI thread worker on iOS to avoid deadlocking with TestBalloon's top-level
 * `runBlocking`, and awaiting the returned JavaScript `Promise` on WasmJS.
 */
@OptIn(ExperimentalTestApi::class)
internal expect suspend fun Test.ExecutionScope.runComposeTest(
    config: ComposeUiTestConfig =
        ComposeUiTestConfig(
            runTestContext = coroutineContext.minusKey(CoroutineExceptionHandler.Key),
            testTimeout = testTimeout ?: 60.seconds,
        ),
    action: suspend ComposeUiTest.() -> Unit,
)

/**
 * Registers a Compose UI test inside a [TestSuiteScope], applying [TestConfig.composeUiTest]
 * automatically and delegating execution to [runComposeTest].
 */
@OptIn(ExperimentalTestApi::class)
@TestRegistering
public fun TestSuiteScope.composeUiTest(
    @TestElementName name: String,
    testConfig: TestConfig = TestConfig,
    action: suspend ComposeUiTest.() -> Unit,
) {
    test(name = name, testConfig = testConfig.composeUiTest()) {
        runComposeTest { action() }
    }
}

/**
 * Registers a Compose UI test inside a test-level [TestFixture.Scope] configured with
 * `asParameterForEach`, applying [TestConfig.composeUiTest] automatically and delegating execution
 * to [runComposeTest].
 */
@OptIn(ExperimentalTestApi::class)
@TestRegistering
@JvmName("composeUiTestFixtureParameter")
public fun <Value> TestFixture.Scope<suspend Test.ExecutionScope.(value: Value) -> Unit>
    .composeUiTest(
    @TestElementName name: String,
    testConfig: TestConfig = TestConfig,
    action: suspend ComposeUiTest.(value: Value) -> Unit,
) {
    test(name = name, testConfig = testConfig.composeUiTest()) { value ->
        runComposeTest { action(value) }
    }
}

/**
 * Registers a Compose UI test inside a test-level [TestFixture.Scope] configured with
 * `asContextForEach`, applying [TestConfig.composeUiTest] automatically and delegating execution to
 * [runComposeTest].
 */
@OptIn(ExperimentalTestApi::class)
@TestRegistering
@JvmName("composeUiTestFixtureContext")
public fun <Value> TestFixture.Scope<
    suspend Value.(testExecutionScope: Test.ExecutionScope) -> Unit,
>
    .composeUiTest(
    @TestElementName name: String,
    testConfig: TestConfig = TestConfig,
    action: suspend Value.(composeUiTest: ComposeUiTest) -> Unit,
) {
    test(name = name, testConfig = testConfig.composeUiTest()) { testExecutionScope ->
        val fixture = this
        with(testExecutionScope) {
            runComposeTest { fixture.action(this) }
        }
    }
}
