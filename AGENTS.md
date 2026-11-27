# Agent Instructions

Operational guidelines and conventions for agents working in this repository.

## Context Pointers

- **Tickets & Workflow**: [`docs/agents/workflow.md`](docs/agents/workflow.md) — Read before claiming, implementing, verifying, or resolving any GitHub issue.
- **Issue Tracker Reference**: [`docs/agents/issue-tracker.md`](docs/agents/issue-tracker.md) — GitHub Issues conventions via `gh` CLI and wayfinding operations.
- **Triage Labels**: [`docs/agents/triage-labels.md`](docs/agents/triage-labels.md) — Canonical triage label vocabulary (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`).
- **Git & Commits**: [`docs/agents/git.md`](docs/agents/git.md) — Read before creating or cleaning up worktrees, naming branches, cherry-picking, staging changes, formatting code with ktfmt, drafting commit messages, applying module scopes, or structuring trailers.
- **CRDT & Architecture**: [`docs/agents/crdt-engineering.md`](docs/agents/crdt-engineering.md) — Read when modifying `core` CRDT types (`Quilted` / `OpLogCrdt`), delta `Patch` mutators, causal compaction, Paired Anchors, or replicators.
- **Services & Domain Stores**: [`docs/architecture/services-and-stores.md`](docs/architecture/services-and-stores.md) — Architecture overview of Domain Stores (`*Store`), Replication Services, and UI-facing Coordinators.
- **Coroutines**: [`docs/agents/coroutines.md`](docs/agents/coroutines.md) — Read when injecting `CoroutineScope` / `CoroutineDispatcher`, writing `suspend` I/O or Domain Store mutations, handling `CancellationException`, exposing `Flow` state, or closing scoped resources.
- **Libraries**: [`docs/agents/libraries.md`](docs/agents/libraries.md) — Read before searching candidate libraries or inspecting external dependency APIs and sources.
- **UI & Circuit**: [`docs/agents/ui-components.md`](docs/agents/ui-components.md) — Read when modifying `app/` UI code, or authoring Circuit screens, nested State/Event contracts, presenters with Metro DI codegen, Compose UI components, theme tokens, or UI tests.
- **Testing**: [`docs/agents/testing.md`](docs/agents/testing.md) — Read before authoring TestBalloon suites, naming tests, writing simulation checks, or verifying completion criteria.
- **Domain Docs & Vocabulary**: [`CONTEXT.md`](CONTEXT.md) and [`docs/agents/domain.md`](docs/agents/domain.md) — Authoritative domain terminology, explicit forbidden terms, and domain-doc consumption rules.
- **Architectural Decisions**: [`docs/adr/`](docs/adr/) — Authoritative decision records.
