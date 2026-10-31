# Git & Conventional Commits

Git conventions, commit message structures, and repository hygiene rules for autonomous coding agents.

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

Use the affected module as the scope to maintain clear architectural boundaries:

| Scope | Target Component |
|---|---|
| **`core`** | `core/` module: Lava engine facade, session coordination, SQLite projections, domain schemas |
| **`ext-tree`** | `kuilt-ext/kuilt-ext-tree`: Hierarchical tree CRDT and node metadata |
| **`ext-rich-text`** | `kuilt-ext/kuilt-ext-rich-text`: Sequence rich-text, paired anchors, and local undo |
| **`ext-identity`** | `kuilt-ext/kuilt-ext-identity`: Two-tier keys, device certificates, and QR pairing |
| **`ext-access`** | `kuilt-ext/kuilt-ext-access`: Replicated access policies and key epoch ratchets |
| **`ext-projector`** | `kuilt-ext/kuilt-ext-projector`: Asynchronous debounced projection pipeline |
| **`build`** | Build setup, `libs.versions.toml`, Gradle scripts, toolchain wrappers |

---

## Commit Cadence: Atomic Criteria Commits

1. **Commit per Criterion**: Commit logically as each acceptance criterion in the active ticket is fulfilled and verified.
2. **Always Green**: Run the targeted test suite before committing:
   ```bash
   TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m <module> -p jvm
   ```
   Do not commit broken or uncompilable code.
3. **Bisectable History**: Keep commits focused on a single change so regressions can be isolated cleanly.

---

## Linking Tickets & Footers

Always tie commits back to the active ticket in `.scratch/<feature-slug>/issues/`:

### Subject Reference
Include the ticket number directly in the subject line:
```
feat(ext-tree): implement cycle-safe tree moves (#02)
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
