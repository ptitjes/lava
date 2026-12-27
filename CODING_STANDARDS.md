# Coding Standards

Authoritative entrypoint for **non-mechanical judgement calls** during implementation and `/code-review`.

> **Mechanical rules** (code formatting via `ktfmt`, direct Material 3 / `testTag` / `runBlocking` / `runComposeUiTest` import restrictions, and bans on debug `println`, `Dispatchers.Unconfined`, unsuppressed `catch (...: Throwable)`, and `InMemoryMeshLoom` type-checks in production code) are enforced automatically by `./kotlin check` (Detekt + `ktfmtCheck`) and are intentionally not duplicated here. Kotlin explicit API mode (`settings.kotlin.explicitApi: strict` in `config/common.module-template.yaml`, rolling out gradually from a temporary `warning` default) applies to all 22 `core-*` and `ui-*` library modules (`app/*` entrypoints stay `disable`; `build-logic/*` is outside the template), with any toolchain-blocked module pinned to `warning` with a tracked issue rather than blocking the shared flip and new opt-outs (`disable`) reviewed manually.

## Judgement-Call Standards

- **Domain Vocabulary**: [`CONTEXT.md`](CONTEXT.md) and [`docs/agents/domain.md`](docs/agents/domain.md) — Use canonical domain terms and avoid forbidden terms across code, comments, and UI copy.
- **CRDT & Architecture Invariants**: [`docs/agents/crdt-engineering.md`](docs/agents/crdt-engineering.md), [`docs/architecture/services-and-stores.md`](docs/architecture/services-and-stores.md), and [`docs/adr/`](docs/adr/) — Preserve causal compaction, delta `Patch` mutator semantics, Paired Anchors, and store/service boundaries.
- **Coroutine & Concurrency Discipline**: [`docs/agents/coroutines.md`](docs/agents/coroutines.md) — Inject `CoroutineScope` / `CoroutineDispatcher`, propagate `CancellationException`, keep `Flow` state hot/cold as specified, and close scoped resources cleanly.
- **UI & Circuit Conventions**: [`docs/agents/ui-components.md`](docs/agents/ui-components.md) — Follow Circuit Screen/State/Event/Presenter contracts, Metro DI codegen, `LavaUiKit` / `LavaTheme` token usage, and caller-provided `Modifier` conventions.
- **Testing Conventions**: [`docs/agents/testing.md`](docs/agents/testing.md) — Follow TestBalloon suite structure, descriptive test naming, simulation/convergence checks, and verification criteria.
- **Diff Integrity**: Reject relaxed assertions or widened timeouts in existing tests unless explicitly justified by the ticket, and reject unrequested edits to security/admission policies, transport test doubles, or unrelated Domain Stores made to work around a failing test.
