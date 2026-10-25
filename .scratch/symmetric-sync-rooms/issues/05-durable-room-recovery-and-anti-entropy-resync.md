# 05: Durable `Sync Room` Recovery on Startup & Force Anti-Entropy Resync

**What to build:** Persist symmetric `Personal Sync Room` and `Shared Root Sync Room` capability metadata in `DurableStore` so restarting `LavaEngine` or triggering **"Force Anti-Entropy Resync"** in `Network Diagnostics Drawer` automatically re-weaves all active rooms, re-evaluates `ElectionLobby.electHost(seam.peers)`, and converges all trees, policies, and documents.

This slice also cleans up legacy `DurableStore` connection metadata (gracefully ignoring obsolete `role`, `wsEndpoint`, or `hostPeerId` fields from prior schema versions) and updates `.scratch/lava/map.md` to reference the `symmetric-sync-rooms` effort.

**Blocked by:** 03: Repository-Owned Ephemeral `Device Pairing` & Shared `Personal Sync Room` (`lava:user:<userId>`), 04: Live `Root Access Policy` Replication & `Key Epoch` Rotation (`rotateSharedRootEpoch`)

**Status:** ready-for-agent

- [ ] Restarting a peer's `LavaEngine` over the same `DurableStore` automatically restores its `Personal Sync Room` (`lava:user:<userId>`, when paired) and all `Shared Root Sync Room`s (`lava:root:<rootId>`) at their latest persisted `Key Epoch` and `roomKey` without requiring re-invitation or re-pairing.
- [ ] Legacy `DurableStore` records containing obsolete `role` (`HOST`/`JOINER`), `wsEndpoint`, or `hostPeerId` fields are migrated or tolerated cleanly into symmetric capability metadata.
- [ ] Invoking `SyncRepository.forceResync()` (via **"Force Anti-Entropy Resync"** in `Network Diagnostics Drawer`) tears down and re-weaves active rooms, re-elects `min(PeerId)` host roles, and reconciles all personal and shared `MovableTree`s, `RootAccessPolicy` states, and `Fugue` documents across connected peers.
