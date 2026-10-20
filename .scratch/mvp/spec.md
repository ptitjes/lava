`Status: ready-for-agent`

## Problem Statement

Lava currently runs each application instance as an isolated in-memory session (`LavaEngine.createInMemory(peerId = "peer-desktop-1")`). As a result:

1. **No Profile Isolation or Disk Persistence**: Launching two instances of the JVM desktop application on the same machine uses the same hardcoded `peerId`, generates ephemeral in-memory cryptographic identities that vanish on exit, ignores `--data-dir` and `XDG_DATA_HOME`, and has no `FileSystemDurableStore` or persistent `SQLDelight` `SqlDriver` wired to disk.
2. **No Multiplatform Dependency Injection or Platform Transport Assembly**: Dependencies are manually instantiated in-memory rather than assembled through a compile-time dependency injection graph (`AppGraph`) that provides target-specific storage and network transports (`CompositeLoom` combining WebSocket, mDNS, Apple `Network.framework` via `kuilt-nw`, and Android Nearby Connections).
3. **Incomplete End-to-End Device Pairing and Multi-User Collaboration**: While headless CRDT replication works over in-memory `FakeRoom`s and UI screens exist for Device Pairing, Peer Keyring, and Root Access Policy, `ActivityItem.KEYRING` currently routes to `DevicePairingView`, `ContactCard` URIs lack X25519 encryption public keys and rendezvous hints, and `LavaSyncRepository` does not open live `SeamRoom` sessions over a real `Loom` to synchronize `Shared Root` hierarchies, `Document` content, and ephemeral presence across processes.

---

## Solution

Introduce the **MVP Multi-Instance Persistence, Metro DI, and Live P2P Collaboration** architecture (`ADR-0015`):

1. **Metro Compile-Time Dependency Injection (`AppGraph`)**:
   - Wire headless `core` services, repositories, and Circuit presenter factories with Metro (`@Inject`, `@SingleIn(AppScope::class)`).
   - Define a root `AppGraph` interface in `app/shared` (`commonMain`) with target-specific `@DependencyGraph` sub-interfaces (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) supplying platform bindings for `DurableStore`, `SqlDriver`, and `Loom`.
2. **Dual-Tier Local Persistence & XDG Profile Isolation**:
   - Resolve per-instance profile data directories on Desktop JVM via `--data-dir=<path>` CLI flag, `$XDG_DATA_HOME/lava`, or platform user data directory fallback.
   - Persist authoritative CRDT snapshots, root manifests, and identity keys in `FileSystemDurableStore` using `kotlinx-io` (`SystemFileSystem`) atomic write-to-temp-and-rename semantics.
   - Persist derived query projections (`TreeProjection`, `FTS5SearchProjection`, `QuadStoreProjection`, `SqlTreeExpansionStorage`) using platform `SQLDelight` `SqlDriver` implementations (`JdbcSqliteDriver` at `<dataDir>/projection.db` on JVM, `AndroidSqliteDriver` on Android, `NativeSqliteDriver` on iOS, and an in-memory/JS fallback on WasmJS).
   - Bootstrap and persist each profile's `UserIdentity` (Ed25519 master keypair), `DeviceKeyPair` (Ed25519 signing + X25519 encryption), self-signed `DeviceCertificate`, and stable `peerId` in `DurableStore`.
3. **Platform `CompositeLoom` with `kuilt-nw` and Dynamic Ply Seeding**:
   - Compose platform transports via `CompositeLoom` backed by a dynamic `MutableStateFlow` of plies:
     - **JVM**: `ws` (`KtorClientLoom`), `mdns` (`MDNSPeerLinkFactory` with embedded Ktor WebSocket server + `JmDNS`), and on macOS (`NwNativeLib.jvmAvailability() is Available`) `nw` (`kuilt-nw` over Apple `Network.framework`).
     - **iOS**: `ws` (`KtorClientLoom`) and `nw` (`appleNwLoom` over Apple `Network.framework`, avoiding deprecated Apple Multipeer Connectivity).
     - **Android**: `ws` (`KtorClientLoom`) and `nearby` (`NearbyLoom`).
     - **WasmJS**: `ws` (`KtorClientLoom`).
   - Seed `CompositeLoom`'s active plies dynamically based on the `Rendezvous` type before `weave()` so incompatible plies never abort session establishment, and populate mandatory `roomKey` bearer secrets per session type (pairing `rendezvousToken` for Device Pairing; Root Content Key / epoch key digest for Shared Root sync).
4. **End-to-End Device Pairing & Multi-User Shared Root Sync**:
   - Mount `PeerKeyringView` on `ActivityItem.KEYRING`, keep `DevicePairingView` on `ActivityItem.SETTINGS`, and expose `RootAccessPolicyView` ("Share Root" with **"Copy Root Invite Link"** `lava:root?...`) plus **"Join Shared Root"** in `TreeNavigatorView`.
   - Extend `ContactCard` (`lava:user?...`) with the user's X25519 encryption public key and optional `rendezvousHint`.
   - Automatically discover and connect peers over LAN (`mDNS` / `nw` / `rendezvousHint`) or via direct `lava:root?...` / `lava:pair?...` URIs, opening a `SeamRoom` and attaching `connectTreeChannel`, `connectDocumentChannel`, and `connectPresenceChannel`.

---

## User Stories

1. As a desktop user or developer, I want to launch multiple instances of the JVM desktop app with different `--data-dir` CLI flags, so that I can run isolated user or device profiles side-by-side on the same machine.
2. As a Linux or macOS user, I want the desktop app to honor `XDG_DATA_HOME` (resolving to `$XDG_DATA_HOME/lava`) when `--data-dir` is not provided, so that my workspace data follows standard XDG Base Directory conventions.
3. As a desktop user, I want the app to fall back to the standard platform application data directory (`~/.local/share/lava` on Linux, `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows) when neither `--data-dir` nor `XDG_DATA_HOME` is set, so that my data persists automatically out of the box.
4. As a user launching Lava for the first time in a fresh profile directory, I want the app to generate and persist my cryptographic `UserIdentity`, `DeviceKeyPair`, self-signed `DeviceCertificate`, and unique `peerId` in `FileSystemDurableStore`, so that my identity is stable across restarts and never collides with another instance's replica ID.
5. As a returning user, I want Lava to reload my persisted `UserIdentity`, `DeviceKeyPair`, `DeviceCertificate`, `peerId`, `ContactCard` keyring, and enrolled device list from `FileSystemDurableStore` on startup, so that I retain my cryptographic identity and trust relationships across sessions.
6. As a user editing workspace hierarchies and documents, I want all CRDT snapshots and oplogs to be written atomically via `kotlinx-io` temp-file-and-rename in `FileSystemDurableStore`, so that an unexpected process crash or power loss never corrupts my authoritative workspace data.
7. As a user browsing my workspace tree and searching documents, I want the Derived Projection (`TreeProjection`, `FTS5SearchProjection`, `QuadStoreProjection`, `SqlTreeExpansionStorage`) to persist in a platform `SQLDelight` SQLite database (`projection.db`), so that tree navigation, full-text search, and folder expansion state load immediately on startup.
8. As a user whose SQLite projection file is deleted or out of date with `FileSystemDurableStore`, I want `ProjectionManager` to incrementally catch up or rebuild the SQLite tables from the authoritative `FileSystemDurableStore` watermarks on startup, so that derived state is always self-healing.
9. As a multiplatform developer, I want a root Metro `AppGraph` interface in `commonMain` with `@DependencyGraph` sub-interfaces per target platform (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`), so that all dependencies are verified at compile time without reflection or manual service-locator boilerplate.
10. As a user on macOS or iOS, I want local peer-to-peer discovery and transport to use `kuilt-nw` (Apple `Network.framework`) alongside WebSocket transport inside `CompositeLoom` rather than deprecated Multipeer Connectivity, so that Apple LAN connectivity uses supported modern APIs.
11. As a user on Linux, Windows, or macOS JVM, I want `JvmAppGraph` to compose `KtorClientLoom` (`ws`), `MDNSPeerLinkFactory` (`mdns`), and (on macOS when the native bridge is available) `kuilt-nw` (`nw`) inside `CompositeLoom`, so that my desktop instance can both host and join local or direct WebSocket sessions seamlessly.
12. As a user on Android or WasmJS, I want `AndroidAppGraph` and `WasmJsAppGraph` to provide platform-appropriate `CompositeLoom` bindings (`ws` + `nearby` on Android, `ws` on WasmJS), so that every target compiles and participates in the unified `Loom` architecture.
13. As a user initiating or joining a network session over `CompositeLoom`, I want the active plies in `CompositeLoom` to be seeded dynamically to match the `Rendezvous` type (`Rendezvous.New` vs. `WebSocketAdvertisement`, `MDNSAdvertisement`, or `NwTag`), so that an inapplicable transport ply never causes `CompositeLoom.weave()` to fail.
14. As a user pairing a secondary device via the `ActivityItem.SETTINGS` screen (`DevicePairingView`), I want the generated `lava:pair?...` URI to include a live rendezvous endpoint and derive a session-specific `roomKey` from the ephemeral `rendezvousToken`, so that my second device can connect over the platform `Loom` and complete the SAS verification handshake across processes.
15. As a user authorizing a secondary device during Device Pairing, I want the signed `DeviceCertificate` and master key delegation payload to be delivered back to the enrolling device over the live pairing `Room` and persisted in both devices' `FileSystemDurableStore`, so that both instances recognize the newly enrolled device.
16. As a user clicking the `ActivityItem.KEYRING` icon in the Activity Bar, I want to see the `PeerKeyringView` screen (separate from `DevicePairingView` on `ActivityItem.SETTINGS`), so that I can view my own `ContactCard` and import collaborators' `ContactCard`s.
17. As a user sharing my `ContactCard` (`lava:user?...`), I want it to include my Ed25519 signing public key, my X25519 encryption public key, and my current local rendezvous hint, so that collaborators have the cryptographic keys needed to wrap a `RootAccessPolicy` key box for me and can reach my instance on the network.
18. As a workspace owner in `TreeNavigatorView`, I want to open the `RootAccessPolicyView` ("Share Root") dialog for a Root and grant `WRITER` or `READER` access to a contact from my `PeerKeyringView`, so that a signed `RootAccessPolicy` with a wrapped Root Content Key is created and persisted for that collaborator.
19. As a workspace owner sharing a Root in `RootAccessPolicyView`, I want a **"Copy Root Invite Link"** action that produces a `lava:root?id=<rootId>&addr=<wsUrl>&key=<roomKey>` URI, so that I can send a direct connection link to a collaborator even when multicast mDNS is unavailable.
20. As a collaborator in `TreeNavigatorView`, I want a **"Join Shared Root"** action where I can paste a `lava:root?...` invite URI (in addition to automatic LAN/peer discovery), so that my instance mounts the shared root, connects to the host's `SeamRoom`, and immediately replicates the folder hierarchy.
21. As two users connected to the same `Shared Root` across two JVM instances, I want `LavaSyncRepository` to automatically bind `connectTreeChannel`, `connectDocumentChannel`, and `connectPresenceChannel` over the shared `SeamRoom`, so that folder structural changes, real-time character-by-character document edits, and live peer cursor/selection presence converge in real time across both windows.
22. As a workspace owner who revokes a collaborator's access in `RootAccessPolicyView` (confirming via the `AccessRevocationPrompt`), I want the Root epoch and symmetric Root Content Key (and derived `roomKey`) to rotate, so that the revoked collaborator cannot decrypt future updates.

---

## Implementation Decisions

1. **Metro DI & `AppGraph` Hierarchy**:
   - Apply the `dev.zacsweers.metro` compiler plugin to `core`, `app/shared`, and the leaf app modules as needed.
   - Annotate headless domain services in `core` (`LavaEngine`, `LavaTreeRepository`, `LavaDocumentRepository`, `LavaSearchRepository`, `LavaIdentityRepository`, `LavaAccessRepository`, `LavaSyncRepository`, `DocumentSessionManager`, and Circuit presenter factories) with `@Inject` and scope singletons with `@SingleIn(AppScope::class)`.
   - Define `interface AppGraph` in `app/shared` (`commonMain`) exposing the application-level entry points (`engine`, repositories, Circuit presenter/UI factories, and `loom`).
   - Define platform-specific `@SingleIn(AppScope::class) @DependencyGraph` sub-interfaces in `app/shared` platform source sets (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) with `@DependencyGraph.Factory` factories accepting platform configuration (such as the resolved profile data directory path on JVM or Android context where applicable).
   - Keep leaf app modules (`app/desktopApp`, `app/androidApp`, `app/iosApp`, `app/webApp`) as thin entry points that instantiate their platform `AppGraph` via `createGraphFactory` and pass it into `App(graph: AppGraph)`.

2. **Dual-Tier Local Persistence (`FileSystemDurableStore` + `SQLDelight`)**:
   - Implement `FileSystemDurableStore` in `kuilt-ext-tree` (or `core`) backed by `kotlinx-io` (`SystemFileSystem` and `Path`).
   - Encode `StoreKey` slashes safely into hierarchical paths under `<dataDir>/store/`, writing values to a sibling temporary file (`<file>.tmp`) and atomically renaming to the target path via `SystemFileSystem.atomicMove` so partial writes are impossible.
   - Keep `SqlDriver` and `TreeProjection.createTables(driver)` in `core` (since SQLite `FTS5` virtual tables are managed directly via `SqlDriver.execute`), and provide platform `SqlDriver` instances via Metro:
     - **JVM**: `JdbcSqliteDriver("jdbc:sqlite:<dataDir>/projection.db")`
     - **Android**: `AndroidSqliteDriver`
     - **iOS**: `NativeSqliteDriver`
     - **WasmJS**: In-memory/no-op fallback `SqlDriver` where SQLite JDBC/native is unavailable.
   - On `AppGraph` initialization, initialize schema tables via `TreeProjection.createTables(driver)` and invoke `ProjectionManager.catchUp()` (or `rebuildAll()` if watermarks are missing) to synchronize SQLite projections with `FileSystemDurableStore`.

3. **Desktop Profile Directory Resolution & Identity Bootstrapping**:
   - Resolve the Desktop JVM profile directory in priority order:
     1. `--data-dir=<path>` or `--data-dir <path>` command-line argument.
     2. `$XDG_DATA_HOME/lava` when the `XDG_DATA_HOME` environment variable is set and non-blank.
     3. Platform user data directory fallback (`~/.local/share/lava` on Linux, `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows).
   - Do **not** read `LAVA_DATA_DIR` or `XDG_DATA_DIRS`.
   - Extend `LavaIdentityRepository` to persist and reload a profile identity record (`identity/self.json` in `DurableStore`) containing the serialized `UserIdentity` (Ed25519 master keypair), `DeviceKeyPair` (Ed25519 signing + X25519 encryption keypairs), self-signed `DeviceCertificate`, and stable `peerId`. On first launch in an empty directory, generate and persist them before initializing `LavaEngine`.

4. **Platform `CompositeLoom`, `kuilt-nw` Wrappers, & Dynamic Ply Seeding**:
   - Avoid deprecated `kuilt-multipeer` on iOS and macOS; use `kuilt-nw` (`us.tractat.kuilt:kuilt-nw`) instead.
   - Implement a thin `Loom` adapter around `nwHost(pattern, "_lava._tcp")` (for `Rendezvous.New`) and `nwJoin(tag, "_lava._tcp")` (for `Rendezvous.Existing`) on iOS (`appleMain`) and macOS JVM (`jvmMain`, gated by `NwNativeLib.jvmAvailability() is NwNativeLib.Availability.Available`).
   - Construct a managed `CompositeLoom` per platform backed by `MutableStateFlow<List<Pair<PlyId, Loom>>>`:
     - **JVM**: `PlyId("ws") to KtorClientLoom(...)`, `PlyId("mdns") to MDNSPeerLinkFactory(...)`, plus `PlyId("nw") to MacOsNwLoom(...)` when `NwNativeLib` is available.
     - **iOS**: `PlyId("ws") to KtorClientLoom(...)` and `PlyId("nw") to IosNwLoom(...)`.
     - **Android**: `PlyId("ws") to KtorClientLoom(...)` and `PlyId("nearby") to NearbyLoom(...)` (when `GmsNearbyApi` is provided, falling back to `ws` when headless).
     - **WasmJS**: `PlyId("ws") to KtorClientLoom(...)`.
   - Wrap `CompositeLoom` in a dynamic ply controller that updates the `desired: MutableStateFlow<List<Pair<PlyId, Loom>>>` prior to calling `CompositeLoom.weave(rendezvous)`:
     - For `Rendezvous.New(pattern)`: seed with hosting-capable plies (`mdns` on JVM, `nw` on iOS, `nearby` on Android) and attach `nw` dynamically on macOS JVM after `weave()` returns.
     - For `Rendezvous.Existing(tag)`: seed with the ply matching the `Tag` runtime type (`WebSocketAdvertisement` -> `ws`, `MDNSAdvertisement` -> `mdns`, `NwTag` -> `nw`, `NearbyTag` -> `nearby`), then attach remaining passive/upgrade plies via `desired.value = ...` after `weave()` succeeds.
   - Always populate `Pattern.roomKey` and `Tag.roomKey` with a non-null bearer secret:
     - For **Device Pairing**: derive `roomKey` from the ephemeral pairing `rendezvousToken`.
     - For **Shared Root Sync**: derive `roomKey` from a hex digest of the Root's active symmetric Root Content Key / epoch key in `RootAccessPolicy` (or a deterministic root key digest when no policy exists yet).

5. **End-to-End Pairing, Keyring, & Shared Root Synchronization**:
   - Extend `ContactCardState` and `lava:user?...` URI formatting/parsing to include `encryptionPublicKeyHex` (X25519 public key) and an optional `rendezvousHint` (`ws://host:port/...`) alongside `userId`, `displayName`, and `masterPublicKeyHex`.
   - Update `App.kt` navigation so `ActivityItem.SETTINGS` renders `DevicePairingView` and `ActivityItem.KEYRING` renders `PeerKeyringView`.
   - Add a **"Share Root"** trigger in `TreeNavigatorView` opening `RootAccessPolicyView` (modal/panel) for the selected Root, and add a **"Copy Root Invite Link"** button in `RootAccessPolicyView` generating `lava:root?id=<rootId>&name=<name>&addr=<wsEndpoint>&key=<roomKey>` plus a **"Join Shared Root"** action in `TreeNavigatorView` accepting that URI.
   - In `LavaSyncRepository`, run a local host listener on JVM (embedded Ktor WebSocket server + mDNS advertisement) so each desktop instance has a live reachable `ws://127.0.0.1:<port>/...` endpoint and mDNS advertisement.
   - When a peer joins a shared root (via `lava:root?...` invite URI or automatic LAN/contact rendezvous), open a `SeamRoom` over the `Loom`, register the shared root in `LavaTreeRepository` if not yet present, and bind `engine.connectTreeChannel(room, rootId)`, `engine.connectDocumentChannel(room, docId)` (for open/subscribed documents), and `engine.connectPresenceChannel(room, docId)`.
   - During Device Pairing (`DevicePairingPresenter` / `LavaIdentityRepository`), open a pairing `SeamRoom` using the endpoint and `rendezvousToken` in `lava:pair?...` so the authorizing device transmits the signed `DeviceCertificate` back to the enrolling host device automatically.

---

## Testing Decisions

- **Philosophy**: Tests verify observable external behavior across public boundaries rather than internal implementation details. Every persistence feature is verified across a full close-and-reopen lifecycle, and every multi-peer collaboration feature is empirically verified for convergence across two independent peer instances.
- **Primary Testing Seams**:
  1. **`AppGraph` Multi-Peer & Restart Seam**: Instantiate two independent `AppGraph` instances backed by separate temporary profile directories (`FileSystemDurableStore` + `SqlDriver`) and connected via `CompositeLoom` (using an in-memory/loopback WebSocket or virtual ply). Verify identity persistence across restarts, projection catch-up/rebuild, Device Pairing handshake completion, Contact Card exchange, Root sharing (`lava:root?...`), tree replication, document CRDT convergence, and ephemeral presence propagation.
  2. **Circuit Presenter & Compose UI Seam (`app/shared`)**: Verify `ActivityItem.KEYRING` -> `PeerKeyringView`, `ActivityItem.SETTINGS` -> `DevicePairingView`, and `TreeNavigatorView` -> `RootAccessPolicyView` ("Share Root" / "Join Shared Root") state transitions and user interactions using Circuit presenter tests and Compose UI tests.
- **Modules Tested**: `kuilt-ext-tree`, `core`, `app/shared`, and `app/desktopApp`.
- **Prior Art**:
  - Multi-peer CRDT convergence tests in `core/test/P2PDocumentReplicationTest.kt`, `core/test/P2PTreeReplicationTest.kt`, and `core/test/EphemeralPresenceChannelsTest.kt`.
  - Identity and access control tests in `core/test/DevicePairingAndDelegationTest.kt` and `core/test/RootAccessPolicyAndGroupSharingTest.kt`.
  - UI and presenter tests in `app/shared/test/PeerKeyringAndAccessPolicyUiTest.kt` and `app/shared/test/DevicePairingUiTest.kt`.

---

## Out of Scope

- Cloud relay server implementation in `:server` (the `:server` module remains out of scope for `mvp`, which focuses on direct P2P / LAN / local multi-instance collaboration).
- Production camera barcode scanning on Desktop JVM (Desktop uses the existing QR generator + manual URI paste tab).
- Full browser IndexedDB persistence for WasmJS (WasmJS receives a valid `WasmJsAppGraph` with `KtorClientLoom` and in-memory storage fallback for `mvp`).
- End-to-end encrypted payload framing inside Kuilt `Room` channels beyond `kuilt-nw` TLS-PSK (`roomKey`) and `RootAccessPolicy` key boxes (full envelope encryption over untrusted relays is deferred to the relay milestone).

---

## Further Notes

- All domain terms adhere strictly to [`CONTEXT.md`](../../CONTEXT.md) (`AppGraph`, `CompositeLoom`, `FileSystemDurableStore`, `Durable Store`, `Derived Projection`, `Shared Root`, `Sync Room`, `Contact Card`, `Device Pairing`).
- Architectural alignment is governed by [`ADR-0003`](../../docs/adr/0003-kuilt-session-topology-and-sync-channels.md), [`ADR-0005`](../../docs/adr/0005-local-storage-and-incremental-projection.md), [`ADR-0008`](../../docs/adr/0008-ui-architecture-circuit-and-crdt-state-binding.md), [`ADR-0014`](../../docs/adr/0014-identity-device-pairing-and-access-control-flows.md), and [`ADR-0015`](../../docs/adr/0015-metro-di-and-multiplatform-app-graph.md).
