# 02: Metro Compile-Time `AppGraph` Hierarchy and Multiplatform Entry Points

**What to build:** Every multiplatform target (Desktop JVM, Android, iOS, and WasmJS) assembles its runtime engine, `Domain Repository` layer, storage drivers, and Circuit presenters through a compile-time verified Metro `AppGraph` rather than hardcoded in-memory singletons. Launching the application wires the resolved profile configuration into the target `@DependencyGraph`, initializing persistent `Durable Store` and `Derived Projection` dependencies automatically.

**Blocked by:** 01: Dual-Tier Local Persistence, XDG Profile Isolation, and Identity Bootstrapping

**Status:** resolved

- [x] Headless domain services (`LavaEngine`, `LavaTreeRepository`, `LavaDocumentRepository`, `LavaSearchRepository`, `LavaIdentityRepository`, `LavaAccessRepository`, `LavaSyncRepository`, `DocumentSessionManager`) and Circuit presenter factories are annotated for Metro constructor injection (`@Inject`) and scoped appropriately with `@SingleIn(AppScope::class)`.
- [x] A root `AppGraph` interface in common code exposes the application's entry-point dependencies (`LavaEngine`, domain repositories, Circuit presenter/UI factories, and `Loom`), implemented by target-specific `@SingleIn(AppScope::class) @DependencyGraph` sub-interfaces (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) with `@DependencyGraph.Factory` creation.
- [x] Initializing a platform `AppGraph` bootstraps the profile's persistent `User Master Identity` and `peerId` from `Durable Store`, creates `TreeProjection` schema tables on the platform `SqlDriver`, and triggers `ProjectionManager` catch-up before serving UI state.
- [x] `App` accepts an injected `AppGraph` instead of defaulting to `LavaEngine.createInMemory(peerId = "peer-desktop-1")`, and all leaf application entry points (including Desktop JVM with CLI `--data-dir` arguments) instantiate their platform `AppGraph` via `createGraphFactory`.
- [x] TestBalloon verification suites instantiate two independent `JvmAppGraph` instances pointed at separate temporary profile directories and verify that each graph has a distinct persistent `peerId`, isolated `FileSystemDurableStore` and `projection.db` state, and full workspace persistence across graph teardown and recreation.

## Resolution

### Summary of Changes
- Integrated Metro compile-time dependency injection across `core` and `shared` modules with compiler plugin and runtime configurations.
- Annotated headless domain repositories (`LavaTreeRepository`, `LavaDocumentRepository`, `LavaSearchRepository`, `LavaIdentityRepository`, `LavaAccessRepository`, `LavaSyncRepository`, `DocumentSessionManager`), `LavaEngine`, and `CircuitPresenterFactory` with `@SingleIn(AppScope::class)`, `@ContributesBinding(AppScope::class)`, and `@Inject`.
- Added assisted factory interfaces (`@AssistedFactory` / `@AssistedInject`) to all Circuit presenters (`WorkbenchPresenter`, `TreeNavigatorPresenter`, `DocumentEditorPresenter`, `OmnisearchPresenter`, `PeerKeyringPresenter`, `RootAccessPolicyPresenter`, `DevicePairingPresenter`, `NetworkDiagnosticsPresenter`, `EditorGridPresenter`).
- Defined the common root `AppGraph` interface and target-specific `@DependencyGraph(AppScope::class)` interfaces (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) with `@DependencyGraph.Factory`.
- Wired identity bootstrapping (`LavaIdentityRepository.bootstrap`), SQLite schema table creation, and projection catch-up into platform graph initialization.
- Updated `App` composable and leaf application entry points (`desktopApp`, `androidApp`, `iosApp`, `webApp`) to instantiate and consume platform `AppGraph` instances.
- Authored comprehensive TestBalloon verification suite `MetroAppGraphHierarchyTest` validating multi-graph isolation, persistent identity, workspace state preservation across restarts, and presenter factory functionality.

### Key Files Touched
- `app/shared/src/di/AppGraph.kt`: Root common AppGraph interface exposing engine, domain repositories, and presenter factories.
- `app/shared/src@jvm/di/JvmAppGraph.kt`: Desktop JVM target dependency graph with filesystem store, SQLite driver, and identity bootstrapping.
- `app/shared/src@android/di/AndroidAppGraph.kt`: Android target dependency graph.
- `app/shared/src@ios/di/IosAppGraph.kt`: iOS target dependency graph.
- `app/shared/src@wasmJs/di/WasmJsAppGraph.kt`: WasmJS target dependency graph.
- `core/src/circuit/CircuitFactories.kt`: Comprehensive `CircuitPresenterFactory` and `LavaCircuitPresenterFactory` binding Circuit screens to assisted presenter factories.
- `core/src/LavaEngine.kt`: Scoped LavaEngine with Metro `@SingleIn` and `@Inject`.
- `core/src/repository/*`: Domain repositories annotated with `@SingleIn`, `@ContributesBinding`, and `@Inject`.
- `core/src/circuit/*Contract.kt`: Presenters updated with `@AssistedInject` and nested `@AssistedFactory` interfaces.
- `app/shared/src/App.kt`: Updated top-level UI entry point to receive injected `AppGraph`.
- `app/desktopApp/src/main.kt`: Desktop JVM entry point instantiating `JvmAppGraph` with CLI `--data-dir` arguments.
- `app/shared/test@jvm/MetroAppGraphHierarchyTest.kt`: TestBalloon verification suite for graph isolation, persistent storage, and factory resolution.

### Verification Evidence
- `./kotlin test -p jvm -m shared`: All 57 tests passed (100% success).
- `./kotlin test -p jvm -m core`: All 313 tests passed (100% success).
