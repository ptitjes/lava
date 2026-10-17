# 08: Single-Peer Undo/Redo and Keystroke Burst Coalescing

**What to build:** Writers can press Undo and Redo to step back and forward through their own editing history in natural, logical increments, without having to undo one keystroke at a time.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room

**Status:** ready-for-agent

- [ ] An `UndoManager` maintains an in-memory `UndoStack` bounded at 200 groups to prevent unbounded memory consumption.
- [ ] Rapid consecutive keystrokes coalesce into a single `UndoGroup` based on a 750ms inactivity window, caret jumps, or edit type changes (insert vs delete).
- [ ] Executing Undo synthesizes forward-moving inverse CRDT operations (tombstoning inserted characters or reviving deleted characters).
- [ ] Executing Redo re-inverts the undone operations, restoring the text to its pre-undo state.
- [ ] Tests verify that undoing a typing burst cleanly removes the entire word or phrase and updates both the CRDT sequence and projected state.
