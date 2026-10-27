# Device Pairing Improvements

## Problem Statement

When users pair a new secondary device with their existing Lava workstation, they encounter friction and reliability issues:
1. Users must rush to type a device name on the primary device while a pairing countdown timer is ticking.
2. The secondary device gives no indication of what name it will use and defaults to a generic `"Secondary Device"` string.
3. Network race conditions frequently cause pairing to fail with timeout errors on the primary device even though the secondary device successfully imported the identity credentials.
4. Callers and UI presenters must coordinate fragmented callbacks and asymmetric lifecycles across host and joiner classes.

## Solution

1. Provide an inline, editable **Top Device Name Header Card** at the top of the pairing screen so each device configures its own identity upfront.
2. Propagate the configured device name automatically in the rendezvous announcement (`EnrollingHello`), eliminating manual naming text fields on the authorizing primary device.
3. Introduce a unified **`DevicePairingSession`** abstraction that standardizes state flow observation, cancellation, and explicit SAS code confirmation.
4. Implement a **graceful seam drain protocol** with spaced ACK broadcasts to guarantee reliable transport termination.

## User Stories

1. As a user on a new device, I want to view and edit my device's name at the top of the pairing screen before initiating pairing, so that it is identified accurately across my devices.
2. As a user, if I clear the device name field, I want it to fall back automatically to a sensible default (`"Lava Device"`), so that my device is never left unnamed.
3. As a user pairing a secondary device, I want the primary device to automatically recognize the name chosen on my secondary device, so that I don't have to retype the name on the primary device.
4. As a user on the primary device scanning a pairing QR code, I want to see the secondary device's name and SAS verification code clearly presented for confirmation, so that I can verify I am approving the correct device.
5. As a user on the primary device, I want to approve pairing with a single confirmation tap without entering any text fields, so that authorization is fast and effortless.
6. As a user on the secondary device, I want the pairing process to complete cleanly and reliably without timing out or failing when the connection closes, so that my device connects to sync immediately.
7. As a developer, I want both host and joiner pairing operations to expose a unified `DevicePairingSession` with `StateFlow<DevicePairingState>`, so that UI presenters and test harnesses have a single, cohesive interface.
8. As a developer, I want calling `session.close()` on an active joiner or hoster to deterministically cancel all underlying coroutines and release network rendezvous seams.

## Implementation Decisions

- **Domain Model & Interface**:
    - `DevicePairingSession` interface exposing `val state: StateFlow<DevicePairingState>`, `suspend fun awaitCompletion(timeout): Result<Unit>`, and `suspend fun confirmDelegation(customDeviceName?)`.
    - `DevicePairingState` sealed hierarchy: `Idle`, `Advertising`, `Connecting`, `WaitingForEnrollingDevice`, `WaitingForConfirmation`, `Delegating`, `Completed`, `Failed`, `Cancelled`.
- **IdentityRepository Extensions**:
    - `getCurrentDeviceName(): String` and `updateCurrentDeviceName(name: String)`.
    - Mutates `_enrolledDevices` for `isCurrentDevice == true` and persists to `identity/devices.json`.
- **Protocol & Transport**:
    - `DevicePairingHoster.startHosting(payload)` advertises local device name in `EnrollingHello`.
    - `DevicePairingHoster` broadcasts 3 `DelegationAck` frames at 100ms intervals and enforces a 300ms graceful drain delay before closing the Kuilt seam.
    - `DevicePairingJoiner.startJoining(payload)` transitions to `WaitingForConfirmation` and issues certificate upon `confirmDelegation()`.
- **UI & Circuit Presenter**:
    - `DevicePairingScreen.State` includes `currentDeviceName: String`.
    - `DevicePairingScreen.Event` includes `UpdateCurrentDeviceName(name)`.
    - `DevicePairingUi` renders `CurrentDeviceNameHeaderCard` at the top of the screen above mode tabs.
    - `ScannerAuthorizationPanel` displays read-only target device name badge and SAS code confirmation button without text inputs.

## Testing Decisions

- **Unit Tests (`IdentityRepositoryTest`)**:
    - Verify get/update device name mutations and durability in `identity/devices.json`.
    - Verify blank/whitespace fallback handling.
- **Protocol Tests (`DevicePairingTest`)**:
    - Full hoster-joiner handshake simulation using in-memory `Loom` instances.
    - Verify advertised device name auto-enrolls on joiner.
    - Verify graceful drain ensures joiner receives ACK before hoster closes seam.
    - Verify cancellation and timeout behavior on `DevicePairingSession`.
- **UI Presenter Tests (`DevicePairingPresenterTest`)**:
    - Verify header name edits dispatch repository updates.
    - Verify SAS confirmation event triggers session delegation without requiring device name parameter.

## Out of Scope

- Remote device renaming after initial pairing (handled in existing Device Management mode).
- Multi-party simultaneous pairing sessions.
- Direct root key box transfer during ephemeral pairing (roots synchronize over personal sync room).

## Further Notes

- Aligns directly with ADR 0002 (Cryptographic Identity and Pairing), ADR 0014 (Identity & Pairing Flows), and ADR 0017.
