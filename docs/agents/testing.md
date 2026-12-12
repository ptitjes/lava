# Testing & Empirical Convergence

Verification standards, TestBalloon DSL conventions, simulation patterns, and testing command hierarchies for autonomous coding agents.

## Test Framework & TestBalloon DSL

All test suites in this repository use [TestBalloon](https://github.com/infix-de/testBalloon) rather than legacy `kotlin.test` annotations (`@Test`) or coroutine test runners (`runTest`).

### 1. Amper Module Configuration (`module.yaml`)
To maximize build cache efficiency and maintain strict dependency isolation, apply [`config/testing.module-template.yaml`](../../config/testing.module-template.yaml) on modules with test suites:
- **Test Dependencies**: Declare `$libs.testBalloon.framework.core` strictly under `test-dependencies`.
- **Compiler Plugin**: Declare `{ id: de.infix.testBalloon, dependency: $libs.testBalloon.compiler.plugin }` strictly under `test-settings.kotlin.compilerPlugins`.
- **No Hardcoded Filter Override**: Do not hardcode `TESTBALLOON_INCLUDE_PATTERNS: "*"` under `test-settings.jvm.test.extraEnvironment` in `module.yaml`, as it overwrites command-line `TESTBALLOON_INCLUDE_PATTERNS` filtering.

### 2. Suite Structure & Native Suspension
- **Top-Level Suites**: Declare each test file's root suite using property delegation:
  ```kotlin
  val LavaEngineTest by testSuite {
      // Nested suites and tests
  }
  ```
- **Direct Coroutine Execution**: Individual `test("...") { ... }` blocks natively provide coroutine scopes. Call suspending APIs directly without wrapping blocks in `runTest`.

### 3. Test Naming & Context Hierarchy
Descriptive test trees maximize diagnostic utility during failures and minimize agent debugging loops:
- **Natural Language Names**: Exploit String names in TestBalloon to write natural language sentences with proper spaces, capitalization, and trailing punctuation (e.g., `test("restores roots across restarts with zero data loss.")`).
- **Specific and Short**: Keep test names concise and focused on the expected invariant or outcome, omitting vague phrasing and boilerplate prefixes.
- **Inner Suites for Context**: Group related scenarios using inner `testSuite("...")` blocks (e.g., `testSuite("Roots")`, `testSuite("Durable store")`). The enclosing suite provides the architectural context, allowing individual test names to remain short and focused strictly on the behavior under test.

```kotlin
val ReplicatedTreeTest by testSuite {
    testSuite("Tree hierarchy") {
        test("adds and queries nested child nodes.") {
            // Test implementation
        }

        test("prevents cycles when moving ancestor nodes.") {
            // Test implementation
        }
    }

    testSuite("Persistence") {
        test("saves and restores hierarchy and metadata across sessions.") {
            // Test implementation
        }
    }
}
```

### 4. Colocated Package Mirroring in Tests
Each `core-*` and `ui-*` module colocates its test suites inside its own `test/` (and `test@*`) directory, mirroring the flat sub-package hierarchy of that module's `src/` (see [ADR-0026](../adr/0026-multi-module-kmp-architecture.md)). This maintains clear structural co-location between production logic and verification suites while keeping test runs narrowly scoped per module.

### 5. Compose UI & Circuit Presenter Suites (`composeUiTest` & `TestConfig.composeUiTest()`)
On Android host-JVM (`./kotlin test -p android`), Compose UI (`runComposeUiTest`) and Circuit presenter (`presenter.test` / Molecule) tests hit unmocked Android framework stubs (`android.os.Looper`, `android.os.Trace`, `android.util.Log`). On WasmJS (`./kotlin test -p wasmJs`), `runComposeUiTest` returns a `TestResult` backed by a JavaScript `Promise` that would be discarded if called directly inside TestBalloon's `Unit`-returning `test { ... }`. Per [ADR-0028](../adr/0028-android-host-test-policy-and-ui-testing-module.md):
- **Shared Test-Only Helper (`ui-testing`)**: Depend on `//ui-testing` strictly under `test-dependencies:`.
- **Use `composeUiTest(...)` for Compose UI Tests**: Register Compose UI tests with `composeUiTest("...") { ... }` (available on `TestSuiteScope` and `TestFixture.Scope` for `asParameterForEach` / `asContextForEach`). It applies `testConfig.composeUiTest()` automatically and awaits `TestResult` completion on WasmJS. Direct imports or calls to `runComposeUiTest` outside `ui-testing` are forbidden by Detekt (`config/detekt/detekt-tests.yml`).
- **Use `TestConfig.composeUiTest()` on Circuit Presenter Suites**: Apply `testConfig = TestConfig.composeUiTest()` (`io.github.ptitjes.lava.ui.testing.composeUiTest`) to every TestBalloon suite that invokes `presenter.test` (Molecule):
  ```kotlin
  val MyFeatureCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {
      test("presenter emits state.") {
          // Circuit presenter.test
      }

      composeUiTest("renders UI.") {
          setContent { /* ... */ }
      }
  }
  ```
- **Keep Pure Tests Separate**: Do **not** mix pure-Kotlin, SQLite, serialization, state-holder, or Metro DI unit tests into `TestConfig.composeUiTest()` suites. Place them in dedicated common `test/` suites without `composeUiTest()` so they execute on all five targets including Android host-JVM.
- **Never Ship `ui-testing` in Production**: Never add `//ui-testing` or `$libs.testBalloon.framework.core` to production `dependencies:`.

---

## Multi-Peer Empirical Convergence

In a decentralized CRDT architecture, passing single-peer unit tests is insufficient. Agents must empirically prove that concurrent edits across distributed peers converge deterministically to identical states.

### Core Convergence Tests
Every CRDT data structure or synchronization channel must include tests verifying:
1. **Concurrent Mutations**: Multiple peers mutating the same entity or sequence concurrently converge to identical state once operations are synced.
2. **Order Independence**: Applying operation batches in different permutation orders on different peers yields bit-identical results.
3. **Partition & Reconnection**:
   - Peer A and Peer B disconnect (offline partition).
   - Both peers execute independent concurrent edits.
   - Partition heals; queues are flushed.
   - Both peers assert identical converged state.

---

## Deterministic In-Memory Virtual Transport

To ensure sub-second execution and avoid socket flakiness or OS port conflicts, multi-peer tests must use in-memory virtual transport:

1. **Single-Process Virtual Peers**: Instantiate multiple peer engine instances within a single test execution.
2. **In-Memory Message Routing**: Connect peers via in-memory channels or virtual Kuilt `Room` adapters.
3. **Step-Controlled Delivery**: Interleave message delivery explicitly to test worst-case causal races deterministically.

```kotlin
// Multi-peer test harness: use TestLavaWorkspace (core/src/TestLavaWorkspace.kt) and InMemoryMeshLoom
val network = InMemoryMeshNetwork()
val peerA = TestLavaWorkspace(peerId = "peer-a", loom = network.createLoom(PeerId("peer-a")))
val peerB = TestLavaWorkspace(peerId = "peer-b", loom = network.createLoom(PeerId("peer-b")))
```

---

## Persistence & Crash Recovery Checks

Any ticket introducing durable state changes (backed by `DurableStore` / `kuilt-store` or SQLite projections) must include restart verification:

1. Perform state modifications on an engine instance.
2. Close and dispose of the engine instance cleanly.
3. Instantiate a new engine instance pointing to the same storage path.
4. Assert that all Roots, Folders, DocRefs, and document sequences are restored completely with zero data loss.

---

## Desktop Key-Input UI Testing

Use the shared JVM helper (`composeKeyInputTest`, `KeyInputTestScope`, and `FocusManager.dispatchKeyEvent`) from `io.github.ptitjes.lava.ui.testing` (`ui-testing/src@jvm/KeyInputTestScope.kt`) to test `KeyEventType.Unknown` (`KEY_TYPED`) character commits, paired `KeyDown`/`KEY_TYPED` deduplication, and non-QWERTY layout-aware shortcuts:

```kotlin
composeKeyInputTest(
    "handles KEY_TYPED and layout-aware shortcuts.",
    content = { LavaTheme { MdEditorView(controller = ctrl) } },
) {
    assertTrue(dispatchTypedChar('h'))
    assertTrue(dispatchKey(key = Key.N, type = KeyEventType.KeyDown, codePoint = 'b'.code, isCtrlPressed = true))
    waitForIdle()
}
```

---

## Test Command Hierarchy

### 1. Fast Typechecking & Development Iteration Loop
- **Fast Typechecking**: There is no `./kotlin compile` command. To typecheck a module without running tests:
  ```bash
  ./kotlin build -m <module> -p jvm
  ```
- **Code Formatting**: Auto-format or verify formatting with `ktfmt` (see [`git.md`](git.md)):
  ```bash
  ./kotlin do ktfmtFormat -m <module>
  ./kotlin do ktfmtCheck -m <module>
  ```
- **Targeted Test Execution**: Run tests scoped to the module and suite/test currently being modified, or omit `TESTBALLOON_INCLUDE_PATTERNS` to run all tests in the target module and platform:
  ```bash
  ./kotlin test -m <module> -p jvm
  TESTBALLOON_INCLUDE_PATTERNS='<filter>' ./kotlin test -m <module> -p jvm
  ```
  - **Default Behavior**: The `./kotlin` test wrapper defaults `TESTBALLOON_INCLUDE_PATTERNS` to `*` when unset, so `./kotlin test -m <module> -p jvm` discovers and runs all tests in that module without extra environment variables. Do not use `--include-classes` or `--include-test` (TestBalloon suites are top-level properties, not JUnit classes).
  - **Filter Syntax**:
    - Whole suite: `TESTBALLOON_INCLUDE_PATTERNS='*TreeProjectionTest*' ./kotlin test -m core-tree -p jvm`
    - Multiple related suites in a single process (comma-separated globs): `TESTBALLOON_INCLUDE_PATTERNS='*TreeProjectionTest*,*ReplicatedTreeTest*' ./kotlin test -m core-tree -p jvm`
    - Single leaf test: `TESTBALLOON_INCLUDE_PATTERNS='*TreeProjectionTest*resolves lava:doc:<docId>*' ./kotlin test -m core-tree -p jvm`
    - All tests in a module: `./kotlin test -m <module> -p jvm` (or `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m <module> -p jvm`)
    - **Unsupported regex alternation**: `TESTBALLOON_INCLUDE_PATTERNS` uses glob patterns, not regular expressions. Pipe (`|`) regex alternation (e.g., `'*SuiteA*|*SuiteB*'`) is **unsupported** and will match nothing; use comma-separated patterns or a shared wildcard instead.
    - **Note on inner `testSuite("...")` names**: TestBalloon replaces ASCII spaces in inner `testSuite("...")` display names with non-breaking spaces (`\u00a0`). When matching an inner suite name, either use `*` instead of spaces (`*Canonical*URL*resolution*`) or match directly from the root suite name to the leaf `test("...")` name (`*TreeProjectionTest*resolves lava:doc:<docId>*`).

### 2. Pre-Resolution Gate
Before marking any ticket `Status: verifying` or `Status: resolved`, the agent must execute the full project check command (formatting, static analysis, and tests):
```bash
./kotlin check
```
Ticket resolution is strictly blocked if any formatting, static analysis, or module test check fails.
