# 03: Two-Device Ephemeral Pairing Circuit Slice

**What to build:** Users can enroll a new device into their cryptographic `UserIdentity` or authorize a joining device over a live `Loom` transport fabric using the Two-Device Ephemeral Pairing flow (`DevicePairingScreen`, `DevicePairingPresenter`, and `DevicePairingUi`) built on Slack Circuit and Metro `@CircuitInject` in `app/shared`. Switching between Host Enrollment, Scanner Authorization, and Device Management modes, running the 180-second ephemeral QR/SAS countdown timer, verifying Short Authentication Strings (SAS), completing live `LavaRendezvous` pairing handshakes, and revoking enrolled device certificates all execute inside `@Composable override fun present()` with Compose state retention and lifecycle-bound coroutine scopes.

**Blocked by:** 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice

**Status:** ready-for-agent

- [ ] `DevicePairingScreen`, `PairingMode`, `PairingTab`, `DevicePairingUiState`, `DevicePairingUiEvent`, `DevicePairingPresenter`, and `DevicePairingUi` are colocated in `app/shared`'s `pairing` feature package and implement Slack Circuit's `Screen`, `CircuitUiState`, `CircuitUiEvent`, class-based `@Composable` `Presenter`, and top-level `@CircuitInject` `@Composable` `Ui` contracts.
- [ ] `DevicePairingPresenter` uses `@AssistedInject` (injecting `IdentityRepository` and `Loom` from Metro alongside `@Assisted DevicePairingScreen`) with a nested `@CircuitInject(DevicePairingScreen::class, AppScope::class) @AssistedFactory` interface conforming to Metro's Circuit codegen rules.
- [ ] Ephemeral pairing payload generation, countdown timer ticks/expiration, QR payload scanning, SAS code validation, live `LavaRendezvous` host/join handshakes over `Loom`, and device revocation are managed inside `@Composable override fun present()` using `retain`, `collectAsRetainedState`, and `rememberStableCoroutineScope()`.
- [ ] `DevicePairingUi` is annotated with `@CircuitInject(DevicePairingScreen::class, AppScope::class) @Inject @Composable` and renders QR/SAS host enrollment, scanner/manual entry authorization, and enrolled device management purely from `DevicePairingUiState` and its `eventSink`.
- [ ] TestBalloon suites in `app/shared` deterministically verify host enrollment, countdown expiration and refresh, QR/SAS handshake completion over an in-memory `Loom`, and device certificate revocation via `Presenter.test` and `TestEventSink` without arbitrary `delay(...)` polling.
