# 02: Peer Keyring & Shared Root Access Policy Circuit Slices

**What to build:** Users can manage their cryptographic contacts in the Peer Keyring and administer per-Root collaborator permissions in the Shared Root Access Policy view through real Slack Circuit `Screen`, class-based `@Composable` `Presenter`, and `@CircuitInject` top-level `Ui` components in `app/shared`. Users can inspect their local `UserIdentity` fingerprint, export or import `lava:user?...` contact cards, search and verify peers, grant or change `Owner`/`Editor`/`Reader` roles on a `Shared Root`, and execute the `Access Revocation Prompt` with automatic symmetric key rotation—with `RootAccessPolicyPresenter` resolving the active local user directly from the Metro-injected `IdentityRepository` rather than a hardcoded `"self"` assisted parameter.

**Blocked by:** 01: Circuit & Metro Foundation, `AppGraph.circuit` Multibindings, and Network Diagnostics Slice

**Status:** resolved

- [x] `PeerKeyringScreen`, `PeerKeyringUiState`, `PeerKeyringUiEvent`, `PeerKeyringPresenter`, and `PeerKeyringUi` are colocated in `app/shared`'s `keyring` feature package, implementing Slack Circuit's `Screen`, `CircuitUiState`, `CircuitUiEvent`, class-based `@Composable` `Presenter`, and top-level `@CircuitInject` `@Composable` `Ui` contracts without `DummyIdentityRepository` stubs.
- [x] `RootAccessPolicyScreen`, `RootAccessPolicyUiState`, `RootAccessPolicyUiEvent`, `RootAccessPolicyPresenter`, and `RootAccessPolicyUi` are colocated in `app/shared`'s `access` feature package without `DummyAccessRepository` stubs.
- [x] `RootAccessPolicyPresenter` uses `@AssistedInject` with a nested `@CircuitInject(RootAccessPolicyScreen::class, AppScope::class) @AssistedFactory` interface whose `create` method accepts only `RootAccessPolicyScreen` (and `Navigator` if needed), resolving the current user's identity reactively from the Metro-injected `IdentityRepository` instead of taking a non-Circuit `@Assisted currentUserId: String` parameter.
- [x] Both `PeerKeyringPresenter` and `RootAccessPolicyPresenter` implement `@Composable override fun present()` using `retain`, `collectAsRetainedState`, and `rememberStableCoroutineScope()` to manage contact search/import/share dialogs, member role grants, invite URI generation, and the two-step `Access Revocation Prompt` with key ratchet state updates.
- [x] `AppGraph.circuit` automatically multibinds the generated presenter and UI factories for both `PeerKeyringScreen` and `RootAccessPolicyScreen`.
- [x] TestBalloon suites in `app/shared` deterministically verify contact card URI parsing/generation, contact import/removal, role assignment, owner-only permissions, and collaborator revocation key rotation via `Presenter.test` and `TestEventSink` without `delay(...)` sleeps.

## Resolution

### Summary of Changes
- Implemented `PeerKeyringScreen`, `PeerKeyringUiState`, `PeerKeyringUiEvent`, `PeerKeyringPresenter`, and `PeerKeyringUi` under `io.github.ptitjes.lava.ui.screens.keyring`.
- Implemented `RootAccessPolicyScreen`, `RootAccessPolicyUiState`, `RootAccessPolicyUiEvent`, `RootAccessPolicyPresenter`, and `RootAccessPolicyUi` under `io.github.ptitjes.lava.ui.screens.access`.
- Configured reactive local user identity resolution in `RootAccessPolicyPresenter` via Metro-injected `IdentityRepository` with `@AssistedInject` and `@CircuitInject`.
- Added multiplatform JSON serialization dependency to `app/shared/module.yaml` for deterministic contact card parsing and generation.
- Authored TestBalloon test suites `PeerKeyringCircuitTest` and `RootAccessPolicyCircuitTest` verifying DI resolution via `AppGraph.circuit`, deterministic presenter state transitions using `Presenter.test`, and UI interactions using `TestEventSink`.

### Key Files Touched
- `app/shared/module.yaml`: Added `$libs.kotlinx.serialization.json` dependency.
- `app/shared/src/ui/screens/keyring/PeerKeyringScreen.kt`: Circuit screen, URI formatting/parsing helpers, events, and UI state contract.
- `app/shared/src/ui/screens/keyring/PeerKeyringPresenter.kt`: Circuit presenter with retained state and Metro factories.
- `app/shared/src/ui/screens/keyring/PeerKeyringUi.kt`: Circuit UI composable with contact management and share/import dialogs.
- `app/shared/src/ui/screens/access/RootAccessPolicyScreen.kt`: Circuit screen, policy item models, events, and UI state contract.
- `app/shared/src/ui/screens/access/RootAccessPolicyPresenter.kt`: Circuit presenter with assisted injection, key ratchet rotation, and Metro factories.
- `app/shared/src/ui/screens/access/RootAccessPolicyUi.kt`: Circuit UI composable with collaborator list, role changing, and access revocation dialog.
- `app/shared/test/ui/screens/keyring/PeerKeyringCircuitTest.kt`: TestBalloon test suite for Peer Keyring Circuit slice.
- `app/shared/test/ui/screens/access/RootAccessPolicyCircuitTest.kt`: TestBalloon test suite for Root Access Policy Circuit slice.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
- Result: All 82 tests passed successfully with zero failures.
