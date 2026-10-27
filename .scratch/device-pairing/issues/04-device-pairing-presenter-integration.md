## 04: DevicePairingPresenter Integration & Streamlined UI State Binding

**What to build:**
Connect `DevicePairingPresenter` and `DevicePairingUi` to the new `DevicePairingSession`, removing the manual device name input field from `ScannerAuthorizationPanel` and wiring the top header card and SAS confirmation actions.

**Blocked by:** 02: Unified DevicePairingSession Interface & Enrolling Hoster Refactor, 03: Primary Joiner Session with SAS Confirmation & Zero-Prompt Delegation

**Status:** ready-for-agent

- [ ] Update `DevicePairingPresenter` to bind directly to `DevicePairingSession.state`.
- [ ] Wire `UpdateCurrentDeviceName` event to `identityRepository.updateCurrentDeviceName`.
- [ ] Replace `ConfirmAuthorization(sasCode, deviceName)` event with `ConfirmAuthorization(sasCode)` delegating to `session.confirmDelegation()`.
- [ ] Update `ScannerAuthorizationPanel` to display the remote device's advertised name as a read-only badge.
- [ ] Update `DevicePairingPresenterTest` to verify header editing and zero-prompt authorization.
