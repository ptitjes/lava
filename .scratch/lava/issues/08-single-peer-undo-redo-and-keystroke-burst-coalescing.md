# 08: Single-Peer Undo/Redo and Keystroke Burst Coalescing

**What to build:** Writers can press Undo and Redo to step back and forward through their own editing history in natural, logical increments, without having to undo one keystroke at a time.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room

**Status:** resolved

- [x] An `UndoManager` maintains an in-memory `UndoStack` bounded at 200 groups to prevent unbounded memory consumption.
- [x] Rapid consecutive keystrokes coalesce into a single `UndoGroup` based on a 750ms inactivity window, caret jumps, or edit type changes (insert vs delete).
- [x] Executing Undo synthesizes forward-moving inverse CRDT operations (tombstoning inserted characters or reviving deleted characters).
- [x] Executing Redo re-inverts the undone operations, restoring the text to its pre-undo state.
- [x] Tests verify that undoing a typing burst cleanly removes the entire word or phrase and updates both the CRDT sequence and projected state.

## Resolution

### Summary of Changes
- Implemented `UndoManager` with a bounded in-memory undo stack (200 groups max) and keystroke burst coalescing (750ms inactivity window, contiguous index tracking, edit type changes).
- Added `insertAt()`, `removeAt()`, `undo()`, and `redo()` methods to `DocumentSequence` that integrate with the undo manager.
- Undo synthesizes forward-moving inverse CRDT operations: tombstoning inserted characters via `FugueOp.Remove` and re-inserting deleted characters.
- Redo re-applies the original operations, restoring the text to its pre-undo state.
- New local edits clear the redo stack.

### Key Files Touched
- `core/src/UndoManager.kt`: UndoManager class with UndoStack, UndoGroup, UndoEntry, EditType, and coalescing logic
- `core/src/DocumentSequence.kt`: Added insertAt(), removeAt(), undo(), redo(), and undoManager integration
- `core/test/UndoManagerTest.kt`: Comprehensive tests for stack bounds, coalescing, undo/redo, and DocumentSequence integration

### Verification Evidence
- Command: `./kotlin test -m core`
- Result: All 56 JVM test suites passed without regressions (including 14 new UndoManagerTest tests).
