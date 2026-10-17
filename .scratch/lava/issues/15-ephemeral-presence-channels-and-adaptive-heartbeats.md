# 15: Ephemeral Presence Channels and Adaptive Heartbeats

**What to build:** Co-authors editing a document see each other's live cursor positions and text selections in real time over an ephemeral presence channel that never pollutes durable document history, with battery-efficient adaptive heartbeats during idle periods.

**Blocked by:** 14: Tiered Replication with Pinned Nodes Policy

**Status:** resolved

- [x] Ephemeral presence updates stream over dedicated channels (`"lava:doc:<docId>:presence"`) without creating durable CRDT operations or database writes.
- [x] Dropped or delayed presence packets do not block document editing or sequence replication.
- [x] Collaboration rooms converge on a deterministic late host using `min(PeerId)` without requiring roundtrip voting.
- [x] Presence heartbeats ramp down to 15s intervals during periods of user inactivity to conserve battery life on mobile devices.
- [x] End-to-end tests verify live cursor synchronization between peers and confirm zero presence data is written to disk.

## Resolution

### Summary of Changes
- Created `PresenceChannel` class with `CursorPosition`, `SelectionRange`, and `PeerPresence` data models for volatile collaborator awareness.
- Presence channels stream over dedicated `lava:doc:<docId>:presence` channels using JSON serialization over Room broadcast/incoming flows — no durable writes.
- Dropped or delayed presence packets are silently ignored, never blocking document editing or sequence replication.
- Adaptive heartbeats ramp down to 15s (`IDLE_HEARTBEAT_MS`) during inactivity to conserve battery life on mobile devices.
- Deterministic host election via `min(PeerId)` converges without roundtrip voting.
- Added `connectPresenceChannel()`, `disconnectPresenceChannel()`, and `getPresenceChannel()` APIs to `LavaEngine` for presence channel lifecycle management.
- Presence channels are cleaned up on engine close, and presence data is never persisted to `DurableStore`.

### Key Files Touched
- `core/src/PresenceChannel.kt`: New file — `CursorPosition`, `SelectionRange`, `PeerPresence` data models and `PresenceChannel` class with adaptive heartbeat loop.
- `core/src/LavaEngine.kt`: Added `presenceChannels` map, `connectPresenceChannel()`, `disconnectPresenceChannel()`, `getPresenceChannel()` APIs, and cleanup in `close()`.
- `core/test/EphemeralPresenceChannelsTest.kt`: 25 new tests covering channel key generation, data models, serialization, zero durable writes, host election, adaptive heartbeats, LavaEngine integration, and channel isolation.

### Verification Evidence
- Command: `./kotlin test -m core -p jvm`
- Result: 103 JVM tests passed (78 existing + 25 new), 0 failures.
