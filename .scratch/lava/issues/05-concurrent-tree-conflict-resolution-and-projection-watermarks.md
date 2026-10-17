# 05: Concurrent Tree Conflict Resolution and Projection Watermarks

**What to build:** When co-authors concurrently reorganize the folder tree (e.g., swapping parent folders or concurrently renaming the same folder), the system resolves conflicts deterministically without creating circular tree loops or orphaned nodes, and updates secondary database projections with guaranteed idempotency.

**Blocked by:** 03: SQLite Tree Projection and Canonical URL Addressing, 04: P2P Tree Channel Replication over Kuilt Room

**Status:** ready-for-agent

- [ ] Concurrent cross-moves between peers (e.g., Peer A moves Folder 1 into Folder 2 while Peer B moves Folder 2 into Folder 1) resolve cycle-safely via `MovableTree` total ordering without creating detached loops.
- [ ] Concurrent renames of the same node resolve deterministically via the companion `LWWMap` using Lamport timestamps and peer ID tie-breaking.
- [ ] `projection_watermarks` in SQLite tracks highest Lamport timestamps and state hashes per entity, preventing duplicate or out-of-order projection writes during multi-peer sync.
- [ ] End-to-end tests verify that simulated concurrent reorganization storms converge to identical tree topologies and identical SQLite projections across all peers.
