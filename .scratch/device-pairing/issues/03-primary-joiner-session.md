## 03: Primary Joiner Session with SAS Confirmation & Zero-Prompt Delegation

**What to build:**
Refactor `DevicePairingJoiner` to implement `DevicePairingSession`, introducing an explicit SAS confirmation state (`State.WaitingForConfirmation`) that automatically enrolls the secondary device using its advertised name without prompting for manual user typing.

**Blocked by:** 01: Local Device Name Persistence & Top Header Card

**Status:** ready-for-agent

- [ ] Refactor `DevicePairingJoiner` to provide `startJoining(pairingUri / payload): DevicePairingSession`.
- [ ] Transition to `State.WaitingForConfirmation` upon receiving `EnrollingHello`, capturing SAS code, fingerprint, and advertised name.
- [ ] Provide `confirmDelegation()` implementation on the joiner session to trigger cryptographic certificate issuance and delegation broadcast.
- [ ] Automatically enroll secondary device in `IdentityRepository` using the advertised name.
- [ ] Ensure `joiningJob` is properly tracked so `close()` reliably cancels in-flight join operations.
