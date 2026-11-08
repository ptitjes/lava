# Agent Playbook

This directory contains the operational execution playbook for autonomous coding agents. Architecture decisions and domain vocabularies reside in their respective authoritative sources; this playbook defines execution mechanics.

## Documentation Modules

| Leading Word | Document | Primary Trigger / When to Read |
|---|---|---|
| **Workflow** | [`workflow.md`](workflow.md) | Picking up a ticket, transitioning states, verifying completion criteria, and updating tracking maps. |
| **Git** | [`git.md`](git.md) | Staging changes, formatting code with ktfmt, drafting Conventional Commits, formatting module scopes, and structuring trailers. |
| **Engineering** | [`crdt-engineering.md`](crdt-engineering.md) | Authoring `core` CRDT data structures, package layout, Lamport causality, and paired anchors. |
| **Coroutines** | [`coroutines.md`](coroutines.md) | Injecting `CoroutineScope` / `CoroutineDispatcher`, writing `suspend` I/O or repository mutations, handling `CancellationException`, exposing `Flow` state, and closing scoped resources. |
| **Libraries** | [`libraries.md`](libraries.md) | Searching candidate libraries via Klibs MCP, and inspecting dependency APIs, signatures, and sources via Kotlin Lib MCP. |
| **UI & Circuit** | [`ui-components.md`](ui-components.md) | Modifying `app/` UI code, or authoring Circuit screens, nested State/Event contracts, presenters with Metro DI codegen, Compose components, theme tokens, and UI tests. |
| **Testing** | [`testing.md`](testing.md) | Authoring TestBalloon suites and names, writing peer simulations or persistence checks, and running test commands. |
| **Tracker** | [`issue-tracker.md`](issue-tracker.md) | Reference for `.scratch/` file layouts and wayfinder operations. |

## External Sources of Truth

- **Domain Language**: [`CONTEXT.md`](../../CONTEXT.md) defines canonical terminology and forbidden terms (e.g., use **Root**, avoid "workspace"; use **DocRef**, avoid "file").
- **Architecture**: [`docs/adr/`](../adr/) records finalized decisions (`0001` through `0018`).
- **Specification**: `.scratch/<feature-slug>/spec.md` and `.scratch/<feature-slug>/map.md` (see [`issue-tracker.md`](issue-tracker.md)) record active feature goals, issues, and closed decisions.
