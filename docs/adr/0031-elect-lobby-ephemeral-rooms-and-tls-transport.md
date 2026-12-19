# 31. Priority `electLobby` Host Election, Ephemeral Rooms, and TLS Transport

Date: 2026-12-17
Status: Accepted
Related: [0003. Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics](0003-kuilt-session-topology-and-sync-channels.md), [0016. Symmetric CompositeLoom Sync Rooms, Reactive Session Observation, and Workbench Tab Synchronization](0016-direct-p2p-shared-root-sync-and-session-observation.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0029. Kuilt 0.7.8 Upgrade, `kuilt-seal` Key Boxes, `kuilt-identity` Device Keys, and Persona-Ready Admission](0029-kuilt-078-identity-seal-and-room-admission.md), [0030. Kuilt 0.7.9 Persona Identity, Recovery Bundles, Strict Admission, and Agent Delegations](0030-kuilt-079-persona-identity-and-delegations.md)
Amends: [0003. Kuilt Session Topology, Channel Multiplexing, and Sync Mechanics](0003-kuilt-session-topology-and-sync-channels.md), [0016. Symmetric CompositeLoom Sync Rooms, Reactive Session Observation, and Workbench Tab Synchronization](0016-direct-p2p-shared-root-sync-and-session-observation.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0029. Kuilt 0.7.8 Upgrade, `kuilt-seal` Key Boxes, `kuilt-identity` Device Keys, and Persona-Ready Admission](0029-kuilt-078-identity-seal-and-room-admission.md)

## Context

On Kuilt `0.7.8`, `LavaNetworkRoomManager` wrapped each long-lived `CompositeLoom` mesh `Seam` in a custom `NonClosingSeamView` + `RoomChannelSeamProxy`, electing room hosts continuously via `min(PeerId)` and re-adopting on `MembershipEvent.HostLost`. Meanwhile, `LavaDevicePairingCoordinator` bypassed `SeamRoom` entirely to weave a raw unframed `Loom` seam, JVM macOS `Network.framework` support relied on manual JNA reflection in `ui-app/src@jvm/net/NwPlatformLoom.kt`, and Lava's WebSocket layer was limited to plaintext LAN mDNS (`MdnsWebSocketMeshLoom`) with no remote relay/hub ply.

Kuilt `0.7.9` changes the transport and session landscape across four dimensions:

1. **Derived Unlinkable `PeerId`s Under `ActAs.Persona`**: Rooms acting as a Persona derive an opaque per-room `PeerId` (`SeamRoomFactory.derivedPeerId`), meaning apps can no longer bias `min(PeerId)` election strings—and custom `Loom` implementations must honor `rendezvous.selfId`. Kuilt `0.7.9` ships priority-aware `SeamRoomFactory.electLobby(pattern, priority)` that exchanges priorities natively via latched round messages.
2. **Ephemeral Persona Rooms (`ActAs.Ephemeral`)**: In-memory throwaway personas that write nothing to durable stores and send no `deviceId`.
3. **JVM `appleNwLoom` & Non-Null `roomKey`**: `kuilt-nw` `0.7.9` exposes `appleNwLoom(...)` directly on JVM (with graceful `FabricAvailability.Unavailable` off macOS, ABI validation, and native cleanup) and requires a non-null `Pattern.roomKey`.
4. **Persona-Aware WebSocket Hub & TLS/CA Pinning**: `kuilt-websocket` `0.7.9` introduces `KtorHubLinkLoom`, `HubDialContext`, `DeviceProofDialer`, and TLS/CA certificate pinning.

## Decisions

```mermaid
flowchart TD
    CL[CompositeLoom] --> LAN[LAN Plies: appleNwLoom / Nearby / TLS LAN WS]
    CL --> HUB[Optional PlyId hub: KtorHubLinkLoom + TLS/CA Pin]
    CL --> SRF[SeamRoomFactory]
    SRF -->|ActAs.Persona + Priority| EL[electLobby + Preemptive Handoff]
    SRF -->|ActAs.Ephemeral| EP[Pairing Room + Ad-Hoc Hook]
    EL -->|Room| MUX[MuxSeam via RoomChannelSeamProxy]
```

### 1. Replace `NonClosingSeamView` with Native `electLobby` + Preemptive Priority Handoff (Amends ADR-0003 & ADR-0016)

- **Native Priority Election**: Delete `NonClosingSeamView` and custom raw-seam `min(PeerId)` election in `LavaNetworkRoomManager`. Form `Personal Sync Room`s and `Shared Root Sync Room`s via `SeamRoomFactory.electLobby(pattern, priority)` using platform priority tiers (e.g., Desktop = `100`, Mobile = `50`, Web = `10`), automatically re-entering `electLobby` on `MembershipEvent.HostLost` and calling `ElectionLobby.start()` on `ElectionOutcome.BecameHost`.
- **Preemptive Handoff**: Because Kuilt `Member` does not carry election priority after lobby adoption, each admitted peer announces its platform priority over a lightweight room control frame on join. When an active host observes an admitted member with a strictly higher priority (subject to hysteresis/cooldown to prevent flapping on unstable links), the host flushes pending frames and performs a clean `Room.leave()`, triggering `HostLost` and an immediate `electLobby` re-election won by the higher-priority peer.
- **Keep `RoomChannelSeamProxy`**: Retain `RoomChannelSeamProxy` so `MuxSeam` and `KeyedQuilter` survive room re-attachment across `electLobby` cycles transparently.
- **Honor `rendezvous.selfId`**: Update custom Looms (`InMemoryMeshLoom`, `MdnsWebSocketMeshLoom`) to honor `rendezvous.selfId ?: selfPeerId` for derived Persona `PeerId`s.

### 2. Adopt `ActAs.Ephemeral` for Device Pairing & Throwaway Room Hook (Amends ADR-0017)

- **Pairing Over `Ephemeral Room`**: Migrate `LavaDevicePairingCoordinator` (`lava:pairing:<token>`) off raw unframed `Loom` seams onto a `SeamRoom` using `ActAs.Ephemeral` (with `Pattern.roomKey = token` so `kuilt-nw` works uniformly too). Retain the QR-pinned ephemeral P-256 ECDH / SAS confirmation on top so LAN MITM attacks remain impossible, then exchange `PersonaStore.endorse(...)` + `PersonaGraph.statements` + `PersonalSyncSecret` + active `Root Content Key`s cleanly over framed room channels.
- **General Ephemeral Hook**: Expose an `ActAs.Ephemeral` room entry point on `NetworkRoomManager` to support future anonymous or throwaway collaboration rooms without persisting state or leaking durable `deviceId`s.

### 3. `kuilt-websocket` `0.7.9`: Optional Pinned-TLS Hub Ply + LAN WebSocket TLS

- **Optional Hub Ply (`PlyId("hub")`)**: Add configurable relay/hub URL and optional pinned CA certificate settings in `SettingsStore`, wiring `KtorHubLinkLoom` (with `HubDialContext` and TLS/CA pinning) as an optional `PlyId("hub")` inside `CompositeLoom` alongside zero-config LAN plies. This enables cross-network sync and hub-backed `Inception` recovery lookup (ADR-0030) while keeping local-only operation default when unconfigured.
- **Platform TLS Pinning Policy (Fail-Closed)**: JVM and Android enforce custom CA / certificate pinning exclusively via Ktor CIO `X509TrustManager`. Browser `WebSocket` APIs on WasmJS do not expose custom TLS CA pinning, and iOS `Darwin` `Security.framework` pinning is deferred to a macOS-verified follow-up; on any platform without custom CA pinning support, supplying a non-blank `pinnedCaCertificate` **fails closed** (refusing to dial with a clear diagnostic error rather than silently ignoring the pin), and the Settings UI gates the PEM pin editor via `supportsCustomCaPinning` with a clear platform notice.
- **LAN WebSocket TLS Alignment**: Upgrade local LAN WebSocket dialing/serving (`MdnsWebSocketMeshLoom` and `LavaRendezvous`) to align with `kuilt-websocket` `0.7.9` TLS/CA pinning and `DeviceProofDialer` instead of plaintext `ws://`.

### 4. Simplify JVM `NwPlatformLoom` & Modernize Test Fakes

- **JVM `appleNwLoom`**: Replace manual JNA reflection in `ui-app/src@jvm/net/NwPlatformLoom.kt` with Kuilt `0.7.9`'s `us.tractat.kuilt.nw.appleNwLoom(...)`, ensuring `NwLoom.close()` is invoked on shutdown and every weave passes a non-null `Pattern.roomKey`.
- **Kuilt Test Fakes**: Migrate identity, admission, and room test suites across `core-identity`, `core-sync`, and `ui-app` to `kuilt-identity-test`'s `fakePersonaKeyStore`, `fakePersonaCache`, and virtual-time `fakeKeyStore`.

## Considered Options

- **Keep `NonClosingSeamView` + custom raw-seam priority beacon**: Rejected because duplicating Kuilt `0.7.9`'s native priority-exchange protocol on raw seams adds fragile custom framing and prevents deleting `NonClosingSeamView`.
- **Non-preemptive priority election (`electLobby` on `HostLost` only)**: Rejected so that opening a higher-capability desktop device reliably takes over hosting duties from a battery-constrained mobile host rather than leaving mobile pinned as host indefinitely.
- **Keep raw pairing seam and use `ActAs.Ephemeral` only for guest rooms**: Rejected because unifying pairing onto `Ephemeral Room` eliminates bespoke raw-seam framing/timeout logic and guarantees non-null `roomKey` compatibility with `kuilt-nw`.
- **Hub-only or LAN-only TLS**: Rejected in favor of wiring both optional pinned-TLS `KtorHubLinkLoom` for WAN sync and TLS-upgraded LAN WebSockets so no WebSocket transport remains plaintext.
- **Silently ignore `pinnedCaCertificate` on platforms without custom CA pinning (WasmJS / unimplemented iOS Darwin)**: Rejected because silently downgrading a user-configured TLS pin violates the security contract; failing closed with capability-gated UI prevents silent trust bypass.

## Consequences

- **Positive**: Deletes `NonClosingSeamView`, custom raw-seam host election, raw pairing seam plumbing, and manual JVM JNA reflection; desktop peers reliably host over mobile/web peers; pairing works uniformly across all `CompositeLoom` plies including `kuilt-nw`; optional pinned-TLS Hub unlocks WAN sync and lost-`Inception` recovery; test suites gain deterministic virtual-time Persona fakes.
- **Negative**: Preemptive handoff introduces a brief reconnect pause (mitigated by flushing and hysteresis/cooldown) when a higher-priority peer joins a mobile-hosted room; LAN WebSocket TLS requires certificate/pin provisioning across local peers; `electLobby` re-election slightly changes test setup in `PlatformCompositeLoomTest` and `NetworkRoomManagerTest`.
