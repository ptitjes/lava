# Metro Dependency Injection, CoreGraph / AppGraph Split, and CompositeLoom Fabrics

Lava adopts Metro (`dev.zacsweers.metro`) for compile-time multiplatform dependency injection across two compiled graphs—a standalone `CoreGraph` (`CoreScope`) in `core` and a minimal `AppGraph` (`AppScope`) in `app/shared` composing `CoreGraph` via `@Includes`—consolidates platform targets onto a single common graph with thin per-platform transport/storage builders (`CompositeLoom`, favoring `kuilt-nw` over deprecated Apple Multipeer Connectivity on iOS and macOS), and wires dual-tier local persistence using `kotlinx-io` for `FileSystemDurableStore` alongside platform `SQLDelight` drivers.

## Status

Accepted

## Context

Lava's headless `core` engine and `app/shared` Compose Multiplatform UI were initially wired in-memory (`LavaEngine.createInMemory()`) without persistent storage, platform-specific transport assembly, or profile-isolated user directories, and later passed through an intermediate design with four identical per-platform `@DependencyGraph` interfaces (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) and a wide 27-property `AppGraph` in `app/shared`. Supporting real multi-instance, headless `core`, and cross-device collaboration across JVM, Android, iOS, and WasmJS requires:
1. Compile-time dependency injection that works consistently across all Kotlin Multiplatform targets without reflection, with clean scope separation between headless `core` (`CoreScope`) and the Compose/Circuit UI (`AppScope`).
2. Platform-specific transport composition combining LAN discovery and direct/relay transports (`kuilt-websocket`, `kuilt-mdns`, `kuilt-nw`, `kuilt-nearby`) behind a unified `Loom` abstraction, while avoiding Apple's deprecated Multipeer Connectivity framework on iOS and macOS.
3. Strict adherence to the Dual-Tier Storage Architecture (`ADR-0005`), persisting authoritative CRDT state and cryptographic identities via crash-safe file I/O (`kotlinx-io`) and derived query projections via platform `SQLDelight` SQLite drivers.
4. Configurable per-instance data directories (`--data-dir` and `XDG_DATA_HOME`) so multiple local JVM instances can run side-by-side as distinct users or devices.

## Decisions

1. **Two-Level Metro DI (`CoreGraph` in `core` + Minimal `AppGraph` in `app/shared`) & Single Common Graph**:
   - **Dedicated `CoreScope` & Standalone `CoreGraph` in `core`**: Domain stores, replication services, coordinators, `DocumentTypeRegistry`, `ProjectionPipeline`, `ReplicaId` provisioning, and default `CoreConfig` bindings (production eviction/debounce timeouts and dispatchers) in `core` are scoped to `@SingleIn(CoreScope::class)` and contributed via `@ContributesBinding(CoreScope::class)` / `@ContributesTo(CoreScope::class)` / `@ContributesIntoMap(CoreScope::class)`. `core` compiles `@SingleIn(CoreScope::class) @DependencyGraph(CoreScope::class) interface CoreGraph` with a single `Factory` accepting `(store: DurableStore, projectionDriver: SqlDriver?, peerId: String, loom: Loom, dispatcher: CoroutineDispatcher)` (plus optional `CoreConfig` overrides), exposes the headless stores/services (plus `projectionDriver: SqlDriver?`) required by downstream consumers, and owns `start()` (eagerly initializing `syncCoordinator` and launching `projectionPipeline.catchUp()`) and `suspend fun close()`.
   - **Dynamic Graph Overrides for Tests**: Multi-store integration tests override static production timings (e.g., 0ms eviction/debounce) using Metro's `createDynamicGraphFactory<CoreGraph.Factory>(FastTestBindings)` with `@BindingContainer` overrides (and runtime overrides such as `userId` or `sqliteDispatcher` via `CoreConfig`), retiring manual `TestLavaWorkspace` wiring once unit/Circuit suites migrate to Mokkery (`#60`–`#67`).
   - **Minimal `AppGraph` (`AppScope`) in `app/shared`**: `app/shared` enables Metro's native Circuit codegen (`enableCircuitCodegen: true` and `enableTopLevelFunctionInjection: true`). Class-based `Presenter`s (or their nested `@AssistedFactory` interfaces accepting only Circuit-provided `Screen` and `Navigator` parameters) and top-level `@Composable` `Ui` functions are annotated with `@CircuitInject(Screen::class, AppScope::class)`, contributing `Set<Presenter.Factory>` and `Set<Ui.Factory>` multibindings into `AppScope`. UI-scoped state stores (`WorkbenchGeometryStorage` and `TreeViewStateStore`, using `CoreGraph.projectionDriver`) also live in `app/shared` under `AppScope`.
   - **`AppGraph` Entry Point & Caller-Owned Lifecycle**: `app/shared` (`commonMain`) defines a single `@SingleIn(AppScope::class) @DependencyGraph(AppScope::class) interface AppGraph` whose `Factory.create(@Includes coreGraph: CoreGraph)` composes `CoreGraph` without duplicating per-platform `@DependencyGraph` sub-interfaces. `AppGraph` exposes only `val circuit: Circuit` (built from the contributed `Presenter.Factory` and `Ui.Factory` sets) and `fun close()` for UI-scoped resources.
   - **Thin Platform Builders & `App(circuit: Circuit)`**: Each platform source set in `app/shared` (`src@jvm`, `src@android`, `src@ios`, `src@wasmJs`) provides only the platform-specific builder creating `(DurableStore, SqlDriver?, Loom, peerId)` and instantiating `CoreGraph` + `AppGraph`. Leaf application modules (`app/desktopApp`, `app/androidApp`, `app/iosApp`, `app/webApp`) instantiate and own `CoreGraph` (`start()` / `close()`), pass it to `AppGraph.Factory`, close `AppGraph` and `CoreGraph` on teardown, and pass `appGraph.circuit` directly to `App(circuit = appGraph.circuit)`. Compose `@Preview` / `@DevelopmentEntryPoint` wrappers and `Platform*Test` suites explicitly create and close in-memory `CoreGraph` + `AppGraph` instances rather than relying on a global `getPlatformAppGraph()` helper.

2. **Symmetric Platform `CompositeLoom` & `kuilt-nw` Adoption**:
   - Each platform builder provides a single symmetric `Loom` composed via `CompositeLoom` backed by a `StateFlow<List<Pair<PlyId, Loom>>>` of available mesh-capable plies, where `weave(Rendezvous.New(pattern))` simultaneously advertises and discovers peers matching `(pattern.sessionName, pattern.roomKey)`:
     - **JVM**: Available plies are `PlyId("mdns")` (a symmetric mDNS + WebSocket mesh `Loom` combining `MDNSMultiAcceptHost` advertising/accepting with `MDNSServiceDiscoverer` + `KtorClientLoom` browsing/dialing, deduplicating pairwise links by `PeerId`) and on macOS hosts (`NwNativeLib.jvmAvailability() is Available`) `PlyId("nw")` backed by `kuilt-nw` (`appleNwLoom` over Apple `Network.framework` via `libkuilt.dylib`).
     - **iOS**: Available plies are `PlyId("nw")` (`appleNwLoom` over Apple `Network.framework`), replacing the deprecated `kuilt-multipeer` (`MultipeerConnectivity`) transport.
     - **Android**: Available plies are `PlyId("mdns")` (symmetric mDNS + WebSocket mesh `Loom`) and `PlyId("nearby")` (`NearbyLoom` over GMS Nearby Connections).
     - **WasmJS**: Uses `CompositeLoom` wrapping `PlyId("ws")` (`KtorClientLoom`).
   - **Session-Scoped `roomKey` Bearer Secrets**: To satisfy `kuilt-nw`'s mandatory TLS-PSK bearer secret (`Pattern.roomKey` / `Tag.roomKey`) and filter `mDNS` discoveries per room:
     - **Device Pairing (`lava:pairing:<token>`)**: Derives `roomKey` from the ephemeral pairing `rendezvousToken`.
     - **Personal Sync Room (`lava:user:<userId>`)**: Derives `roomKey` from the user's personal sync secret shared during device delegation.
     - **Shared Root Sync Room (`lava:root:<rootId>`)**: Derives `roomKey` from the Root's active epoch-bound symmetric `Root Content Key` (`RootAccessPolicy`).

3. **Dual-Tier Local Persistence (`kotlinx-io` + `SQLDelight`)**:
   - **Authoritative Tier (`FileSystemDurableStore`)**: Implemented using `kotlinx-io` (`SystemFileSystem`), storing CRDT snapshots, root manifests, and identity key material under the resolved profile data directory using atomic write-to-temp-and-rename semantics.
   - **Derived Projection Tier (`SQLDelight`)**: Keeps `SqlDriver` and `TreeProjection.createTables(driver)` in `core`, while each platform builder provides its persistent `SqlDriver` (`JdbcSqliteDriver("jdbc:sqlite:<dataDir>/projection.db")` on JVM, `AndroidSqliteDriver` on Android, `NativeSqliteDriver` on iOS, and in-memory/JS fallback on WasmJS) wired into `CoreGraph` (`ProjectionPipeline`, `SearchQueryService`, `TreeViewStateStore` via `CoreGraph.projectionDriver`).

4. **Profile Data Directory Resolution & Persistent Identity Bootstrapping**:
   - On Desktop JVM, the profile data directory resolves in priority order:
     1. Explicit CLI flag `--data-dir=<path>` (or `--data-dir <path>`).
     2. `$XDG_DATA_HOME/lava` when `XDG_DATA_HOME` is non-empty.
     3. Platform user data directory fallback (`~/.local/share/lava` on Linux, `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows).
   - On startup, `LavaIdentityRepository` loads the persisted `UserIdentity` (Ed25519 master keypair), `DeviceKeyPair` (Ed25519 signing + X25519 encryption), self-signed `DeviceCertificate`, and stable `peerId` from `DurableStore`, or generates and persists them on first launch.

5. **End-to-End Multi-User & Multi-Device Rendezvous**:
   - `ContactCardState` and `lava:user?...` URIs include both the user's Ed25519 signing public key (`masterPublicKeyHex`) and X25519 encryption public key (`encryptionPublicKeyHex`) for `RootAccessPolicy` key-box wrapping.
   - `ActivityItem.KEYRING` mounts `PeerKeyringView` (distinct from `DevicePairingView` on `ActivityItem.SETTINGS`), and `TreeNavigatorView` exposes both `RootAccessPolicyView` ("Share Root" with a **"Copy Root Invite Link"** `lava:root?id=<rootId>&name=<name>&key=<roomKey>`) and a **"Join Shared Root"** action.
   - Peers discover and connect automatically over `CompositeLoom` (`mdns` / `nw` / `nearby` / `in-memory`) using only `(sessionName, roomKey)`, converging symmetrically into a `SeamRoom` via `SeamRoomFactory.adopt` and attaching `connectTreeChannel`, `connectDocumentChannel`, and `connectPresenceChannel`.
