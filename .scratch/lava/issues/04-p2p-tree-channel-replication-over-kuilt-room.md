# 04: P2P Tree Channel Replication over Kuilt Room

**What to build:** Multiple devices owned by the same user or collaborating peers synchronize their Root folder hierarchies peer-to-peer over Kuilt Session Rooms, ensuring additions and updates made on one device appear on connected devices.

**Blocked by:** 02: Cycle-Safe Tree Moves, LWW Renames and DocRef Leaves

**Status:** ready-for-agent

- [ ] `LavaEngine` establishes peer connections via Kuilt `Room` instances over transport, registering dedicated tree replication channels (`"lava:root:<rootId>:tree"`).
- [ ] Folder creations, deletions, and metadata updates broadcast to connected peers and merge into their local `MovableTree` instances.
- [ ] Peers disconnected and later reconnected automatically exchange missing tree mutations and converge to identical tree structures.
- [ ] Multi-peer in-process tests confirm that two peers editing the same Root tree converge automatically upon exchanging channel messages.
