# Symmetric `CompositeLoom` & `SyncRepository` Architecture (`symmetric-sync-rooms`)

Status: ready-for-agent

## Problem Statement

Lava's peer-to-peer synchronization layer (`SyncRepository`, `IdentityRepository`, `LavaRendezvous`, and platform `Loom` bindings) currently relies on asymmetric, role-split workarounds that conflict with Kuilt's symmetric mesh and deterministic host election model:

1. **Sticky `HOST` vs. `JOINER` Role Split & Brittle Endpoint URLs**:
   - When a user shares or joins a `Shared Root`, `SyncRepository` persists a permanent `HOST` or `JOINER` role alongside a static WebSocket URL (`addr=ws://...`) and `hostPeerId` (`peer=...`) in `DurableStore` and encodes those raw transport addresses into the `Root Invite URI`.
   - If the original creator goes offline, changes IP addresses, or closes their laptop, remaining collaborators (or a user's own secondary devices) cannot synchronize with each other because they are permanently locked into `JOINER` roles pointing at a stale host address.

2. **Asymmetric Platform `Loom` Plies & Missing `kuilt-mdns` Mesh**:
   - On Apple platforms (`kuilt-nw`), `appleNwLoom` is a symmetric mesh fabric where `weave(Rendezvous.New(pattern))` simultaneously advertises and browses for peers sharing `(sessionName, roomKey)`.
   - On JVM and Android, however, `kuilt-mdns` + `kuilt-websocket` separates advertising/hosting (`MDNSMultiAcceptHost`) from discovery/dialing (`MDNSServiceDiscoverer` + `KtorClientLoom`), and `JvmAppGraph` left `mdns` unwired in favor of a custom `PeerHostServerLoom` and `DynamicCompositeLoom` that branch on `Rendezvous.New` vs. `Rendezvous.Existing`.
   - In addition, `NwPlatformLoom` invokes one-shot `nwHost`/`nwJoin` calls rather than constructing `appleNwLoom(serviceType, roomKey, selfId)` with the peer's persistent `PeerId`.

3. **Missing `Personal Sync Room` Across Enrolled Devices**:
   - After two devices owned by the same user complete `Device Pairing`, there is no shared `Personal Sync Room` (`lava:user:<userId>`) that automatically synchronizes the user's personal `Root`s and `Document`s across their enrolled devices.

4. **UI Presenter Coupling to Transport Primitives During `Device Pairing`**:
   - `DevicePairingPresenter` directly imports and orchestrates `Loom` and `Seam` (`loom.host` / `loom.join`) inside UI presentation logic, duplicating transport-specific `wsAddr` and `InMemoryLoom` branching instead of delegating the ephemeral 180-second pairing session to `IdentityRepository` / `SyncRepository`.

5. **Static `SeamRoom` Role Assignment & Incomplete `Key Epoch` Rotation**:
   - `SeamRoomFactory.electLobby(pattern)` uses a 2-phase commit (`Freeze` -> `FreezeAck` -> `Commit`) pre-session barrier designed for turn-based lobbies rather than continuous background CRDT synchronization where peers may edit solo offline and collaborators may arrive or depart at any time.
   - Furthermore, when a collaborator is revoked from a `Shared Root` and the `Key Epoch` advances ($e \rightarrow e+1$), `SyncRepository` does not broadcast the updated `Root Access Policy` (containing the new epoch's `Encrypted Key Box`es for remaining members) on the current room before tearing down and re-weaving the `Shared Root Sync Room` with the new epoch's `roomKey`.

---

## Solution

Redesign Lava's transport composition and room lifecycle around a **Symmetric Discovery-to-Mesh `CompositeLoom`** and **Optimistic-Host-Then-Defer `SeamRoom` Convergence** (`ADR-0003`, `ADR-0015`, `ADR-0016`):

1. **Symmetric Discovery-to-Mesh `CompositeLoom`**:
   - Provide a single symmetric `CompositeLoom` per platform (`mdns` + WebSocket mesh on JVM/Android, `appleNwLoom` on macOS/iOS, `nearby` on Android, `in-memory` in tests) where calling `loom.weave(Rendezvous.New(pattern))` simultaneously advertises and discovers peers matching `(pattern.sessionName, pattern.roomKey)`.
   - Encapsulate JVM/Android mDNS + WebSocket asymmetry inside a symmetric `MdnsWebSocketMeshLoom` ply that combines `MDNSMultiAcceptHost` (advertising `pattern.roomKey` in the mDNS TXT record and accepting incoming WebSocket links) with `MDNSServiceDiscoverer` + `KtorClientLoom` (browsing for matching `roomKey` advertisements and dialing discovered peers), deduplicating pairwise connections deterministically by `PeerId`.
   - Upgrade `InMemoryLoom` / test mesh bindings and `NwPlatformLoom` (`appleNwLoom`) so `weave(Rendezvous.New(pattern))` forms a live multi-peer mesh `Seam` whose `seam.peers` `StateFlow` tracks all connected peers for that `pattern`.

2. **Transport-Agnostic `Root Invite URI` & Symmetric `Shared Root` Capabilities**:
   - Remove sticky `HOST` vs. `JOINER` roles, `wsEndpoint` (`addr=`), and `hostPeerId` (`peer=`) from `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&key=<roomKey>`) and from `DurableStore`.
   - Once a peer creates or joins a `Shared Root`, it persists only the symmetric capability metadata (`rootId`, `roomKey` / `Root Content Key`, `isShared = true`) and participates identically in `Shared Root Sync Room` formation.

3. **Two Persistent `Sync Room` Scopes + Multiplexed `RoomChannel`s**:
   - **Personal Sync Room (`lava:user:<userId>`)**: One shared `SeamRoom` woven across all of a user's enrolled devices (`roomKey` derived from the user's personal sync secret), multiplexing `"lava:root:<rootId>:tree"`, `"lava:doc:<docId>:content"`, and session-scoped `"lava:doc:<docId>:presence"` channels for all personal `Root`s.
   - **Shared Root Sync Room (`lava:root:<rootId>`)**: One dedicated `SeamRoom` per `Shared Root` (`roomKey` derived from the root's active epoch-bound `Root Content Key`), multiplexing `"lava:root:<rootId>:tree"`, `"lava:root:<rootId>:policy"`, `"lava:doc:<docId>:content"`, and session-scoped `"lava:doc:<docId>:presence"` channels for that `Shared Root`.

4. **Optimistic-Host-Then-Defer Convergence Over a Reusable `Seam` View**:
   - For each active room pattern, `SyncRepository` weaves a long-lived `CompositeSeam` via `loom.weave(Rendezvous.New(pattern))`, wraps it in a non-closing `Seam` view, and observes `seam.peers`.
   - Using `ElectionLobby.electHost(seam.peers)` (`min(PeerId)`), a solo or lowest-`PeerId` peer immediately adopts the `Seam` view as `SessionRole.Host` via `SeamRoomFactory.adopt(seamView, SessionRole.Host, roomId = RoomId(scopeId), roomKey = pattern.roomKey)`.
   - Whenever `electHost(seam.peers)` changes (e.g., a peer with a lower `PeerId` joins the mesh, or the current host disconnects), `SyncRepository` cleanly swaps the `SeamRoom` over the *same* underlying `CompositeSeam` (`SeamRoomFactory.adopt(seamView, newRole)`) and rebinds the room's channels without tearing down transport links or blocking on a 2PC lobby barrier.

5. **Repository-Owned Ephemeral `Device Pairing` & Live `Key Epoch` Rotation**:
   - Move the 180-second `Device Pairing` session (`lava:pairing:<token>`) out of `DevicePairingPresenter` into `IdentityRepository` / `SyncRepository` over the unified `Loom`, and automatically transition newly enrolled devices into the `Personal Sync Room` (`lava:user:<userId>`).
   - When a collaborator is revoked from a `Shared Root` (`revokeAccess` / `rotateSharedRootEpoch`), replicate the updated `Root Access Policy` (carrying the new epoch's `Encrypted Key Box`es for remaining members) over `"lava:root:<rootId>:policy"` in the current room before tearing down that room and weaving a new `Shared Root Sync Room` under the new epoch's `roomKey`.

---

## User Stories

1. As a user launching Lava on macOS, Linux, Windows, Android, or iOS, I want my instance to construct a single symmetric `CompositeLoom` using my persistent `peerId`, so that all local-network and in-memory fabrics can both advertise and discover peers for any room pattern without manual IP or port configuration.
2. As a desktop or Android user on a local network, I want the `mdns` ply inside `CompositeLoom` to simultaneously advertise my active room patterns via `MDNSMultiAcceptHost` and discover matching peers via `MDNSServiceDiscoverer` + `KtorClientLoom`, so that two JVM/Android instances with the same `(sessionName, roomKey)` automatically form a mesh `Seam`.
3. As a macOS or iOS user, I want the `nw` ply inside `CompositeLoom` to use `appleNwLoom` configured with my persistent `PeerId` and room `roomKey`, so that Apple `Network.framework` peers automatically mesh with zero role configuration.
4. As a workspace owner sharing a `Root` in `RootAccessPolicyScreen`, I want Lava to generate a clean, transport-agnostic `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&key=<roomKey>`) without hardcoded `addr=ws://...` or `peer=...` query parameters, so that the invite link remains valid regardless of which device is online or how network IP addresses change.
5. As a collaborator pasting a `lava:root?id=<rootId>&name=<name>&key=<roomKey>` `Root Invite URI` into the **"Join Shared Root"** dialog in `TreeNavigator`, I want `SyncRepository` to persist the shared root capability `(rootId, roomKey)` symmetrically in `DurableStore` and weave into the `Shared Root Sync Room` (`lava:root:<rootId>`) automatically.
6. As a solo user working offline or before any collaborator is online, I want my peer to immediately adopt its `Personal Sync Room` and each `Shared Root Sync Room` as `SessionRole.Host` (`electHost(seam.peers) == selfId`), so that I never block on a 2PC pre-session lobby barrier and am always ready to admit arriving peers.
7. As a peer in an active `Sync Room` when a second peer with a *higher* `PeerId` weaves into the underlying `CompositeSeam`, I want my existing `SessionRole.Host` `SeamRoom` to immediately admit the arriving peer via `AdmitMessage.Hello` / `Welcome` without interrupting existing channels.
8. As a peer currently acting as `SessionRole.Host` when a peer with a *lower* `PeerId` weaves into the underlying `CompositeSeam`, I want `SyncRepository` to observe `electHost(seam.peers)` change, step down to `SessionRole.Joiner`, and re-adopt the `SeamRoom` over the same non-closing `Seam` view without dropping transport links.
9. As one of two remaining collaborators (`Peer B` and `Peer C`) when the original creator (`Peer A`, who had the lowest `PeerId`) goes offline, I want `SyncRepository` to detect `Peer A`'s departure from `seam.peers` (or `MembershipEvent.HostLost`), deterministically elect `min(Peer B, Peer C)` as the new `SessionRole.Host`, and continue syncing between `Peer B` and `Peer C` with zero manual intervention.
10. As a user with three or more peers connected in a `Sync Room`, I want spoke peers to exchange `MovableTree`, `Fugue` document content, `Root Access Policy`, and `Presence Channel` frames seamlessly through `SeamRoom`'s Star Relay Forwarding (`0x72`) via the elected `min(PeerId)` host.
11. As a user enrolling a second device on the `Device Pairing` screen, I want the `Pairing QR` URI (`lava:pair?r=<token>&k=<pubKey>&exp=<ttl>`) to be transport-agnostic (no `addr=` parameter) and the 180-second ephemeral `lava:pairing:<token>` handshake to be executed by `IdentityRepository` / `SyncRepository` rather than inside `DevicePairingPresenter`.
12. As a user who has completed `Device Pairing` between my laptop and my phone, I want both devices to derive the shared personal `roomKey` and automatically weave into the `Personal Sync Room` (`lava:user:<userId>`), so that all of my personal `Root`s and `Document`s synchronize across my own devices over a single shared `SeamRoom`.
13. As a user with multiple personal `Root`s and open `Document`s across my paired devices, I want `SyncRepository` to multiplex `"lava:root:<rootId>:tree"`, `"lava:doc:<docId>:content"`, and `"lava:doc:<docId>:presence"` `RoomChannel`s over my single `Personal Sync Room` (`lava:user:<userId>`) without spawning redundant network rooms per personal root or per opened document.
14. As a collaborator in a `Shared Root`, I want `SyncRepository` to multiplex `"lava:root:<rootId>:tree"`, `"lava:root:<rootId>:policy"`, `"lava:doc:<docId>:content"`, and (while a `DocumentSession` is open) `"lava:doc:<docId>:presence"` over that root's `Shared Root Sync Room` (`lava:root:<rootId>`), isolating admission and transport `roomKey`s per `Shared Root`.
15. As a user creating a new personal `Root` or a new `DocRef` inside a personal `Root` while my `Personal Sync Room` is active, I want `LavaEngine` and `SyncRepository` to automatically attach the new `"lava:root:<rootId>:tree"` and `"lava:doc:<docId>:content"` channels on the active `Personal Sync Room` so my other paired devices receive the new root or document immediately.
16. As a workspace owner who revokes a collaborator from a `Shared Root` in `RootAccessPolicyScreen`, I want `AccessRepository` and `SyncRepository` to increment the `Key Epoch` ($e \rightarrow e+1$), broadcast the updated `Root Access Policy` (containing the new epoch's `Encrypted Key Box`es for remaining members) on `"lava:root:<rootId>:policy"` in the current room, and then tear down the old room and weave a new `Shared Root Sync Room` using the new epoch's `roomKey`.
17. As an authorized collaborator who remains in a `Shared Root` when the owner rotates the `Key Epoch`, I want my peer to receive the updated `Root Access Policy` over `"lava:root:<rootId>:policy"`, unbox (or derive) the new epoch's `Root Content Key` and `roomKey`, and automatically re-weave into the new epoch's `Shared Root Sync Room` while the revoked peer is excluded.
18. As a user who restarts Lava or clicks **"Force Anti-Entropy Resync"** in `Network Diagnostics Drawer`, I want `SyncRepository` to automatically re-weave the `Personal Sync Room` (when paired/enrolled) and all persisted `Shared Root Sync Room`s from `DurableStore`, re-evaluating `electHost(seam.peers)` and reconciling all trees, policies, and documents.

---

## Implementation Decisions

### 1. Symmetric `CompositeLoom` & Mesh Transport Plies
- Replace `DynamicCompositeLoom` and `PeerHostServerLoom` with a symmetric `CompositeLoom` setup across all platform `AppGraph`s (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`):
  - Every constituent ply registered in `CompositeLoom` for local/mesh sync must support symmetric `weave(Rendezvous.New(pattern))` where `pattern` carries `sessionName` and `roomKey`.
  - **JVM & Android (`MdnsWebSocketMeshLoom`)**: Build a symmetric mDNS + WebSocket mesh `Loom` ply (`PlyId("mdns")`) that implements `weave(Rendezvous.New(pattern))` by:
    1. Hosting an embedded WebSocket server / multi-accept link listener (`MDNSMultiAcceptHost` or local `KtorServerLoom` + `MDNSServiceAdvertiser` when `JmDNS` multicast is available, plus a local in-process/loopback discovery registry so multiple JVM instances on the same machine always discover each other even when OS multicast is firewalled) advertising `(pattern.sessionName, pattern.roomKey, selfPeerId)`.
    2. Simultaneously watching `MDNSServiceDiscoverer` (and the local loopback discovery registry) for advertisements matching `(pattern.sessionName, pattern.roomKey)` where `ad.serverPeerId != selfPeerId`.
    3. Dialing discovered peers via `KtorClientLoom` and deduplicating pairwise links deterministically by `PeerId` (e.g., maintaining at most one active link per remote `PeerId` inside a dynamic multi-peer mesh `Seam` whose `peers: StateFlow<Set<PeerId>>` includes `selfPeerId` plus all currently connected remote `PeerId`s).
  - **macOS & iOS (`NwPlatformLoom` / `appleNwLoom`)**: Configure `NwPlatformLoom` (`PlyId("nw")`) with the local `PeerId` so `weave(Rendezvous.New(pattern))` delegates to `appleNwLoom(serviceType = LavaRendezvous.SERVICE_TYPE, roomKey = pattern.roomKey, selfId = selfPeerId)` on macOS (when `NwNativeLib.jvmAvailability() is Available`) and iOS.
  - **In-Memory Virtual Mesh (`InMemoryMeshLoom` / `InMemoryLoom`)**: Ensure in-memory test looms support symmetric multi-peer `weave(Rendezvous.New(pattern))` keyed by `(pattern.sessionName, pattern.roomKey)` so multiple virtual peers calling `weave(Rendezvous.New(pattern))` join a shared mesh `Seam` whose `peers` `StateFlow` updates dynamically as peers weave in and close.
  - Remove `localRendezvousEndpoint: String?` from `AppGraph` and `LavaEngine` as external callers no longer pass raw `ws://127.0.0.1:<port>/ws` URLs.

### 2. Transport-Agnostic `LavaRendezvous` & `Root Invite URI` Schema
- Simplify `RootInviteState` and `LavaRendezvous` URI formatting/parsing to remove sticky `wsEndpoint` (`addr=`) and `hostPeerId` (`peer=`):
  ```kotlin
  public data class RootInviteState(
      val rootId: String,
      val name: String,
      val roomKey: String,
  )
  ```
- Format `Root Invite URI` strictly as `lava:root?id=<rootId>&name=<urlEncodedName>&key=<roomKey>` (while tolerating and ignoring legacy `addr=` or `peer=` query parameters during parsing for backward compatibility).
- Simplify `PairingQrPayload` and `LavaRendezvous.formatPairingUri` / `parsePairingUri` so `lava:pair?r=<rendezvousToken>&k=<ephemeralPublicKeyHex>&exp=<expiresAtEpochMillis>` requires no `addr=` query parameter.
- Standardize deterministic session names and `roomKey` derivations in `LavaRendezvous`:
  - **Personal Sync Room**: `sessionName = "lava:user:$userId"`, `roomKey = derivePersonalRoomKey(userId, personalSyncSecret)`
  - **Shared Root Sync Room**: `sessionName = "lava:root:$rootId"`, `roomKey = deriveSharedRootRoomKey(rootId, rootContentKey, epoch)`
  - **Device Pairing Ephemeral Room**: `sessionName = "lava:pairing:$rendezvousToken"`, `roomKey = derivePairingRoomKey(rendezvousToken)`

### 3. Optimistic-Host-Then-Defer `SeamRoom` Convergence Over a Reusable `Seam` View
- Because Kuilt's `SeamRoom` has a fixed `SessionRole` (`Host` or `Joiner`) for its lifetime and calling `room.leave()` closes the `Seam` passed to `SeamRoomFactory.adopt(...)`, implement a lightweight `NonClosingSeamView(delegate: Seam)` wrapper that forwards `selfId`, `peers`, `incoming`, `send`, and `broadcast` to the underlying `CompositeSeam`, while scoping `close()` to only detach the view without closing the underlying `CompositeSeam`.
- For each active room scope (`Personal Sync Room` or `Shared Root Sync Room`), `LavaSyncRepository` runs a coroutine job that:
  1. Weaves the long-lived transport `Seam` via `val rawSeam = loom.weave(Rendezvous.New(pattern))`.
  2. Observes `rawSeam.peers` and computes `val electedHost = ElectionLobby.electHost(peers)` (`peers.minByOrNull { it.value } ?: rawSeam.selfId`) and `val targetRole = if (electedHost == rawSeam.selfId) SessionRole.Host else SessionRole.Joiner`.
  3. If no `SeamRoom` is currently active, or if `targetRole` differs from the current `SeamRoom`'s role, or if the current `Joiner` room emitted `MembershipEvent.HostLost` / `RoomState.Closed`, cleanly closes the previous `NonClosingSeamView` / `SeamRoom` and adopts a new `SeamRoom` over `NonClosingSeamView(rawSeam)`:
     ```kotlin
     val room = roomFactory.adopt(
         seam = seamView,
         role = targetRole,
         roomId = RoomId(scopeId),
         memberName = engine.peerId,
         roomKey = pattern.roomKey,
         reweave = { NonClosingSeamView(rawSeam) },
     )
     ```
  4. Notice that when a solo peer starts with `peers = setOf(selfId)`, it immediately adopts as `SessionRole.Host`. If a second peer with a *higher* `PeerId` joins `rawSeam.peers`, `targetRole` remains `SessionRole.Host`, so the existing `SeamRoom` stays uninterrupted and immediately replies `AdmitMessage.Welcome` to the new peer's `AdmitMessage.Hello`. Only when a peer with a *lower* `PeerId` joins `rawSeam.peers` does the existing host step down to `SessionRole.Joiner` and re-adopt over `rawSeam`.

### 4. `Personal Sync Room` & `Shared Root Sync Room` Channel Multiplexing
- **Personal Sync Room (`lava:user:<userId>`)**:
  - When the local identity has a personal sync secret (created on first device enrollment or persisted in `DurableStore`), `LavaSyncRepository` weaves and maintains the `Personal Sync Room` (`Pattern("lava:user:$userId", roomKey = personalRoomKey)`).
  - Whenever a `SeamRoom` is adopted for the `Personal Sync Room`, `LavaSyncRepository` attaches `"lava:root:<rootId>:tree"`, `"lava:doc:<docId>:content"`, and (when a `DocumentSession` is active) `"lava:doc:<docId>:presence"` channels for all non-shared (personal) `Root`s, and dynamically attaches channels for any newly created or remotely discovered personal `Root`s and `DocRef`s.
- **Shared Root Sync Room (`lava:root:<rootId>`)**:
  - `SyncRepository.shareRoot(rootId: String): String` (and `hostSharedRoot(rootId: String): String` as an alias/contract) ensures a `RootAccessPolicy` and epoch-bound `Root Content Key` exist for `rootId`, persists symmetric `SharedRootMetadata(rootId, roomKey, epoch)` and `isShared = true` in `DurableStore` (with no `HOST`/`JOINER` role field), ensures the `Shared Root Sync Room` is woven for `Pattern("lava:root:$rootId", roomKey)`, and returns the transport-agnostic `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&key=<roomKey>`).
  - `SyncRepository.joinSharedRoot(invite: RootInviteState): RootItemState` creates or updates the local `Root` in `TreeRepository` with `invite.rootId`, `invite.name`, and `isShared = true`, persists symmetric `SharedRootMetadata(invite.rootId, invite.roomKey)` in `DurableStore`, weaves the `Shared Root Sync Room` for `Pattern("lava:root:${invite.rootId}", invite.roomKey)`, and returns the `RootItemState`.
  - Each `Shared Root Sync Room` multiplexes:
    - `"lava:root:<rootId>:tree"` (`TreeReplicator`)
    - `"lava:root:<rootId>:policy"` (`RootAccessPolicy` CRDT / state replication)
    - `"lava:doc:<docId>:content"` (`DocumentReplicator` for all `DocRef`s in the root)
    - `"lava:doc:<docId>:presence"` (`PresenceChannel` scoped to active `DocumentSession`s)

### 5. `Key Epoch` Rotation & Policy Replication (`rotateSharedRootEpoch`)
- Attach a `"lava:root:<rootId>:policy"` `RoomChannel` on every `Shared Root Sync Room` so `RootAccessPolicy` updates (member additions, role changes, and revocations with `Encrypted Key Box`es and updated `activeEpoch` / `roomKey` material for remaining members) replicate across connected peers.
- When `AccessRepository.revokeAccess(rootId, userId)` (or `SyncRepository.rotateSharedRootEpoch(rootId, newEpoch)`) is invoked:
  1. Generate a fresh 32-byte `Root Content Key` for the new epoch $e+1$, update `RootAccessPolicy` via `revokeMemberWithRatchet`, and derive the new `roomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, newContentKey, newEpoch)`.
  2. Broadcast the updated `Root Access Policy` (and new epoch key material for authorized non-revoked members) over `"lava:root:<rootId>:policy"` in the **currently active** `Shared Root Sync Room` so online authorized collaborators receive the new epoch capability before the old room closes.
  3. Tear down the old `Shared Root Sync Room` (`oldRoomKey`) and weave a new `Shared Root Sync Room` under `newRoomKey`.
  4. Authorized collaborators receiving the policy update over `"lava:root:<rootId>:policy"` verify they are not revoked, persist the new epoch's `roomKey`, and automatically re-weave their `Shared Root Sync Room` under `newRoomKey`.

### 6. Repository-Owned Ephemeral `Device Pairing` (`lava:pairing:<token>`)
- Move the 180-second `Device Pairing` network transport out of `DevicePairingPresenter` into `IdentityRepository` / `SyncRepository`:
  - Expose suspending or reactive pairing session methods on `IdentityRepository` (or `SyncRepository`) that weave an ephemeral `Pattern("lava:pairing:$rendezvousToken", roomKey = derivePairingRoomKey(rendezvousToken))` over the unified `Loom` to exchange `EnrollingHello`, `AuthorizeDelegation` (including the `DeviceCertificate` and personal sync secret for `lava:user:<userId>`), and `DelegationAck`, then immediately close the ephemeral pairing seam and activate the `Personal Sync Room` (`lava:user:<userId>`).
  - Remove `Loom` injection and all `us.tractat.kuilt.core.*` / `WebSocketAdvertisement` imports from `DevicePairingPresenter` so the presenter only interacts with `IdentityRepository`.

---

## Testing Decisions

### What Makes a Good Test
- Tests verify observable external behavior at public boundaries (`AppGraph`, `SyncRepository`, `IdentityRepository`, `TreeRepository`, `DocumentRepository`, `AccessRepository`, and Circuit `Presenter.test`) rather than testing internal helper classes or private state machines.
- Multi-peer tests instantiate two or more independent peer stacks with distinct `PeerId`s and separate `DurableStore` instances connected over a symmetric `CompositeLoom` (`InMemoryMeshLoom` or `MdnsWebSocketMeshLoom`) and assert deterministic convergence across peer join/leave orders, host step-down transitions, and restarts.

### Primary Testing Seams
1. **Multi-Instance `AppGraph` / Domain Repository Seam (`core` & `app/shared`)**:
   - **Symmetric `Shared Root Sync Room` Convergence & Host Step-Down**:
     - Peer B (`peer-b`) shares a root (`hostSharedRoot`) and starts solo as `SessionRole.Host`; Peer C (`peer-c`, higher `PeerId`) joins via the transport-agnostic `Root Invite URI` (`lava:root?id=<rootId>&name=<name>&key=<roomKey>`) and syncs trees, documents, and presence; Peer A (`peer-a`, lower `PeerId`) then joins the same `Shared Root`, causing Peer B to deterministically step down to `SessionRole.Joiner` while Peer A becomes `SessionRole.Host` over the same `CompositeSeam`, and all three peers converge on concurrent `MovableTree` and `Fugue` edits via Star Relay Forwarding.
     - When Peer A disconnects (`close()`), Peer B and Peer C automatically re-converge with Peer B elected as `SessionRole.Host` and continue syncing edits without manual intervention.
   - **Key Epoch Rotation (`revokeAccess` / `rotateSharedRootEpoch`)**:
     - With Peer A (Owner), Peer B (Editor), and Peer C (Editor) in a `Shared Root Sync Room`, Peer A revokes Peer C. Verify that Peer A broadcasts the updated `Root Access Policy` on `"lava:root:<rootId>:policy"`, Peer A and Peer B automatically transition to the new epoch's `roomKey` and continue syncing subsequent document edits, and revoked Peer C no longer receives edits made in the new epoch.
   - **`Device Pairing` -> `Personal Sync Room` (`lava:user:<userId>`)**:
     - Two devices complete the 180-second `lava:pairing:<token>` enrollment through `IdentityRepository` / `DevicePairingPresenter`, automatically weave into the shared `Personal Sync Room` (`lava:user:<userId>`), and synchronize personal `Root`s and `Document`s across both devices.
   - **JVM Multi-Instance `MdnsWebSocketMeshLoom` Integration**:
     - Two `JvmAppGraph` instances created with separate data directories connect over `MdnsWebSocketMeshLoom` using only `(sessionName, roomKey)` from a transport-agnostic `Root Invite URI` and converge on tree, document, FTS5 search, backlinks, and live presence carets.
2. **Circuit `Presenter.test` Seam (`app/shared`)**:
   - Verify `DevicePairingPresenter` (without `Loom` injection), `RootAccessPolicyPresenter`, and `TreeNavigatorPresenter` using `Presenter.test`:
     - `RootAccessPolicyPresenter` surfaces a `lava:root?id=<rootId>&name=<name>&key=<roomKey>` URI with no `addr=` or `peer=` parameters and triggers epoch rotation on member revocation.
     - `DevicePairingPresenter` completes host enrollment and scanner authorization purely via `IdentityRepository`.

### Modules Under Test
- **`core`**: `LavaSyncRepository`, `LavaIdentityRepository`, `LavaAccessRepository`, `LavaEngine`, `LavaRendezvous`, and symmetric mesh `Loom` / `NonClosingSeamView` adapters.
- **`app/shared`**: `JvmAppGraph` (`MdnsWebSocketMeshLoom` + `NwPlatformLoom` `CompositeLoom`), `DevicePairingPresenter`, `RootAccessPolicyPresenter`, and `TreeNavigatorPresenter`.

### Prior Art in the Codebase
- `core/test/SharedRootSyncRepositoryTest.kt`: Multi-peer `SyncRepository`, `TreeRepository`, and `DocumentRepository` convergence and restart persistence tests.
- `app/shared/test@jvm/PlatformCompositeLoomTest.kt`: Multi-instance `JvmAppGraph`, `DevicePairingPresenter`, and end-to-end localhost WebSocket collaboration tests.
- `app/shared/test/ui/screens/access/RootAccessPolicyCircuitTest.kt` and `app/shared/test/ui/screens/pairing/DevicePairingCircuitTest.kt`: Circuit presenter and UI tests.

---

## Out of Scope

- External WAN cloud relay servers (`MuxServerLoom` deployment in `:server`).
- Per-opened-document `SeamRoom`s (all document content and presence streams multiplex as lightweight `RoomChannel`s over either the `Personal Sync Room` or the `Shared Root Sync Room`).
- Hardware camera barcode scanning on Desktop JVM.

---

## Further Notes

- All domain terminology adheres strictly to [`CONTEXT.md`](../../CONTEXT.md) (`Sync Room`, `Personal Sync Room`, `Shared Root Sync Room`, `CompositeLoom`, `Root Invite URI`, `Pairing QR`, `Root Access Policy`, `Key Epoch`, `Encrypted Key Box`, `Content Channel`, `Presence Channel`).
- Architectural decisions are governed by [`ADR-0003`](../../docs/adr/0003-kuilt-session-topology-and-sync-channels.md), [`ADR-0014`](../../docs/adr/0014-identity-device-pairing-and-access-control-flows.md), [`ADR-0015`](../../docs/adr/0015-metro-di-and-multiplatform-app-graph.md), and [`ADR-0016`](../../docs/adr/0016-direct-p2p-shared-root-sync-and-session-observation.md).
