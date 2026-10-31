# Agent Instructions

Operational guidelines and conventions for agents working in this repository.

## Context Pointers

- **Tickets & Workflow**: [`docs/agents/workflow.md`](docs/agents/workflow.md) — Read before claiming, implementing, verifying, or resolving any issue in `.scratch/<feature>/issues/`.
- **Git & Commits**: [`docs/agents/git.md`](docs/agents/git.md) — Read before staging changes, drafting commit messages, applying module scopes, or structuring trailers.
- **CRDT & Architecture**: [`docs/agents/crdt-engineering.md`](docs/agents/crdt-engineering.md) — Read when building or modifying `kuilt-ext-*` modules, `Quilted` / `OpLogCrdt` types, delta `Patch` mutators, causal compaction, Paired Anchors, or `core` replicators.
- **Coroutines**: [`docs/agents/coroutines.md`](docs/agents/coroutines.md) — Read when injecting `CoroutineScope` / `CoroutineDispatcher`, writing `suspend` I/O or repository mutations, handling `CancellationException`, exposing `Flow` state, or closing scoped resources.
- **Libraries**: [`docs/agents/libraries.md`](docs/agents/libraries.md) — Read before searching candidate libraries or inspecting external dependency APIs and sources.
- **UI & Circuit**: [`docs/agents/ui-components.md`](docs/agents/ui-components.md) — Read when modifying `app/` UI code, or authoring Circuit screens, nested State/Event contracts, presenters with Metro DI codegen, Compose UI components, theme tokens, or UI tests.
- **Testing**: [`docs/agents/testing.md`](docs/agents/testing.md) — Read before authoring TestBalloon suites, naming tests, writing simulation checks, or verifying completion criteria.
- **Issue Tracker Reference**: [`docs/agents/issue-tracker.md`](docs/agents/issue-tracker.md) — Reference for `.scratch/` directory conventions and wayfinding operations.
- **Domain Vocabulary**: [`CONTEXT.md`](CONTEXT.md) — Authoritative domain terminology and explicit forbidden terms.
- **Architectural Decisions**: [`docs/adr/`](docs/adr/) — Authoritative decision records (`0001` through `0018`).
- **Technical Specification**: [`.scratch/<feature-slug>/spec.md`](docs/agents/issue-tracker.md) and [`.scratch/<feature-slug>/map.md`](docs/agents/issue-tracker.md) — Active feature specification, issues, and effort map.
