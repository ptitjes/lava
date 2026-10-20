# 02: Metro Compile-Time `AppGraph` Hierarchy and Multiplatform Entry Points

**What to build:** Every multiplatform target (Desktop JVM, Android, iOS, and WasmJS) assembles its runtime engine, `Domain Repository` layer, storage drivers, and Circuit presenters through a compile-time verified Metro `AppGraph` rather than hardcoded in-memory singletons. Launching the application wires the resolved profile configuration into the target `@DependencyGraph`, initializing persistent `Durable Store` and `Derived Projection` dependencies automatically.

**Blocked by:** 01: Dual-Tier Local Persistence, XDG Profile Isolation, and Identity Bootstrapping

**Status:** ready-for-agent

- [ ] Headless domain services (`LavaEngine`, `LavaTreeRepository`, `LavaDocumentRepository`, `LavaSearchRepository`, `LavaIdentityRepository`, `LavaAccessRepository`, `LavaSyncRepository`, `DocumentSessionManager`) and Circuit presenter factories are annotated for Metro constructor injection (`@Inject`) and scoped appropriately with `@SingleIn(AppScope::class)`.
- [ ] A root `AppGraph` interface in common code exposes the application's entry-point dependencies (`LavaEngine`, domain repositories, Circuit presenter/UI factories, and `Loom`), implemented by target-specific `@SingleIn(AppScope::class) @DependencyGraph` sub-interfaces (`JvmAppGraph`, `AndroidAppGraph`, `IosAppGraph`, `WasmJsAppGraph`) with `@DependencyGraph.Factory` creation.
- [ ] Initializing a platform `AppGraph` bootstraps the profile's persistent `User Master Identity` and `peerId` from `Durable Store`, creates `TreeProjection` schema tables on the platform `SqlDriver`, and triggers `ProjectionManager` catch-up before serving UI state.
- [ ] `App` accepts an injected `AppGraph` instead of defaulting to `LavaEngine.createInMemory(peerId = "peer-desktop-1")`, and all leaf application entry points (including Desktop JVM with CLI `--data-dir` arguments) instantiate their platform `AppGraph` via `createGraphFactory`.
- [ ] TestBalloon verification suites instantiate two independent `JvmAppGraph` instances pointed at separate temporary profile directories and verify that each graph has a distinct persistent `peerId`, isolated `FileSystemDurableStore` and `projection.db` state, and full workspace persistence across graph teardown and recreation.
