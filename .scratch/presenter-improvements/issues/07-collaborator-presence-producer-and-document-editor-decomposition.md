# 07: Shared CollaboratorPresenceStateProducer & Document Editor Decomposition

**What to build:** A shared `CollaboratorPresenceStateProducer` encapsulates live `Collaborator Roster` avatars, scrollbar markers, and `Follow Mode` viewport tracking over `Rope` coordinates, while `DocumentEditorPresenter` is decomposed into focused composable state producers and event handlers over a unified `DocumentSession` without dummy `MutableStateFlow` allocations.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**Status:** resolved

- [x] A reusable `CollaboratorPresenceStateProducer` (or composable presence producer) computes `CollaboratorRosterItem`s, `ScrollbarMarker`s, `Presence Density Mode` filtering, incognito toggling, and `Follow Mode` leader scroll tracking from document presence and `Rope` state.
- [x] `DocumentEditorPresenter` extracts `StageEditorController` lifecycle management and Table of Contents (`TocEntry` / `TocNode`) observation into dedicated `@Composable` helpers without allocating dummy `MutableStateFlow` instances when in plain-text stage.
- [x] All editing mutations (`InsertText`, `DeleteText`, `Undo`, `Redo`), caret/viewport broadcasts, and `Fragment` / `Canonical URL` / `Path Alias` navigation actions are delegated to focused handler functions operating over a unified `DocumentSession` contract.
- [x] Document Editor UI and Circuit presenter tests verify rich-text and plain-text editing, undo/redo, Table of Contents updates, `Collaborator Roster` presence states, `Follow Mode` auto-scrolling, and `Fragment` resolution.

## Resolution

- Extracted `CollaboratorPresenceStateProducer` (`app/shared/src/ui/screens/editor/CollaboratorPresenceStateProducer.kt`) as an `@Inject` Circuit state producer managing collaborator roster items, scrollbar markers, presence density filtering, incognito mode, collaborator jumps, and follow mode leader viewport tracking over CRDT `Rope` coordinates.
- Introduced `DocumentSession` and `DefaultDocumentSession` contract (`app/shared/src/ui/screens/editor/DocumentSession.kt`) encapsulating document store, presence service, tree store, and stage editor controller interactions.
- Extracted focused event handlers `handleEditingMutation`, `handleCaretUpdate`, and `handleNavigationAction` operating over `DocumentSession` with automatic follow mode disengagement on local editing actions.
- Decomposed `DocumentEditorPresenter` (`app/shared/src/ui/screens/editor/DocumentEditorPresenter.kt`) into `@Composable` lifecycle helper `rememberStageController` and TOC observation helper `observeTocSnapshot`, avoiding dummy `MutableStateFlow` allocations in plain-text stages.
- Added comprehensive Circuit presenter test suites in `DocumentEditorCircuitTest.kt` verifying plain-text and rich-text editing, undo/redo, Table of Contents hierarchy, fragment resolution, URL generation, presence density filtering, incognito toggling, and follow mode auto-scrolling. Verified Metro multibindings via `MetroAppGraphHierarchyTest`.
