# 15: Ephemeral Presence Channels and Adaptive Heartbeats

**What to build:** Co-authors editing a document see each other's live cursor positions and text selections in real time over an ephemeral presence channel that never pollutes durable document history, with battery-efficient adaptive heartbeats during idle periods.

**Blocked by:** 14: Tiered Replication with Pinned Nodes Policy

**Status:** ready-for-agent

- [ ] Ephemeral presence updates stream over dedicated channels (`"lava:doc:<docId>:presence"`) without creating durable CRDT operations or database writes.
- [ ] Dropped or delayed presence packets do not block document editing or sequence replication.
- [ ] Collaboration rooms converge on a deterministic late host using `min(PeerId)` without requiring roundtrip voting.
- [ ] Presence heartbeats ramp down to 15s intervals during periods of user inactivity to conserve battery life on mobile devices.
- [ ] End-to-end tests verify live cursor synchronization between peers and confirm zero presence data is written to disk.
