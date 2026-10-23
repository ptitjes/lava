# Metro Dependency Injection, Platform AppGraphs, and CompositeLoom Fabrics

Lava adopts Metro (`dev.zacsweers.metro`) for compile-time multiplatform dependency injection, defines a common `AppGraph` root interface in `app/shared` with target-specific `@DependencyGraph` sub-interfaces (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`), composes platform network transports via Kuilt's `CompositeLoom` (favoring `kuilt-nw` over deprecated Apple Multipeer Connectivity on iOS and macOS), and wires dual-tier local persistence using `kotlinx-io` for `FileSystemDurableStore` alongside platform `SQLDelight` drivers.

## Status

Accepted

## Context

Lava's headless `core` engine and `app/shared` Compose Multiplatform UI were initially wired in-memory (`LavaEngine.createInMemory()`) without persistent storage, platform-specific transport assembly, or profile-isolated user directories. Supporting real multi-instance and cross-device collaboration across JVM, Android, iOS, and WasmJS requires:
1. Compile-time dependency injection that works consistently across all Kotlin Multiplatform targets without reflection.
2. Platform-specific transport composition combining LAN discovery and direct/relay transports (`kuilt-websocket`, `kuilt-mdns`, `kuilt-nw`, `kuilt-nearby`) behind a unified `Loom` abstraction, while avoiding Apple's deprecated Multipeer Connectivity framework on iOS and macOS.
3. Strict adherence to the Dual-Tier Storage Architecture (`ADR-0005`), persisting authoritative CRDT state and cryptographic identities via crash-safe file I/O (`kotlinx-io`) and derived query projections via platform `SQLDelight` SQLite drivers.
4. Configurable per-instance data directories (`--data-dir` and `XDG_DATA_HOME`) so multiple local JVM instances can run side-by-side as distinct users or devices.

## Decisions

1. **Metro DI & `AppGraph` Hierarchy in `app/shared`**:
   - Headless repositories, session managers, and workspace storage bindings in `core` are annotated with `@Inject` and scoped to `@SingleIn(AppScope::class)` where appropriate.
   - `app/shared` enables Metro's native Circuit codegen (`enableCircuitCodegen: true` and `enableTopLevelFunctionInjection: true`). Class-based `Presenter`s (or their nested `@AssistedFactory` interfaces accepting only Circuit-provided `Screen` and `Navigator` parameters) and top-level `@Composable` `Ui` functions are annotated with `@CircuitInject(Screen::class, AppScope::class)`, contributing `Set<Presenter.Factory>` and `Set<Ui.Factory>` multibindings into `AppScope`.
   - `app/shared` (`commonMain`) defines the root `interface AppGraph` providing a single `@SingleIn(AppScope::class)` `Circuit` instance built via `Circuit.Builder().addPresenterFactories(presenterFactories).addUiFactories(uiFactories).build()`, alongside `LavaEngine`, repositories, `DocumentSessionManager`, and `Loom`.
   - Each platform source set in `app/shared` (`src@jvm`, `src@android`, `src@ios`, `src@wasmJs`) defines a final `@SingleIn(AppScope::class) @DependencyGraph` sub-interface (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) providing platform-specific bindings (`Loom`, `DurableStore`, `SqlDriver`, and data directory paths).
   - Leaf application modules (`app/desktopApp`, `app/androidApp`, `app/iosApp`, `app/webApp`) remain thin entry points that instantiate their platform `AppGraph` via `createGraphFactory` and pass it to `App(graph)`.

2. **Platform `Loom` Composition, Dynamic Plies, & `kuilt-nw` Adoption**:
   - Each platform `AppGraph` provides a `Loom` composed via `CompositeLoom` backed by a `MutableStateFlow<List<Pair<PlyId, Loom>>>`:
     - **JVM**: Available plies are `PlyId("ws")` (`KtorClientLoom`), `PlyId("mdns")` (`MDNSPeerLinkFactory` backed by embedded Ktor WebSocket server + `JmDNS`), and on macOS hosts (`NwNativeLib.jvmAvailability() is Available`) `PlyId("nw")` backed by `kuilt-nw` (`nwHost`/`nwJoin` over Apple `Network.framework` via `libkuilt.dylib`).
     - **iOS**: Available plies are `PlyId("ws")` (`KtorClientLoom`) and `PlyId("nw")` (`appleNwLoom` over Apple `Network.framework`), replacing the deprecated `kuilt-multipeer` (`MultipeerConnectivity`) transport.
     - **Android**: Available plies are `PlyId("ws")` (`KtorClientLoom`) and `PlyId("nearby")` (`NearbyLoom` over GMS Nearby Connections).
     - **WasmJS**: Uses `CompositeLoom` wrapping `PlyId("ws")` (`KtorClientLoom`).
   - **Dynamic Ply Seeding (`MutableStateFlow`)**: Because `CompositeLoom.weave(rendezvous)` requires all initially active plies in `plies.value` to succeed during `weave()`, the `MutableStateFlow` is seeded prior to `weave(rendezvous)` with only the ply(s) compatible with the target `Rendezvous` (e.g., `mdns` when hosting `Rendezvous.New`, or the specific fabric matching `Rendezvous.Existing(tag)` such as `WebSocketAdvertisement` -> `ws`, `MDNSAdvertisement` -> `mdns`, `NwTag` -> `nw`), and additional plies are attached dynamically via `desired.value = ...` once `weave()` returns.
   - **Session-Scoped `roomKey` Bearer Secrets**: To satisfy `kuilt-nw`'s mandatory TLS-PSK bearer secret (`Pattern.roomKey` / `Tag.roomKey`) and isolate concurrent LAN sessions:
     - **Device Pairing (`lava:pair?...`)**: Derives `roomKey` from the ephemeral pairing `rendezvousToken`.
     - **Shared Root Sync (`lava:root?...` / LAN)**: Derives `roomKey` from the Root's active symmetric Root Content Key (or deterministic root/epoch key digest in `RootAccessPolicy`).

3. **Dual-Tier Local Persistence (`kotlinx-io` + `SQLDelight`)**:
   - **Authoritative Tier (`FileSystemDurableStore`)**: Implemented using `kotlinx-io` (`SystemFileSystem`), storing CRDT snapshots, root manifests, and identity key material under the resolved profile data directory using atomic write-to-temp-and-rename semantics.
   - **Derived Projection Tier (`SQLDelight`)**: Keeps `SqlDriver` and `TreeProjection.createTables(driver)` in `core`, while each platform `AppGraph` provides its persistent `SqlDriver` (`JdbcSqliteDriver("jdbc:sqlite:<dataDir>/projection.db")` on JVM, `AndroidSqliteDriver` on Android, `NativeSqliteDriver` on iOS, and in-memory/JS fallback on WasmJS) wired into `LavaEngine`, `ProjectionManager`, `SearchRepository`, and `SqlTreeExpansionStorage`.

4. **Profile Data Directory Resolution & Persistent Identity Bootstrapping**:
   - On Desktop JVM, the profile data directory resolves in priority order:
     1. Explicit CLI flag `--data-dir=<path>` (or `--data-dir <path>`).
     2. `$XDG_DATA_HOME/lava` when `XDG_DATA_HOME` is non-empty.
     3. Platform user data directory fallback (`~/.local/share/lava` on Linux, `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows).
   - On startup, `LavaIdentityRepository` loads the persisted `UserIdentity` (Ed25519 master keypair), `DeviceKeyPair` (Ed25519 signing + X25519 encryption), self-signed `DeviceCertificate`, and stable `peerId` from `DurableStore`, or generates and persists them on first launch.

5. **End-to-End Multi-User & Multi-Device Rendezvous**:
   - `ContactCardState` and `lava:user?...` URIs include both the user's Ed25519 signing public key (`masterPublicKeyHex`), X25519 encryption public key (`encryptionPublicKeyHex`) for `RootAccessPolicy` key-box wrapping, and an optional `rendezvousHint` (e.g., local WebSocket/mDNS endpoint).
   - `ActivityItem.KEYRING` mounts `PeerKeyringView` (distinct from `DevicePairingView` on `ActivityItem.SETTINGS`), and `TreeNavigatorView` exposes both `RootAccessPolicyView` ("Share Root" with a **"Copy Root Invite Link"** `lava:root?id=<rootId>&name=<name>&addr=<wsUrl>&peer=<hostPeerId>&key=<roomKey>`) and a **"Join Shared Root"** action.
   - Peers discover and connect automatically over LAN (`mDNS` / `nw` / `rendezvousHint`) or directly via the `lava:root?...` invite URI, opening a `SeamRoom` and attaching `connectTreeChannel`, `connectDocumentChannel`, and `connectPresenceChannel`.
