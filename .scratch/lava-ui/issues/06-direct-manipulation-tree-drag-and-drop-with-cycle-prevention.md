# 06: Direct Manipulation Tree Drag-and-Drop with Synchronous Cycle Prevention

**What to build:** Direct drag-and-drop reordering within and across Roots with three-zone drop targets, instant synchronous detection and visual prevention of circular parent-to-child moves, and modifier key support to toggle between moving items and creating non-canonical document aliases.

**Blocked by:** 05: Virtualized Multi-Root Tree Navigator and Expansion State

**Status:** resolved

- [x] Drag-and-drop hit testing accurately partitions target tree nodes into preceding sibling (Above), child insertion with hover auto-expand (Into), and succeeding sibling (Below) drop zones.
- [x] Dragging an ancestor folder into its own descendant subtree is intercepted synchronously, displaying a forbidden cursor, red error border, and informative tooltip.
- [x] Cross-root drag operations default to moving the document while retaining its immutable DocId.
- [x] Holding the Option/Alt modifier during cross-root drag creates a non-canonical DocAlias in the destination Root.

## Resolution

### Summary of Changes
- Implemented three-zone hit testing (`Above`, `Into`, `Below`) in `TreeNavigatorContract.kt` and `TreeItemRowView.kt` with auto-expansion for collapsed folders hovered for 500ms.
- Built synchronous ancestor cycle detection (`isAncestorOf` and `validateTreeDrop`), intercepting invalid moves before repository dispatch and displaying red error borders and explanatory tooltip badges.
- Implemented cross-root document moves retaining immutable `DocId` and Option/Alt modifier detection creating non-canonical `DocAlias` entries in target roots.
- Added comprehensive unit and interaction test suites in `TreeNavigatorUiTest.kt` verifying all four acceptance criteria.

### Key Files Touched
- `core/src/circuit/TreeNavigatorContract.kt`: Added `TreeDropPosition`, `TreeDropTarget`, drop validation logic, and presenter event flows.
- `core/src/repository/TreeRepository.kt`: Added `moveNodeAcrossRoots` and `createCrossRootAlias` contracts and implementations.
- `app/shared/src/ui/tree/TreeItemRowView.kt`: Added drop indicator bars (above/below), into-folder highlights, and forbidden cycle red borders and error badges.
- `app/shared/src/ui/tree/TreeNavigatorView.kt`: Connected drag and drop state properties to item rows.
- `app/shared/test/TreeNavigatorUiTest.kt`: Added test suites for hit testing, auto-expansion, cycle prevention, cross-root moves, and Alt-modifier aliases.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed cleanly with 0 failures across all modules.
