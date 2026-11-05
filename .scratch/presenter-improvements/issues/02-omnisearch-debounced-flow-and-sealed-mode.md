# 02: Omnisearch Debounced Flow & Sealed Mode State

**What to build:** Omnisearch models its two mutually exclusive interaction modes—Document Search (over the FTS Index) and Command Palette—as a type-safe sealed sub-state rather than flat boolean flags and parallel lists, and debounces search query changes over a single continuous reactive stream so typing does not tear down and recreate the search subscription on every keystroke.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] The Omnisearch screen state replaces flat `isCommandMode`, `isLoading`, `results`, and `commandItems` fields with a sealed `OmnisearchMode` hierarchy (`DocumentSearch` holding ranked search results vs `CommandPalette` holding filtered commands) and clamps `selectedIndex` to the active mode's item count.
- [ ] Document search observation uses `snapshotFlow` over the retained query input with `produceRetainedState` and repository query-flow debouncing so rapid keystrokes reuse the same upstream flow subscription and clear immediately when the query is blank or switches to command mode (`>`).
- [ ] Keyboard navigation (`MoveSelection`, `ExecuteSelected`) and explicit item selection (`SelectResult`, `ExecuteCommand`) are extracted into dedicated event handler logic outside `present()`.
- [ ] The Omnisearch UI and Circuit presenter tests are updated to exercise sealed mode transitions, debounced document queries, keyboard selection clamping, and command execution.
