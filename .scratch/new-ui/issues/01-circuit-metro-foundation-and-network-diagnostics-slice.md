# 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice

**What to build:** Application developers and users can resolve a single, Metro-multibound Slack `Circuit` instance from `AppGraph` across all four multiplatform targets (Desktop JVM, Android, iOS, and Web/WasmJS) and drive the live `Sync Room` Network Diagnostics experience end-to-end as a true Slack Circuit `Screen`, class-based `@Composable` `Presenter`, and `@CircuitInject` top-level `@Composable` `Ui`. Opening the Network Diagnostics screen streams per-peer transport telemetry (`Active`, `Idle`, `Unreachable`, round-trip latency, and `Ply` replication watermarks) from `SyncRepository` using Compose state retention, allows users to trigger an immediate anti-entropy resync or full `Derived Projection` rebuild on a Compose-managed coroutine scope, and is verified deterministically through `AppGraph.circuit`, `Presenter.test`, and `TestEventSink` while keeping existing application screens compiling during the expand phase.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] Multiplatform Slack Circuit 0.39.0 artifacts (`circuit-foundation`, `circuit-codegen-annotations`, `circuit-overlay`, `circuit-serialization`, and `circuit-test`) and Metro 1.4.5 Circuit code generation (`enableCircuitCodegen: true` and `enableTopLevelFunctionInjection: true`) are configured for `app/shared` and compile cleanly across JVM, Android, iOS, and WasmJS targets.
- [x] `AppGraph` provides a `@SingleIn(AppScope::class)` `val circuit: Circuit` built from Metro's `Set<Presenter.Factory>` and `Set<Ui.Factory>` multibindings alongside a default `@SingleIn(AppScope::class)` `WorkspaceGeometryStorage` binding, keeping existing factory properties intact during the expand phase so the full repository stays green.
- [x] `NetworkDiagnosticsScreen`, `NetworkDiagnosticsUiState`, and `NetworkDiagnosticsUiEvent` live in `app/shared`'s `diagnostics` feature package and implement Slack Circuit's `Screen` (`@Serializable`), `CircuitUiState`, and `CircuitUiEvent` contracts without `DummySyncRepository` fallback singletons.
- [x] `NetworkDiagnosticsPresenter` is a class-based `Presenter<NetworkDiagnosticsUiState>` annotated for Metro `@CircuitInject` in `AppScope`, implementing `@Composable override fun present(): NetworkDiagnosticsUiState` with `collectAsRetainedState`, `retain`, and `rememberStableCoroutineScope()` to observe `SyncRepository` telemetry and dispatch `ForceAntiEntropyResync` and `RebuildDerivedProjections` intents.
- [x] `NetworkDiagnosticsUi` is a stateless top-level `@CircuitInject(NetworkDiagnosticsScreen::class, AppScope::class) @Inject @Composable` function that renders per-peer transport health, Lamport watermarks, and self-healing recovery controls solely from `NetworkDiagnosticsUiState` and its `eventSink`.
- [x] TestBalloon suites in `app/shared` verify that `AppGraph.circuit` resolves both `NetworkDiagnosticsPresenter` and `NetworkDiagnosticsUi`, and deterministically test state emissions, peer telemetry updates, anti-entropy resync, and projection rebuild intents using `Presenter.test` and `TestEventSink` without `delay(...)` polling.

## Resolution

### Summary of Changes
- Integrated Slack Circuit 0.39.0 multiplatform dependencies (`circuit-foundation`, `circuit-codegen-annotations`, `circuit-overlay`, `circuit-serialization`, `circuit-test`) into `libs.versions.toml` and `app/shared/module.yaml`.
- Extended `AppGraph` with `@SingleIn(AppScope::class) val circuit: Circuit` configured via `CircuitGraphModule` with Metro multibindings for `Set<Presenter.Factory>` and `Set<Ui.Factory>`, plus default `WorkspaceGeometryStorage`.
- Created feature contracts `NetworkDiagnosticsScreen`, `NetworkDiagnosticsUiState`, and `NetworkDiagnosticsUiEvent` under `io.github.ptitjes.lava.diagnostics`.
- Implemented `NetworkDiagnosticsPresenter` with `@CircuitInject`, Compose retained state (`collectAsRetainedState`, `retain`, `rememberStableCoroutineScope`), and intent handlers for Merkle anti-entropy resync and SQLite projection rebuilds.
- Created stateless `@CircuitInject` top-level composable `NetworkDiagnosticsUi` rendering per-peer telemetry, transport mode indicators, and self-healing recovery triggers.
- Authored TestBalloon test suite `NetworkDiagnosticsCircuitTest` proving Circuit DI resolution from `AppGraph.circuit`, deterministic state emission transitions using `Presenter.test`, and event sink recording via `TestEventSink`.

### Key Files Touched
- `libs.versions.toml`: Added Circuit library declarations.
- `app/shared/module.yaml`: Configured Circuit dependencies, serialization, and test dependencies.
- `app/shared/src/ui/di/AppGraph.kt`: Added `circuit` and `workspaceGeometryStorage` bindings to `AppGraph`.
- `app/shared/src/ui/utils/CircuitRetainedUtils.kt`: Provided Circuit retained state utilities.
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsScreen.kt`: Defined Circuit screen and contract interfaces.
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsPresenter.kt`: Implemented Circuit presenter and Metro factory.
- `app/shared/src/ui/screens/diagnostics/NetworkDiagnosticsUi.kt`: Implemented Circuit UI composable and Metro factory.
- `app/shared/test/ui/screens/NetworkDiagnosticsCircuitTest.kt`: Authored TestBalloon test suite.

### Verification Evidence
- Command: `./kotlin test -m shared`
- Result: All 66 tests passed (including `NetworkDiagnosticsCircuitTest` and `MetroAppGraphHierarchyTest`).
