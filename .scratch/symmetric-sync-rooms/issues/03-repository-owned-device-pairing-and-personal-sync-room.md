# 03: Repository-Owned Ephemeral `Device Pairing` & Shared `Personal Sync Room` (`lava:user:<userId>`)

**What to build:** Move the 180-second ephemeral `Device Pairing` session (`lava:pairing:<token>`) out of `DevicePairingPresenter` into `IdentityRepository` / `SyncRepository` over the unified `Loom`, and automatically weave all enrolled devices of the same user into a single shared `Personal Sync Room` (`lava:user:<userId>`).

During `Device Pairing`, the primary device generates a transport-agnostic `Pairing QR` URI (`lava:pair?r=<token>&k=<pubKey>&exp=<ttl>`). Both devices weave into the ephemeral `Pattern("lava:pairing:$token", roomKey = derivePairingRoomKey(token))` session managed by the repository layer to exchange `EnrollingHello`, `AuthorizeDelegation` (carrying the `DeviceCertificate` and the user's personal sync secret), and `DelegationAck`. Once pairing completes, the ephemeral pairing seam closes and both devices automatically weave into the `Personal Sync Room` (`lava:user:<userId>`), multiplexing `"lava:root:<rootId>:tree"`, `"lava:doc:<docId>:content"`, and session-scoped `"lava:doc:<docId>:presence"` channels for all personal `Root`s and dynamically attaching channels whenever new personal `Root`s or `DocRef`s are created.

**Blocked by:** 02: Transport-Agnostic `Root Invite URI` & Optimistic-Host-Then-Defer `Shared Root Sync Room`

**Status:** ready-for-agent

- [ ] `LavaRendezvous.formatPairingUri` and `parsePairingUri` produce and parse transport-agnostic `lava:pair?r=<token>&k=<pubKey>&exp=<ttl>` URIs without `addr=`, and `DevicePairingPresenter` has zero `Loom`, `Seam`, or `WebSocketAdvertisement` imports, delegating pairing session execution to `IdentityRepository` / `SyncRepository`.
- [ ] Completing the `EnrollingHello` -> `AuthorizeDelegation` -> `DelegationAck` flow between a primary device and a new device over the unified `Loom` enrolls the new device, shares the personal sync secret, closes the ephemeral `lava:pairing:<token>` session, and activates the `Personal Sync Room` (`lava:user:<userId>`) on both devices.
- [ ] All personal (non-shared) `Root`s, their `MovableTree` hierarchies, `Fugue` document contents, and active `DocumentSession` `PresenceChannel`s synchronize across the user's paired devices over the single shared `Personal Sync Room` (`lava:user:<userId>`).
- [ ] Creating a new personal `Root` or a new `DocRef` inside a personal `Root` while the `Personal Sync Room` is active dynamically attaches its `:tree` and `:content` `RoomChannel`s so paired devices receive the new root and document automatically.
