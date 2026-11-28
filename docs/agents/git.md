# Git & Conventional Commits

Git conventions, worktree/branch naming, commit message structures, and repository hygiene rules for autonomous coding agents.

## Worktrees & Branches

- **Worktree location**: Create git worktrees in a sibling directory next to the repository root: `../lava-<issue>-<slug>`.
- **Branch naming**: Name branches `<type>/<issue>-<slug>` using a Conventional Commits `<type>`, the GitHub issue number, and a short lowercase kebab-case slug (for example, `feat/42-sync-engine`).

```bash
git worktree add ../lava-42-sync-engine -b feat/42-sync-engine
```

- **Cherry-pick & cleanup**: When asked to cherry-pick a worktree branch into the base branch, complete all three steps from the base branch:
  ```bash
  git cherry-pick <commit>...
  git worktree remove ../lava-<issue>-<slug>
  git branch -D <type>/<issue>-<slug>
  ```

---

## Commit Message Format

All commits must follow the [Conventional Commits](https://www.conventionalcommits.org/) specification:

```
<type>(<scope>): <short imperative description>

[optional body explaining motivation and trade-offs]

[optional footers: issue references, co-authors]
```

### Types

- **`feat`**: New user-facing or API capability.
- **`fix`**: Bug fix or behavioral correction.
- **`test`**: Adding or updating tests.
- **`refactor`**: Code changes that neither fix a bug nor add a feature.
- **`docs`**: Documentation changes only.
- **`chore`**: Build configuration, dependency bumps, or toolchain scripts.
- **`perf`**: Performance improvements.

### Architectural Scopes

Use the affected module (or module family) as the scope to maintain clear architectural boundaries (see [ADR-0026](../adr/0026-multi-module-kmp-architecture.md)):

| Scope | Target Component |
|---|---|
| **`core` / `core-*`** | `core-*` root modules (`core-foundation`, `core-text`, `core-format`, `core-editor`, `core-identity`, `core-settings`, `core-document`, `core-tree`, `core-sync`, `core-runtime`) |
| **`ui` / `ui-*` / `app`** | `ui-*` root modules (`ui-icons`, `ui-kit`, `ui-contracts`, `ui-editor`, `ui-tree`, `ui-grid`, `ui-workbench`, `ui-identity`, `ui-settings`, `ui-app`) and `app/{desktopApp,androidApp,iosApp,webApp}` platform shells |
| **`build`** | Build setup, `project.yaml`, module templates, `libs.versions.toml`, `build-logic/`, `.githooks/`, toolchain scripts |

---

## Code Formatting: ktfmt

All Kotlin sources are formatted with [ktfmt](https://github.com/facebook/ktfmt) using `kotlinlang` style (4-space indent, 120 max width, trailing commas managed, unused imports removed).

### Formatting Commands
- **Auto-format modified module**:
  ```bash
  ./kotlin do ktfmtFormat -m <module>
  ```
- **Auto-format whole project**:
  ```bash
  ./kotlin do ktfmtFormat
  ```
- **Check formatting without writing changes**:
  ```bash
  ./kotlin do ktfmtCheck -m <module>
  ./kotlin do ktfmtCheck
  ```

---

## Commit Cadence: Atomic Criteria Commits

1. **Commit per Criterion**: Commit logically as each acceptance criterion in the active ticket is fulfilled and verified.
2. **Always Green & Cleanly Formatted**: Auto-format code and run the targeted test suite before committing:
   ```bash
   ./kotlin do ktfmtFormat -m <module>
   TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m <module> -p jvm
   ```
   Do not commit broken, unformatted, or uncompilable code.
3. **Bisectable History**: Keep commits focused on a single change so regressions can be isolated cleanly.

---

## Linking Issues & Footers

Always tie commits back to the active GitHub issue:

### Subject Reference
Include the ticket number directly in the subject line:
```
feat(core): implement cycle-safe tree moves (#02)
```

### Footer References & Co-Authorship
When closing or referencing tickets, use standard trailers:
```
feat(core): add SQLite full-text search projection pipeline

Implement debounced projection from CRDT events into SQLite FTS5 table
with BM25 ranking and snippet generation.

Refs: #07
Co-authored-by: Junie <junie@jetbrains.com>
```

When committing from Junie, append the co-author flag:
```bash
git commit -m "feat(core): ..." --trailer "Co-authored-by: Junie <junie@jetbrains.com>"
```
