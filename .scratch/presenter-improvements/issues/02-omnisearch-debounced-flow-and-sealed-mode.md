# 02: Omnisearch Debounced Flow & Sealed Mode State

**What to build:** Omnisearch models its two mutually exclusive interaction modes—Document Search (over the FTS Index) and Command Palette—as a type-safe sealed sub-state rather than flat boolean flags and parallel lists, and debounces search query changes over a single continuous reactive stream so typing does not tear down and recreate the search subscription on every keystroke.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] The Omnisearch screen state replaces flat `isCommandMode`, `isLoading`, `results`, and `commandItems` fields with a sealed `OmnisearchMode` hierarchy (`DocumentSearch` holding ranked search results vs `CommandPalette` holding filtered commands) and clamps `selectedIndex` to the active mode's item count.
- [x] Document search observation uses `snapshotFlow` over the retained query input with `produceRetainedState` and repository query-flow debouncing so rapid keystrokes reuse the same upstream flow subscription and clear immediately when the query is blank or switches to command mode (`>`).
- [x] Keyboard navigation (`MoveSelection`, `ExecuteSelected`) and explicit item selection (`SelectResult`, `ExecuteCommand`) are extracted into dedicated event handler logic outside `present()`.
- [x] The Omnisearch UI and Circuit presenter tests are updated to exercise sealed mode transitions, debounced document queries, keyboard selection clamping, and command execution.

## Resolution

### Summary of Changes
- Introduced sealed `OmnisearchMode` hierarchy (`DocumentSearch` holding ranked search results vs `CommandPalette` holding filtered commands) in `OmnisearchScreen.kt`, removing flat boolean and list properties from `OmnisearchScreen.State`.
- Implemented single continuous search stream observation using `snapshotFlow` over retained query input with Circuit's `produceRetainedState` and repository query-flow debouncing in `OmnisearchPresenter.kt`. Results clear immediately on blank query or transition to command mode (`>`).
- Extracted keyboard navigation (`handleMoveSelection`, `handleExecuteSelected`) and explicit item selection (`handleSelectResult`, `handleExecuteCommand`) outside `present()`.
- Clamped keyboard navigation and effective selected index to active mode's item count.
- Updated `OmnisearchUi.kt` to render from the sealed `OmnisearchMode` hierarchy and handle empty states.
- Updated and expanded `OmnisearchCircuitTest.kt` covering sealed mode transitions, debounced document queries, keyboard selection clamping, command execution, and Compose UI rendering.

### Key Files Touched
- `app/shared/src/ui/screens/search/OmnisearchScreen.kt`: Defined sealed `OmnisearchMode` interface and updated `OmnisearchScreen.State`.
- `app/shared/src/ui/screens/search/OmnisearchPresenter.kt`: Refactored `present()` with `produceRetainedState`, `snapshotFlow`, selection clamping, and extracted event handlers.
- `app/shared/src/ui/screens/search/OmnisearchUi.kt`: Updated UI rendering for sealed `OmnisearchMode` branches.
- `app/shared/test/ui/screens/search/OmnisearchCircuitTest.kt`: Updated presenter and UI test cases for sealed mode transitions, debounced queries, clamping, and command execution.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*Omnisearch*' ./kotlin test -m shared -p jvm`
  - Result: 10/10 tests passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
  - Result: 97/97 tests passed across all shared module suites.
