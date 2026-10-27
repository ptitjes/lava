## 02: Unified DevicePairingSession Interface & Enrolling Hoster Refactor

**What to build:**
Define the `DevicePairingSession` lifecycle contract and refactor `DevicePairingHoster` into a deep session that autonomously advertises the local device's name, eliminates redundant polling loops, and enforces a 300ms graceful drain delay after ACK transmission.

**Blocked by:** 01: Local Device Name Persistence & Top Header Card

**Status:** ready-for-agent

- [ ] Define `DevicePairingState` sealed hierarchy and `DevicePairingSession : AutoCloseable` interface.
- [ ] Refactor `DevicePairingHoster` to provide `startHosting(payload): DevicePairingSession`.
- [ ] Populate `EnrollingHello.deviceName` using `identityRepository.getCurrentDeviceName()`.
- [ ] Replace duplicate announcement loops with a unified `seam.peers` reactive collector and 1s keepalive.
- [ ] Implement 3x `DelegationAck` broadcasts with 100ms intervals and a 300ms post-ACK drain delay prior to closing the seam.
- [ ] Implement structured coroutine cancellation and `awaitCompletion()` in the hoster session.
