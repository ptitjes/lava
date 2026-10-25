# 01: Symmetric `CompositeLoom` with `InMemoryMeshLoom`, `MdnsWebSocketMeshLoom`, and `NwPlatformLoom`

**What to build:** Provide a single symmetric `CompositeLoom` across all platform `AppGraph`s (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) where calling `loom.weave(Rendezvous.New(pattern))` simultaneously advertises and discovers peers matching `(pattern.sessionName, pattern.roomKey)` and forms a live multi-peer mesh `Seam` whose `seam.peers` `StateFlow` tracks all connected peers.

This slice replaces the asymmetric `DynamicCompositeLoom` and `PeerHostServerLoom` workarounds with symmetric discovery-to-mesh plies:
- **In-Memory Virtual Mesh (`InMemoryMeshLoom`)**: Supports symmetric multi-peer `weave(Rendezvous.New(pattern))` keyed by `(pattern.sessionName, pattern.roomKey)` so multiple virtual peers calling `weave(Rendezvous.New(pattern))` join a shared mesh `Seam` whose `peers` `StateFlow` dynamically reflects all currently connected peers as instances weave in and close.
- **JVM & Android (`MdnsWebSocketMeshLoom`)**: Encapsulates `kuilt-mdns` + `kuilt-websocket` inside a symmetric `PlyId("mdns")` `Loom` where `weave(Rendezvous.New(pattern))` simultaneously hosts a multi-accept WebSocket listener advertising `(pattern.sessionName, pattern.roomKey, selfPeerId)` (via `MDNSMultiAcceptHost` / `MDNSServiceAdvertiser` when multicast is available, plus a local loopback discovery registry so multiple JVM instances on the same host always discover each other) and watches `MDNSServiceDiscoverer` (and the loopback registry) to dial matching remote peers via `KtorClientLoom`, deduplicating pairwise connections deterministically by `PeerId` into a single multi-peer mesh `Seam`.
- **macOS & iOS (`NwPlatformLoom`)**: Configures `NwPlatformLoom` (`PlyId("nw")`) with the local `PeerId` so `weave(Rendezvous.New(pattern))` delegates to `appleNwLoom(serviceType = LavaRendezvous.SERVICE_TYPE, roomKey = pattern.roomKey, selfId = selfPeerId)` when Apple `Network.framework` is available.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Calling `loom.weave(Rendezvous.New(pattern))` with matching `(sessionName, roomKey)` across 2 or 3 peer instances over `InMemoryMeshLoom` or `MdnsWebSocketMeshLoom` automatically discovers and links the peers into a symmetric mesh `Seam` where `seam.peers` converges on all connected `PeerId`s (`selfId` + remote `PeerId`s) without passing raw IP/port URLs.
- [ ] Peers weaving with a different `roomKey` or different `sessionName` are isolated and never appear in each other's `seam.peers` or receive each other's frames.
- [ ] Pairwise connections in `MdnsWebSocketMeshLoom` and `InMemoryMeshLoom` are deduplicated deterministically by `PeerId` so `send(target, bytes)` and `broadcast(bytes)` deliver each frame once per peer, and closing one peer's `Seam` removes its `PeerId` from the remaining peers' `seam.peers` `StateFlow`.
- [ ] `NwPlatformLoom` passes the local `PeerId` and `pattern.roomKey` into `appleNwLoom` on macOS (when `NwNativeLib` is available) and iOS, and all platform `AppGraph`s expose the unified `CompositeLoom` without `PeerHostServerLoom` or `DynamicCompositeLoom`.
