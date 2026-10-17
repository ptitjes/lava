# 25: Migrate Tree Replication to Quilter and RoomReplicator

**What to build:** Root tree replication leverages Kuilt's `Quilter` and `RoomReplicator` over dedicated Content Channels, replacing monolithic JSON state broadcasting with efficient causal deltas, gap resends, and Merkle anti-entropy state reconciliation across peers.

**Blocked by:** 23: Adopt Quilted Interface for CRDT State Models

**Status:** ready-for-agent

- [ ] `TreeReplicator` binds the Root's `Quilted` tree state to a dedicated Content Channel (`lava:root:<rootId>:tree`) in the Sync Room via `RoomReplicator`.
- [ ] Tree modifications (moves, renames, additions, deletions) transmit compact incremental `QuiltMessage.Delta` frames instead of full-state JSON payloads.
- [ ] Out-of-order delta frames are causally buffered and missing sequence gaps trigger automated resend requests.
- [ ] Network partitions and offline edits reconcile automatically via Merkle `RootDigest` anti-entropy exchanges upon reconnection.
- [ ] Multi-peer simulation tests verify that concurrent folder reorganizations and node renames across 3+ peers converge to identical tree topologies over lossy or reordered network connections.
