# Testing & Empirical Convergence

Verification standards, TestBalloon DSL conventions, simulation patterns, and testing command hierarchies for autonomous coding agents.

## Test Framework & TestBalloon DSL

All test suites in this repository use [TestBalloon](https://github.com/infix-de/testBalloon) rather than legacy `kotlin.test` annotations (`@Test`) or coroutine test runners (`runTest`).

### 1. Amper Module Configuration (`module.yaml`)
To maximize build cache efficiency and maintain strict dependency isolation, configure TestBalloon cleanly:
- **Test Dependencies**: Declare `$libs.testBalloon.framework.core` strictly under `test-dependencies`.
- **Compiler Plugin**: Declare `$libs.testBalloon.compiler.plugin` strictly under `test-settings.kotlin.compilerPlugins`.

```yaml
test-dependencies:
  - $libs.testBalloon.framework.core

test-settings:
  kotlin:
    compilerPlugins:
      - $libs.testBalloon.compiler.plugin
  jvm:
    test:
      freeJvmArgs:
        - "-Xmx4g"
```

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
// Example pattern: In-memory multi-peer test harness
val transport = VirtualMemoryTransport()
val peerA = LavaEngine.createVirtual(peerId = "peer-a", transport)
val peerB = LavaEngine.createVirtual(peerId = "peer-b", transport)

// Disconnect transport to simulate offline partition
transport.partition("peer-a", "peer-b")

peerA.createFolder(parent = rootId, name = "Research")
peerB.createFolder(parent = rootId, name = "Notes")

// Heal partition and exchange all buffered operations
transport.healAndSync()

assertEquals(peerA.listTree(rootId), peerB.listTree(rootId))
```

---

## Persistence & Crash Recovery Checks

Any ticket introducing durable state changes (backed by `DurableStore` / `kuilt-store` or SQLite projections) must include restart verification:

1. Perform state modifications on an engine instance.
2. Close and dispose of the engine instance cleanly.
3. Instantiate a new engine instance pointing to the same storage path.
4. Assert that all Roots, Folders, DocRefs, and document sequences are restored completely with zero data loss.

---

## Test Command Hierarchy

### 1. Development Iteration Loop
Run tests scoped to the module currently being modified for fast feedback:
```bash
TESTBALLOON_INCLUDE_PATTERNS='<filter>' ./kotlin test -m <module> -p <target>
```
where `<filter>` is a filter that matches the name of the test suite or test case you want to run.

`TESTBALLOON_INCLUDE_PATTERNS` specifies the test paths to execute, with path components separated by `|`, and a wildcard `*` matching across path components. In order to run individual tests or a subset of tests, you can supply an environment variable `TESTBALLOON_INCLUDE_PATTERNS='*|my test name'`.

If you want to select all tests in a module, you can use `*` as the filter. For example, `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core` will run all tests in the `core` module for all targets.

Examples:
- `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core` # runs all tests in the `core` module for all targets
- `TESTBALLOON_INCLUDE_PATTERNS='*Durable store|reads, writes, lists, and deletes key-value entries.*' ./kotlin test -m kuilt-ext-tree -p jvm` # runs a single test from the 'Durable store' test suite in the `kuilt-ext-tree` module for the jvm target

### 2. Pre-Resolution Gate
Before marking any ticket `Status: verifying` or `Status: resolved`, the agent must execute and pass the full project test suite:
```bash
TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test
```
Ticket resolution is strictly blocked if any module test fails.
