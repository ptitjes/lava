## 05: End-to-End Pairing Handshake & Protocol Verification

**What to build:**
Author comprehensive integration tests verifying the entire hoster-joiner pairing protocol across normal flows, graceful seam teardown, cancellations, and network edge cases.

**Blocked by:** 04: DevicePairingPresenter Integration & Streamlined UI State Binding

**Status:** ready-for-agent

- [ ] Author test cases in `DevicePairingTest` for full end-to-end pairing with advertised device names.
- [ ] Verify that the primary device reliably receives `DelegationAck` and transitions to `Completed` before seam closure.
- [ ] Verify cancellation on hoster and joiner cleans up resources deterministically.
- [ ] Verify invalid SAS code rejections and timeout handling.
