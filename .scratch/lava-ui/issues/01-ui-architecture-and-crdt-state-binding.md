# UI Architecture, Circuit Presentation, and Reactive CRDT State Binding

Type: grilling
Status: unclaimed
Blocked by: 

## Question

How should Lava structure its presentation and UI architecture using Slack Circuit with Compose Multiplatform, and how should Circuit Presenters reactively bind to Kuilt's asynchronous CRDT state streams (`Fugue`, `MovableTree`, `EphemeralMap`) and SQLite derived projections without causing UI jank, race conditions, or memory leaks?

## Context & Objectives

To maximize responsiveness and developer velocity while minimizing cognitive friction and UI defects:
1. **Circuit Component Contracts**: Define the separation of concerns across Circuit `Screen`, `UiState`, `Presenter`, and `Ui` in a Kotlin Multiplatform context.
2. **Reactive CRDT State Ingestion**: Determine how asynchronous, high-frequency CRDT mutation events (from `kuilt-store`, `Quilter`, and `EphemeralMapTracker`) and SQLite derived projection queries (via SQLDelight `asFlow()`) are debounced, coalesced, and mapped into immutable Compose UI state models.
3. **Intent Dispatch & Mutation Pipeline**: Establish how user interactions (typing, moving nodes, changing roles) are dispatched from UI events back into Kuilt CRDT stores and projection pipelines without blocking the Compose main UI thread.
4. **Lifecycle & Resource Scoping**: Specify coroutine scope boundaries, cancellation, and resource cleanup across multi-window desktop environments and tabbed editor sessions.

## Notes from human

- Do we need an abstraction layer between Circuit Presenters and Kuilt CRDT stores?
