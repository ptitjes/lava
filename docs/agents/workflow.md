# Agent Workflow

Operational lifecycle for autonomous coding agents implementing tickets in `.scratch/lava/issues/`.

## Ticket Lifecycle

Every ticket progresses through a deterministic four-state pipeline:

```
ready-for-agent  ──►  claimed  ──►  verifying  ──►  resolved
```

1. **`ready-for-agent`**: The ticket is open, unblocked, and waiting for an agent.
2. **`claimed`**: An agent has actively claimed the ticket and is implementing changes.
3. **`verifying`**: Implementation is finished; the agent is running test suites and verifying empirical convergence.
4. **`resolved`**: All acceptance criteria are checked `[x]`, test proof is documented in `## Resolution`, and `.scratch/lava/map.md` is updated.

---

## Execution Steps

### 1. Scan the Frontier

1. Open `.scratch/lava/issues/`.
2. Locate the lowest-numbered ticket where:
   - `Status: ready-for-agent`
   - `Blocked by:` is either `None` or lists tickets that are all marked `Status: resolved`.
3. Read the ticket's user story and acceptance criteria carefully.

### 2. Claim the Ticket

1. Open the selected ticket file.
2. Update the status header:
   ```markdown
   Status: claimed
   ```
3. Save the file before making code modifications.

### 3. Implement & Iterate

1. Consult [`crdt-engineering.md`](crdt-engineering.md) for module boundaries and CRDT invariants.
2. Consult [`coroutines.md`](coroutines.md) when injecting `CoroutineScope` / `CoroutineDispatcher`, writing `suspend` I/O or repository mutations, handling `CancellationException`, exposing `Flow` state, or closing scoped resources.
3. Consult [`ui-components.md`](ui-components.md) when authoring or modifying UI components, Circuit screens/presenters, theme tokens, or UI tests.
4. Search candidate libraries or inspect external APIs and sources following [`libraries.md`](libraries.md).
5. Maintain a tight feedback loop by running targeted tests:
   ```bash
   ./kotlin test -m <module>
   ```
6. Commit progress atomically per completed acceptance criterion following [`git.md`](git.md).

### 4. Verify

1. Update the status header:
   ```markdown
   Status: verifying
   ```
2. Run the full multiplatform test suite:
   ```bash
   ./kotlin test
   ```
3. Validate multi-peer convergence and persistence recovery per [`testing.md`](testing.md).

### 5. Document Resolution

1. Check every acceptance checkbox in the ticket:
   ```markdown
   - [x] Criterion 1
   - [x] Criterion 2
   ```
2. Append a `## Resolution` section at the end of the ticket:
   ```markdown
   ## Resolution

   ### Summary of Changes
   - <High-level description of what was implemented>

   ### Key Files Touched
   - `<path/to/File.kt>`: <Role in the solution>

   ### Verification Evidence
   - Command: `./kotlin test`
   - Result: All test suites passed without regressions (including multi-peer convergence and persistence checks).
   ```

### 6. Mark Resolved & Update Map

1. Update the ticket header:
   ```markdown
   Status: resolved
   ```
2. Open `.scratch/lava/map.md`.
3. Under the `## Decisions so far` section, append an entry linking the resolved ticket:
   ```markdown
   - [<Ticket Title>](issues/<ticket-file>.md): <One-sentence summary of the implemented capability and verification outcome>.
   ```
