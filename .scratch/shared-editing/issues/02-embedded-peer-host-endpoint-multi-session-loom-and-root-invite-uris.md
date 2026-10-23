# 02: Embedded Desktop Peer Host Endpoint, Multi-Session WebSocket Routing, & Root Invite URIs

**What to build:** Every Desktop JVM instance of Lava automatically starts an embedded `Peer Host Endpoint` (`KtorServerLoom` on an ephemeral local port `ws://127.0.0.1:<port>/ws`, plus optional `MDNSPeerLinkFactory` when multicast `JmDNS` is available) bound to the profile's persistent `peerId` and capable of hosting multiple concurrent `SeamRoom` sessions (`Shared Root`s and `Device Pairing`) and multiple connecting collaborators without requiring Apple `Network.framework` or an external relay server. `Root Invite URI`s (`lava:root?id=<rootId>&name=<name>&addr=<wsUrl>&peer=<hostPeerId>&key=<roomKey>`) encode the host's `peerId` alongside the live WebSocket address and room bearer key so a joining peer's `DynamicCompositeLoom` constructs a matching `WebSocketAdvertisement` and establishes a live `SeamRoom` over localhost or LAN WebSockets.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `JvmAppGraphs.createDefaultLoom` starts an embedded Ktor WebSocket server (`Peer Host Endpoint`) on an ephemeral port (`ws://127.0.0.1:<port>/ws`) using the profile's persistent `peerId` and exposes the bound WebSocket URL (`localRendezvousEndpoint`) on `DynamicCompositeLoom` / `AppGraph`, enabling `loom.weave(Rendezvous.New(pattern))` to succeed on Linux, Windows, and macOS JVM even when `NwPlatformLoom` and multicast `JmDNS` are unavailable.
- [x] Hosted WebSocket sessions on the embedded `Peer Host Endpoint` demux/route incoming connections across active hosted sessions and support continuous multi-connection accept loops so hosting multiple `Shared Root`s, reconnecting a peer, or running `Device Pairing` concurrently never steals or drops WebSocket connections.
- [x] `LavaRendezvous.formatRootInviteUri` and `parseRootInviteUri` (`RootInviteState`) encode and parse `peer=<hostPeerId>` alongside `id`, `name`, `addr`, and `key` (preserving backward-compatible fallback when `peer` is omitted).
- [x] `LavaRendezvous.createExistingRendezvous` populates `WebSocketAdvertisement(urls = listOf(endpoint), serverPeerId = PeerId(hostPeerId), roomKey = roomKeyBytes)` with the host's actual `PeerId` so `KtorClientLoom` handshake validation succeeds when dialing another peer's `Peer Host Endpoint`.
- [x] TestBalloon suites on JVM verify that two independent `DynamicCompositeLoom` / `JvmAppGraph` instances with distinct `peerId`s can host and join multiple concurrent `SeamRoom` sessions over localhost WebSockets using `Root Invite URI`s and reconnect cleanly without connection collision.

## Resolution
- **Summary**: Implemented `PeerHostServerLoom` (using Ktor Server CIO and WebSockets) in `app/shared/src@jvm/di/PeerHostServerLoom.kt` and wired `JvmAppGraphs.createDefaultLoom` to launch an embedded WebSocket `Peer Host Endpoint` on an ephemeral local port (`ws://127.0.0.1:<port>/ws`) bound to the profile's persistent `peerId`, exposing `localRendezvousEndpoint` on `DynamicCompositeLoom` and `AppGraph`. Updated `LavaRendezvous` (`formatRootInviteUri`, `parseRootInviteUri`, `createExistingRendezvous`, `RootInviteState`) to encode/parse `peer=<hostPeerId>` and populate `WebSocketAdvertisement` with the host's `PeerId`.
- **Files Modified**:
  - `libs.versions.toml`
  - `app/shared/module.yaml`
  - `core/src/LavaEngine.kt`
  - `core/src/net/LavaRendezvous.kt`
  - `core/src/net/DynamicCompositeLoom.kt`
  - `core/src/repository/AccessRepository.kt`
  - `app/shared/src/ui/di/AppGraph.kt`
  - `app/shared/src@jvm/di/PeerHostServerLoom.kt`
  - `app/shared/src@jvm/di/JvmAppGraph.kt`
  - `app/shared/src/ui/screens/pairing/DevicePairingPresenter.kt`
  - `core/test/LavaRendezvousTest.kt`
  - `app/shared/test@jvm/PlatformCompositeLoomTest.kt`
- **Verification**: `./kotlin test -m core -p jvm` and `./kotlin test -m shared -p jvm` passed (82/82 tests in `shared`, all suites in `core`).
