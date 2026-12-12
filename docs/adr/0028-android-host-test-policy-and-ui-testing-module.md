# 28. Android Host-JVM Test Policy, `ui-testing` Module, and `TestConfig.composeUiTest()`

Date: 2026-12-12
Status: Accepted
Related: [0008. UI Architecture, Circuit, and CRDT State Binding](0008-ui-architecture-circuit-and-crdt-state-binding.md), [0026. Multi-Module KMP Architecture](0026-multi-module-kmp-architecture.md), [0027. All-Platform SQLite via AndroidX SQLite, BundledSQLiteDriver, and WasmJS OPFS Worker](0027-all-platform-sqlite-androidx-and-wasm-worker.md)
Amends: [0026. Multi-Module KMP Architecture](0026-multi-module-kmp-architecture.md)

## Context

Following ADR-0026 and ADR-0027, CI (`.github/workflows/ci.yml`) runs `./kotlin test -p android` across the entire repository alongside `-p jvm`, `-p iosSimulatorArm64`, and `-p wasmJs`. All ten `core-*` modules, `ui-contracts`, `ui-icons`, and pure non-Compose tests inside `ui-*` (such as SQLite view-state stores, BSP geometry, DI graph assembly, and stage registries) pass cleanly on Android host-JVM.

However, running `./kotlin test -p android` across the repo fails in the remaining eight `ui-*` modules (`ui-app`, `ui-editor`, `ui-grid`, `ui-identity`, `ui-kit`, `ui-settings`, `ui-tree`, `ui-workbench`) due to two Compose-dependent test categories executing against Android's stubbed `mockable-android.jar` on host JVM:

1. **Compose UI tests (`androidx.compose.ui.test.v2.runComposeUiTest`)**: On `jvm`, `ios`, and `wasmJs`, `runComposeUiTest` uses Compose Multiplatform's headless Skiko test runtime. On `android`, it resolves to `AndroidComposeUiTestEnvironment`, which calls `android.os.Looper.getMainLooper()` and expects an Android `ComponentActivity` / `Choreographer` runtime.
2. **Circuit presenter tests (`presenter.test` via `circuit-test` / Molecule)**: Even though presenters do not touch Android Views or `Looper`, Compose Runtime (`runtime-android`) invokes `android.os.Trace.beginSection` and `android.util.Log.e`, which throw `RuntimeException("Method ... not mocked")` under Kotlin CLI `0.15.0`'s default `AndroidMockablePlatformJarTask`.

Inspecting Kotlin CLI `0.15.0` (Amper) and TestBalloon `1.2.1` reveals three hard toolchain constraints:

- **No Android unit-test options or instrumented test runner in Kotlin CLI `0.15.0`**: `AndroidSettings` exposes neither `returnDefaultValues` nor `includeAndroidResources`, and `ProductType` / `amper-cli` do not yet provide `android/instrumented-tests` or an emulator test task (`testAndroidDebug` executes strictly on host JVM via `JvmTestTask`).
- **No selective per-suite ignoring from `TestSession` in TestBalloon `1.2.1`**: `TestConfig.disable()` is monotonically irreversible (disabling `TestSession` disables the entire module and cannot be re-enabled by children), while bypassing `elementAction()` in `aroundEachTest` causes `TestBalloonJUnit4Runner` to falsely report skipped tests as passed (and throwing `AssumptionViolatedException` reports them as failed). Only element-level `TestConfig.disable()` invokes JUnit 4's `fireTestIgnored`.
- **No Gradle `testFixtures` in Amper**: A module's `test/` source set is not visible to downstream modules' `test/`, while `docs/agents/testing.md` requires keeping `testBalloon-framework-core` strictly out of production `dependencies`.

## Decisions

### 1. Dedicated Test-Only `ui-testing` KMP Module (Amends ADR-0026 §5)

Amend ADR-0026 §5 ("Colocated Tests Only") to introduce a single, minimal, test-only KMP library module `ui-testing` (`io.github.ptitjes.lava.ui.testing`) targeting `[jvm, android, iosArm64, iosSimulatorArm64, wasmJs]`:

- `ui-testing` exports `$libs.testBalloon.framework.core` and is referenced **exclusively** under `test-dependencies:` of `ui-*` modules — never in production `dependencies:`, keeping TestBalloon completely absent from production binaries.
- All feature tests remain colocated inside their owning `ui-*` modules' `test/` directories.

### 2. Per-Suite `TestConfig.composeUiTest()` and `composeUiTest` / `composeKeyInputTest` DSL Helpers

Expose `expect fun TestConfig.composeUiTest(): TestConfig` and TestBalloon DSL wrappers in `ui-testing`:

- **`src@android`**: `TestConfig.composeUiTest()` unconditionally returns `disable()`, causing `TestBalloonJUnit4Runner` to report Compose UI and Circuit presenter tests honestly as **ignored/skipped** on Android host-JVM while still compiling all UI test code against Android APIs (`compileAndroidTestDebug`).
- **`src@jvm`, `src@ios`, `src@wasmJs`**: `TestConfig.composeUiTest()` returns `this` (no-op), so all Compose UI and Circuit presenter suites execute normally via Skiko across Desktop JVM, iOS Simulator, and WasmJS.
- **`TestSuiteScope.composeUiTest` and `TestFixture.Scope.composeUiTest`**: Wrap `androidx.compose.ui.test.v2.runComposeUiTest`, automatically apply `testConfig.composeUiTest()`, and suspend on `internal expect suspend fun TestResult.awaitCompletion()` (which awaits the JavaScript `Promise` on `@wasmJs` and is `Unit` elsewhere). Keeping `awaitCompletion()` `internal` and banning direct `runComposeUiTest` imports/calls outside `ui-testing` via Detekt (`config/detekt/detekt-tests.yml`) guarantees WasmJS tests can never fire-and-forget their `Promise`.
- **`TestSuiteScope.composeKeyInputTest` (JVM)**: Consolidates `KeyInputTestScope` and `FocusManager.dispatchKeyEvent` in `ui-testing/src@jvm/` on top of `composeUiTest`.

Use `composeUiTest(...)` (or `composeKeyInputTest(...)` on JVM) for all Compose UI tests, and apply `testConfig = TestConfig.composeUiTest()` on suites that exercise Circuit `presenter.test` (Molecule).

### 3. Separation of Pure-Kotlin Tests from Compose/Circuit Suites

Keep pure-Kotlin, SQLite, serialization, state-holder, URI/contract, and Metro DI tests in dedicated common `test/` suites **without** `TestConfig.composeUiTest()`, extracting them out of mixed `*CircuitTest.kt` / `*UiTest.kt` files across all `ui-*` modules (`ui-editor`, `ui-grid`, `ui-identity`, `ui-settings`, `ui-tree`, `ui-workbench`). This ensures maximum non-Compose test coverage executes on all five targets including Android host-JVM.

### 4. Defer Android Emulator / Instrumented UI Tests

Defer real Android device/emulator Compose UI testing until Kotlin CLI (Amper) provides native `android/instrumented-tests` support. When native instrumented testing arrives, `ComposeUiTestConfig.android.kt` can be updated in a single file to enable suites on device/emulator runs without modifying any test suite.

## Considered Options

- **Amper platform alias (`test@nonAndroid/` / `test@skiko/`)**: Would avoid compiling Compose tests on Android and eliminate skipped-test output, but sacrifices Android compile-time verification of UI test code and requires duplicating `aliases:` blocks across eight `module.yaml` files (since Amper templates do not support `aliases`).
- **Module-level `AndroidTestSession` filtering**: Rejected after inspecting TestBalloon `1.2.1` — `TestSession.disable()` disables pure Android tests in mixed modules, whereas `aroundEachTest` bypassing falsely reports disabled Compose tests as passed.
- **Robolectric (`testBalloon-integration-robolectric`)**: Rejected for host-JVM UI tests because TestBalloon requires rewriting every shared `val X by testSuite` into Android-only `RobolectricTestSuiteContent` classes, and Kotlin CLI `0.15.0` does not merge Android test manifests or resources (`includeAndroidResources`) needed by `AndroidComposeUiTestEnvironment` / `ComponentActivity`.
- **Classpath stub for `android.os.Trace` / `android.util.Log` (presenter tests only)**: Feasible given Amper's `ClasspathElementType` ordering (`LocallyCompiledClasses` before `PlatformJar`), but adds brittle SDK stub maintenance for little incremental signal beyond JVM/iOS/WasmJS presenter coverage.
- **APK-level Maestro E2E or Gradle sidecar for emulator UI tests**: Deferred to avoid introducing a separate test runner or second build system while native Kotlin CLI instrumented test support is pending.
- **Placing `composeUiTest()` in `ui-kit/src/`**: Rejected because it would pull `testBalloon-framework-core` into production `dependencies`.

## Consequences

- **Positive**: `./kotlin test -p android` exits `0` cleanly across the entire repository locally and in CI; all `core-*` suites and all pure/SQLite/DI `ui-*` suites execute on Android host-JVM; Compose UI and Circuit presenter suites remain compiled against Android while being truthfully reported as skipped on host-JVM and fully executed on JVM, iOS Simulator, and WasmJS; `testBalloon-framework-core` stays strictly out of production dependencies.
- **Negative**: Adds one tiny test-only module (`ui-testing`) to `project.yaml`; new Compose UI or Circuit presenter suites must include `testConfig = TestConfig.composeUiTest()` (documented in `docs/agents/testing.md` and `docs/agents/ui-components.md`); Android-specific Compose rendering remains unverified in CI until Kotlin CLI adds native instrumented test support.
