## 04: DevicePairingPresenter Integration & Streamlined UI State Binding

**What to build:**
Connect `DevicePairingPresenter` and `DevicePairingUi` to the new `DevicePairingSession`, removing the manual device name input field from `ScannerAuthorizationPanel` and wiring the top header card and SAS confirmation actions.

**Blocked by:** 02: Unified DevicePairingSession Interface & Enrolling Hoster Refactor, 03: Primary Joiner Session with SAS Confirmation & Zero-Prompt Delegation

**Status:** resolved

- [x] Update `DevicePairingPresenter` to bind directly to `DevicePairingSession.state`.
- [x] Wire `UpdateCurrentDeviceName` event to `identityRepository.updateCurrentDeviceName`.
- [x] Replace `ConfirmAuthorization(sasCode, deviceName)` event with `ConfirmAuthorization(sasCode)` delegating to `session.confirmDelegation()`.
- [x] Update `ScannerAuthorizationPanel` to display the remote device's advertised name as a read-only badge.
- [x] Update `DevicePairingPresenterTest` to verify header editing and zero-prompt authorization.

## Resolution
- Refactored `DevicePairingPresenter` to bind directly to `DevicePairingSession.state` across host and joiner sessions.
- Wired `UpdateCurrentDeviceName` event to `identityRepository.updateCurrentDeviceName`.
- Updated `ScannerAuthorizationPanel` in `DevicePairingUi.kt` to present a clean, read-only enrolled device badge displaying the remote machine's advertised name.
- Updated `ConfirmAuthorization` event to trigger zero-prompt delegation via `session.confirmDelegation()`.
- Added test cases in `DevicePairingCircuitTest.kt` verifying header card edits, read-only advertised name badge rendering, and zero-prompt multi-instance pairing.
