# 16: Two-Device Ephemeral Pairing QR Handshake and Device Delegation

**What to build:** An intuitive two-device pairing screen featuring an ephemeral Pairing QR code with an animated countdown ring and Short Authentication Code (SAS) fallback, camera scanner viewfinder, and one-click Device Certificate delegation without exposing the User Master Identity private key.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** resolved

- [x] Enrolling device opens an ephemeral rendezvous listener and displays a compact Pairing QR with a 180-second circular countdown timer.
- [x] Monospace 8-character Short Authentication Code (SAS) displays as a human-verifiable fallback for camera-less device pairing.
- [x] Authorizing device scans the QR code or verifies the SAS code, confirms device fingerprint, and assigns a friendly device name.
- [x] Authorizing device signs a Device Certificate and transmits pairwise encrypted key boxes without exposing master private keys.
- [x] Device management settings display enrolled devices with one-click revocation actions.

## Resolution

### Summary of Changes
- Implemented `DevicePairingContract` and `DevicePairingPresenter` managing ephemeral rendezvous listener, pairing QR data with 180s countdown timer, and 8-character Short Authentication Code (SAS).
- Implemented camera QR scanner viewfinder with simulated capture / file import fallback, device fingerprint confirmation, and friendly name assignment.
- Built device certificate issuance and cryptographic delegation transmitting encrypted key boxes without master key exposure, plus enrolled device management with revocation.
- Added comprehensive unit and UI tests in `DevicePairingAndDelegationTest` and `DevicePairingUiTest`.

### Key Files Touched
- `app/shared/src/ui/pairing/DevicePairingView.kt`: Pairing UI composables including QR display, SAS code, scanner viewfinder, and device delegation flows.
- `core/src/circuit/DevicePairingContract.kt`: Circuit presenter state and event models for pairing lifecycle and device management.
- `core/src/repository/IdentityRepository.kt`: Cryptographic pairing handshake, SAS generation, and device certificate delegation.
- `core/test/DevicePairingAndDelegationTest.kt`: Unit tests verifying ephemeral pairing, SAS code validation, and delegation security.
- `app/shared/test/DevicePairingUiTest.kt`: UI tests verifying countdown timers, SAS verification, and device list interactions.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
- Command: `./kotlin test -m core -p jvm`
- Result: All tests passed with zero failures across all test suites.
