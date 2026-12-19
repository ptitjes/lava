# Agent Workflow

Operational lifecycle for autonomous coding agents implementing GitHub Issues (see [`issue-tracker.md`](issue-tracker.md)).

## Ticket Lifecycle

Every issue progresses through a deterministic pipeline on GitHub:

1. **`ready-for-agent`**: The issue is open, unblocked, and labelled `ready-for-agent`.
2. **Claimed**: An agent has assigned the issue to itself (`gh issue edit <number> --add-assignee @me`) and is implementing changes.
3. **Verifying**: Implementation is finished; the agent is running test suites, `/code-review`, and verifying empirical convergence.
4. **Resolved**: All acceptance criteria are satisfied, review critiques and verification evidence are posted via `gh issue comment <number> --body "..."`, and the issue is closed via `gh issue close <number>`.

---

## Execution Steps

### 1. Scan the Frontier

1. List open, unblocked issues labelled `ready-for-agent`:
   ```bash
   gh issue list --state open --label ready-for-agent --json number,title,assignees,labels
   ```
2. Read the target issue and its comments:
   ```bash
   gh issue view <number> --comments
   ```
3. Read the issue's user story and acceptance criteria carefully.

### 2. Claim the Issue

1. Assign the issue to yourself before making code modifications:
   ```bash
   gh issue edit <number> --add-assignee @me
   ```

### 3. Implement & Iterate

1. Consult [`crdt-engineering.md`](crdt-engineering.md) for module boundaries and CRDT invariants.
2. Consult [`coroutines.md`](coroutines.md) when injecting `CoroutineScope` / `CoroutineDispatcher`, writing `suspend` I/O or Domain Store mutations, handling `CancellationException`, exposing `Flow` state, or closing scoped resources.
3. Consult [`ui-components.md`](ui-components.md) when authoring or modifying UI components, Circuit screens/presenters, theme tokens, or UI tests.
4. Search candidate libraries or inspect external APIs and sources following [`libraries.md`](libraries.md). Before adding custom retry loops, polling, or timeout wrappers around third-party protocols (such as Kuilt), inspect the library's actual implementation first.
5. Maintain a tight feedback loop by running fast typechecks and targeted single-suite tests (see [`testing.md`](testing.md)):
   ```bash
   ./kotlin build -m <module> -p jvm
   TESTBALLOON_INCLUDE_PATTERNS='*<SuiteName>*' ./kotlin test -m <module> -p jvm
   ```
6. **Scope & Bail-Out Rule**: If making tests pass appears to require weakening existing assertions, widening timeouts, or editing unrelated Domain Stores or admission policies, **stop and report the conflict** instead of patching around it.
7. Format modified sources with `ktfmt` before committing:
   ```bash
   ./kotlin do ktfmtFormat -m <module>
   ```
8. Commit progress atomically per completed acceptance criterion following [`git.md`](git.md).

### 4. Verify

1. Run the full project check suite (formatting, static analysis, and tests) per [`testing.md`](testing.md):
   ```bash
   ./kotlin check
   ```
2. Validate multi-peer convergence and persistence recovery per [`testing.md`](testing.md).
3. Execute `/code-review` by spawning both the **Standards Reviewer** and **Spec Reviewer** subagents in parallel against the committed diff, and fix all hard violations and spec divergences before resolving the issue.

### 5. Document Resolution & Close Issue

1. Post a concise summary of changes, `/code-review` findings, and verification evidence on the GitHub issue:
   ```bash
   gh issue comment <number> --body "..."
   ```
2. Close the issue:
   ```bash
   gh issue close <number>
   ```
   If the issue is part of a wayfinder map, also update the map's `Decisions so far` section per [`issue-tracker.md`](issue-tracker.md).
