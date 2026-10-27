## 02: Unified DevicePairingSession Interface & Enrolling Hoster Refactor

**What to build:**
Define the `DevicePairingSession` lifecycle contract and refactor `DevicePairingHoster` into a deep session that autonomously advertises the local device's name, eliminates redundant polling loops, and enforces a 300ms graceful drain delay after ACK transmission.

**Blocked by:** 01: Local Device Name Persistence & Top Header Card

**Status:** resolved

- [x] Define `DevicePairingState` sealed hierarchy and `DevicePairingSession : AutoCloseable` interface.
- [x] Refactor `DevicePairingHoster` to provide `startHosting(payload): DevicePairingSession`.
- [x] Populate `EnrollingHello.deviceName` using `identityRepository.getCurrentDeviceName()`.
- [x] Replace duplicate announcement loops with a unified `seam.peers` reactive collector and 1s keepalive.
- [x] Implement 3x `DelegationAck` broadcasts with 100ms intervals and a 300ms post-ACK drain delay prior to closing the seam.
- [x] Implement structured coroutine cancellation and `awaitCompletion()` in the hoster session.

## Resolution
- Created `core/src/repository/DevicePairingSession.kt` defining `DevicePairingState` and `DevicePairingSession`.
- Refactored `DevicePairingHoster` to implement `DevicePairingSession` and provide `startHosting(payload)`.
- Enrolled local device name from `identityRepository.getCurrentDeviceName()` in `EnrollingHello.deviceName`.
- Unified peer announcement collector on `seam.peers` with 1-second keepalive.
- Implemented 3x 100ms interval `DelegationAck` broadcasts and 300ms graceful drain delay before closing seam.
- Implemented structured coroutine cancellation and `awaitCompletion(timeout)` on host session.
- Verified in `DevicePairingTest.kt`.
