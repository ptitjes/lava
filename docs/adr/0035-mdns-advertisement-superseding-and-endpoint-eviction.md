# 35. mDNS Advertisement Superseding, Endpoint Eviction, and Single-Owner Close

Date: 2026-12-21
Status: Accepted
Related: [0031. Priority `electLobby` Host Election, Ephemeral Rooms, and TLS Transport](0031-elect-lobby-ephemeral-rooms-and-tls-transport.md)

## Context

On-device testing between an Android peer (FP5) and a JVM desktop peer revealed three interacting failure modes in the mDNS + pinned-TLS WebSocket transport (`MdnsWebSocketMeshLoom` on JVM and `AndroidMdnsWebSocketClientLoom` on Android):

1. **Stale advertisements across JVM restarts**: `JvmAppGraphs.createDefaultLoom` appends a random `sessionSuffix` to `selfPeerId` and binds an ephemeral port (`port = 0`). When the JVM restarts, it advertises a new `serverPeerId` and port, so clients keying `latestAds` and `retiredInstances` solely by `ad.serverPeerId` never supersede the dead advertisement.
2. **Unbounded `ECONNREFUSED` retry storms**: Without service-lost eviction or fast-fail handling, clients retried dead endpoints up to 100 times with a 1-second cap and logged full stack traces on every refusal.
3. **Teardown races and missed goodbyes**: On JVM shutdown, `advertiser.unregister()` and `jmdnsInstance.close()` ran fire-and-forget on detached scopes before the Netty server stopped. On seam close, `pumpSessionFrames`'s `finally` block raced `closeSync`'s close job on the same `WebSocketSession`, causing abrupt TCP resets (`SocketException: Connection reset`).

## Decisions

### 1. Optional Restart-Superseding TXT Metadata (`node` + `startedAt`)

- Keep ephemeral listening ports (`port = 0`) and random `sessionSuffix` values on `selfPeerId` to preserve compatibility with ADR-0031 derived `PeerId`s and multi-process tests.
- Add optional `node` (stable base peer/device identifier without `sessionSuffix`) and `startedAt` (epoch milliseconds from `System.currentTimeMillis()`) keys to mDNS `txtExtensions`.
- `JvmAppGraphs.createDefaultLoom` passes its base `peerId` as `nodeId` to `MdnsWebSocketMeshLoom`. Callers that omit `nodeId` (or share a base ID across concurrent processes) opt out of node-level superseding automatically.
- When a client receives a matching advertisement whose `(node, startedAt)` has the same `node` and a different `serverPeerId`:
  - If `incoming.startedAt > existing.startedAt`, retire the old `serverPeerId`, remove its `latestAds` entry, cancel any pending outgoing dial job for it, and clear evicted-endpoint entries for that old peer.
  - If `incoming.startedAt < existing.startedAt`, treat the incoming advertisement as stale and retire it immediately.
  - On equal timestamps, keep both peers (do not supersede on ties).

### 2. Fast-Fail `ECONNREFUSED` Eviction (Symmetric on JVM & Android)

- Distinguish hard connection-refused errors (`ConnectException` / `ECONNREFUSED` / `Connection refused`) from transient network/TLS timeouts.
- Cap consecutive refused attempts at **4** with backoff steps `250 ms → 500 ms → 1 s → 2 s`, logging the stack trace only on the first refusal and downgrading subsequent attempts to concise warnings.
- Once exhausted, record the exact `(serverPeerId, host, port, instance)` tuple in a bounded evicted set (LRU cap: `128`) and remove `latestAds[serverPeerId]` only if it still points to that same endpoint. Repeated discovery callbacks for the same dead tuple are ignored, while an advertisement with a new host, port, or `instance` dials immediately.

### 3. Discovery Departures & Bounded Single-Owner Teardown

- Consume discovery departures on both JVM and Android to remove departed peers from `latestAds` and cancel pending outgoing dial jobs when no active link exists.
  - **JVM** continues to consume Kuilt's `MDNSServiceDiscoverer.departures()`.
  - **Android** replaces `MDNSServiceDiscoverer` with the local single-registration `MdnsServiceBrowser` (using cancellable API 34+ `ServiceInfoCallback` and a timeout-bounded, `onLost()`-releasing legacy `resolveService()` fallback) because `kuilt-mdns-android:0.7.9` (and `main` at `54069ac6`) has three internal NSD defects tracked upstream as `kuilt#4890`, `kuilt#4891`, and `kuilt#4892`. Revisit returning Android to `MDNSServiceDiscoverer` once those upstream fixes ship.
- Enforce a single close owner per `WebSocketSession`: when `isClosed.get()` is true, `pumpSessionFrames`'s `finally` block skips closing `wsSession` so `closeSync` / `close` owns session shutdown exclusively.
- On JVM teardown, await `advertiser.unregister()` and `jmdnsInstance.close()` with a bounded `500 ms` timeout before stopping the Netty server so mDNS goodbye packets can leave.
- Log read exceptions caught in JVM `MdnsWebSocketMeshSeam.pumpSessionFrames` instead of silently swallowing them.

## Considered Options

- **Drop `sessionSuffix` / stabilize listening port**: Rejected because unique per-launch `selfPeerId`s avoid collisions in multi-process tests and ephemeral ports avoid local port conflicts.
- **Persisted monotonic launch counter instead of `startedAt`**: Rejected to avoid plumbing durable storage into `MdnsWebSocketMeshLoom`.
- **Evict on the very first `ECONNREFUSED` vs. slow retry forever**: Rejected in favor of 4 fast retries to tolerate brief restart races without creating indefinite log/socket storms.
- **Custom local NSD/JmDNS loss listener vs. Kuilt `departures()`**: Initially used Kuilt's `MDNSServiceDiscoverer.departures()` directly on both platforms (verified in `kuilt-mdns` `0.7.9`). Amended 2026-12-29 after on-device Fairphone 5 `dumpsys servicediscovery` captures proved `kuilt-mdns-android:0.7.9`'s internal `NsdManagerBrowser` permanently deadlocks its legacy `resolving` slot (`kuilt#4890`), leaks legacy `ResolutionListener`s instead of using API 34+ `ServiceInfoCallback` (`kuilt#4891`), and opens duplicate `discoverServices()` registrations for `discoveries()` and `departures()` (`kuilt#4892`); JVM remains on `MDNSServiceDiscoverer`.

## Consequences

- **Positive**: Restarts cleanly supersede stale advertisements; dead endpoints stop dialing after 4 fast attempts; mDNS goodbyes leave before Netty stops; concurrent session close races are eliminated; JVM read exceptions are observable in logs.
- **Negative**: Cross-device clock skew is irrelevant (each `node` compares only its own `startedAt`), though a significant backward wall-clock jump on the same host could temporarily treat a restarted ad as older than a still-cached ad until the old ad departs or is evicted.
