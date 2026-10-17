# Active Effort Map

## Decisions so far

- [Concurrent Tree Conflict Resolution and Projection Watermarks](issues/05-concurrent-tree-conflict-resolution-and-projection-watermarks.md): Implemented projection watermarks for idempotent SQLite writes and verified that MovableTree CRDT resolves concurrent cross-moves cycle-safely and LWWMap resolves concurrent renames deterministically — all 34 core JVM tests pass.
