# Agent Workflow

Operational lifecycle for autonomous coding agents implementing tickets in `.scratch/<feature-slug>/issues/`.

## Ticket Lifecycle

Every ticket progresses through a deterministic four-state pipeline:

```
ready-for-agent  ──►  claimed  ──►  verifying  ──►  resolved
```

1. **`ready-for-agent`**: The ticket is open, unblocked, and waiting for an agent.
2. **`claimed`**: An agent has actively claimed the ticket and is implementing changes.
3. **`verifying`**: Implementation is finished; the agent is running test suites, `/code-review`, logging review findings in `## Comments`, and verifying empirical convergence.
4. **`resolved`**: All acceptance criteria are checked `[x]`, review critiques are documented under `## Comments`, test proof is documented in `## Resolution`, and `.scratch/<feature-slug>/map.md` (if present) is updated.

---

## Execution Steps

### 1. Scan the Frontier

1. Open `.scratch/<feature-slug>/spec.md` directly and list tickets in `.scratch/<feature-slug>/issues/` (using `glob_search` with `path = ".scratch/<feature-slug>/issues"`, not a repo-wide `**/*` glob).
2. Locate the target ticket (or lowest-numbered ticket) where:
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
5. Maintain a tight feedback loop by running fast typechecks and targeted single-suite tests (see [`testing.md`](testing.md)):
   ```bash
   ./kotlin build -m <module> -p jvm
   TESTBALLOON_INCLUDE_PATTERNS='*<SuiteName>*' ./kotlin test -m <module> -p jvm
   ```
6. Format modified sources with `ktfmt` before committing:
   ```bash
   ./kotlin do ktfmtFormat -m <module>
   ```
7. Commit progress atomically per completed acceptance criterion following [`git.md`](git.md).

### 4. Verify

1. Update the status header:
   ```markdown
   Status: verifying
   ```
2. Verify code formatting across all modules:
   ```bash
   ./kotlin do ktfmtCheck
   ```
3. Run the module and multiplatform test suites per [`testing.md`](testing.md):
   ```bash
   TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test
   ```
4. Validate multi-peer convergence and persistence recovery per [`testing.md`](testing.md).
5. Execute `/code-review` by spawning both the **Standards Reviewer** and **Spec Reviewer** subagents in parallel against the committed diff, and fix all hard violations and spec divergences before resolving the ticket.
6. **Persist Review Feedback**: Append a concise markdown summary of findings from `/code-review` (standards critique, spec compliance, and remediation commits) under a `## Comments` heading in the ticket file (`.scratch/<feature-slug>/issues/<NN>-<slug>.md`). Preserving review comments directly on the ticket ensures critique and rationale remain accessible to future agents rather than remaining ephemeral subagent output.

### 5. Document Resolution

1. Check every acceptance checkbox in the ticket:
   ```markdown
   - [x] Criterion 1
   - [x] Criterion 2
   ```
2. Verify that `/code-review` feedback and remediation commits are documented under `## Comments`.
3. Append a `## Resolution` section at the end of the ticket:
   ```markdown
   ## Resolution

   ### Summary of Changes
   - <High-level description of what was implemented>

   ### Key Files Touched
   - `<path/to/File.kt>`: <Role in the solution>

   ### Verification Evidence
   - Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test`
   - Result: All test suites passed without regressions (including multi-peer convergence and persistence checks).
   ```

### 6. Mark Resolved & Update Map

1. Update the ticket header:
   ```markdown
   Status: resolved
   ```
2. If `.scratch/<feature-slug>/map.md` exists, open it and under the `## Decisions so far` section append an entry linking the resolved ticket:
   ```markdown
   - [<Ticket Title>](issues/<ticket-file>.md): <One-sentence summary of the implemented capability and verification outcome>.
   ```
