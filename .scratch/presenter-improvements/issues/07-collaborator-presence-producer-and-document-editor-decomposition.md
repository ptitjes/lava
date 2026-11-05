# 07: Shared CollaboratorPresenceStateProducer & Document Editor Decomposition

**What to build:** A shared `CollaboratorPresenceStateProducer` encapsulates live `Collaborator Roster` avatars, scrollbar markers, and `Follow Mode` viewport tracking over `Rope` coordinates, while `DocumentEditorPresenter` is decomposed into focused composable state producers and event handlers over a unified `DocumentSession` without dummy `MutableStateFlow` allocations.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**Status:** ready-for-agent

- [ ] A reusable `CollaboratorPresenceStateProducer` (or composable presence producer) computes `CollaboratorRosterItem`s, `ScrollbarMarker`s, `Presence Density Mode` filtering, incognito toggling, and `Follow Mode` leader scroll tracking from document presence and `Rope` state.
- [ ] `DocumentEditorPresenter` extracts `StageEditorController` lifecycle management and Table of Contents (`TocEntry` / `TocNode`) observation into dedicated `@Composable` helpers without allocating dummy `MutableStateFlow` instances when in plain-text stage.
- [ ] All editing mutations (`InsertText`, `DeleteText`, `Undo`, `Redo`), caret/viewport broadcasts, and `Fragment` / `Canonical URL` / `Path Alias` navigation actions are delegated to focused handler functions operating over a unified `DocumentSession` contract.
- [ ] Document Editor UI and Circuit presenter tests verify rich-text and plain-text editing, undo/redo, Table of Contents updates, `Collaborator Roster` presence states, `Follow Mode` auto-scrolling, and `Fragment` resolution.
