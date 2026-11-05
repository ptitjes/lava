# Presenter Improvements Specification (`presenter-improvements`)

## Problem Statement

An audit of the 9 Circuit presenters in `app/shared` against the [Slack Circuit Scaling Presenters (`presenter-patterns`)](https://slackhq.github.io/circuit/docs/presenter-patterns/) guide identified four recurring complexity smells:

1. **Monolithic `present()` Methods & Retained State Sprawl**: Presenters declare 8–21 `retain { mutableStateOf(...) }` variables, reactive stream observers, lifecycle effects, and 50–250 line inline `eventSink` lambdas inside a single `present()` body.
2. **Event Sink Explosion**: Because form inputs, modal visibility flags, inline rename fields, and drag states are stored as flat `mutableStateOf` variables inside `present()`, each requires dedicated `Open...`, `Dismiss...`, `Update...`, and `Submit...` events on the parent screen contract.
3. **Boolean Flag Soup & Flat Bag-of-Nullables States**: Mutually exclusive modes, dialogs, confirmation prompts, and drag states are flattened into 15–28 properties on a single `Screen.State` data class.
4. **Duplicated Cross-Screen State Producers & Leaky Repository Casts**: Multiple presenters duplicate identical reactive stream combinations (`Contact Card` mapping, per-root `Tree Node` observation) and downcast domain repository interfaces to concrete `Lava*` implementations.

## Target Architecture & Patterns

1. **Metro `@CircuitInject` Hygiene & Clean Repository Contracts**:
   - Rely exclusively on Metro `@CircuitInject` multi-bound `Presenter.Factory` and `Ui.Factory` sets in `AppGraph`.
   - Expose all required title, `DocumentSession`, and `Root Content Key` operations on domain repository interfaces so presenters never downcast to concrete implementations.
2. **Pattern 1 — Decomposed Composable Helpers & Retained State Holders**:
   - Break large `present()` bodies into focused `@Composable private fun` helpers (`presentHostEnroll`, `presentScannerAuthorize`, `presentDeviceManagement`, `rememberStageController`, `observeTocSnapshot`).
   - Encapsulate cohesive mutable UI state (`ImportContactFormState`, `JoinRootDialogStateHolder`, `TreeSelectionStateHolder`, `EditorGridStateHolder`, `NavigationHistoryState`) into retained state holder classes with dedicated mutation methods.
   - Replace retained coroutine `Job?` variables in `mutableStateOf` with declarative, keyed `LaunchedEffect` and `produceRetainedState` blocks.
3. **Pattern 2 — Composite Presenters**:
   - Extract `SecondaryInspectorPresenter` from `WorkbenchPresenter` so knowledge-graph SQLite queries (`SearchRepository` backlink/reference/assertion/mention flows) are only observed when the Secondary Inspector or Backlinks view is active.
4. **Pattern 3 — Shared `StateProducer`s**:
   - `ContactsStateProducer`: Shared by `PeerKeyringPresenter` and `RootAccessPolicyPresenter`.
   - `WorkspaceTreeStateProducer`: Shared by `TreeNavigatorPresenter` and `EditorGridPresenter`.
   - `CollaboratorPresenceStateProducer`: Shared by `DocumentEditorPresenter` and `SecondaryInspectorPresenter` (`ROSTER` tab).
   - `BreadcrumbStateProducer`: Extracted from `WorkbenchPresenter`.
5. **Type-Safe Sealed Sub-States**:
   - Replace flat boolean flags with sealed sub-states across `OmnisearchScreen`, `NetworkDiagnosticsScreen`, `PeerKeyringScreen`, `RootAccessPolicyScreen`, `DevicePairingScreen`, `TreeNavigatorScreen`, `EditorGridScreen`, and `WorkbenchScreen`.

## Dependency Graph of Tickets

```mermaid
flowchart TD
    T01[01: Circuit DI & Repository Contract Prefactor] --> T03[03: Network Diagnostics Sealed Status & Event Cleanup]
    T01 --> T05[05: Root Access Policy Sealed Dialogs & Reactive Invites]
    T04[04: ContactsStateProducer & Peer Keyring Dialogs] --> T05
    T01 --> T07[07: CollaboratorPresenceStateProducer & Document Editor Decomposition]
    T01 --> T08[08: WorkspaceTreeStateProducer & Tree Navigator State Holders]
    T08 --> T09[09: Editor Grid State Holder & Decomposed Effects]
    T07 --> T10[10: Workbench Composite Inspector & Navigation History]
    T08 --> T10
    T02[02: Omnisearch Debounced Flow & Sealed Mode]
    T06[06: Device Pairing Declarative Sessions & Sealed Modes]
```
