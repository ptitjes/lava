# 06: Device Pairing Declarative Session Effects & Sealed Mode State

**What to build:** The Device Pairing Screen presenter replaces its 21 retained mutable variables (including raw coroutine `Job` and session objects stored in `mutableStateOf`) and 22-field flat state with a mode-scoped sealed state hierarchy (`HostEnroll`, `ScannerAuthorize`, `DeviceManagement`) and decomposed `@Composable` mode presenters whose countdown timers and pairing sessions are driven declaratively by Compose lifecycle effects.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `DevicePairingScreen.State` models mode-specific state via a sealed hierarchy (`HostEnroll`, `ScannerAuthorize`, `DeviceManagement`) rather than exposing 22 flat properties across mutually exclusive modes.
- [ ] `DevicePairingPresenter` is decomposed into focused `@Composable` mode presenters (`presentHostEnroll`, `presentScannerAuthorize`, `presentDeviceManagement`), eliminating raw `Job?` and `DevicePairingSession?` references from `mutableStateOf`.
- [ ] The Pairing QR countdown timer and ephemeral host/joiner pairing sessions are managed declaratively via keyed `LaunchedEffect` / `produceRetainedState` blocks that automatically cancel and clean up when the active payload, scanned URI, or screen mode changes.
- [ ] Device Pairing UI and Circuit presenter tests verify Host Enrollment (Pairing QR generation, Short Authentication Code verification, expiration countdown, and peer approval), Scanner Authorization (manual URI entry, optical scan simulation, and error recovery), and Device Registry revocation.
