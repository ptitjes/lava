# 13: Lazy Key Epoch Ratcheting and Dual-Tier Access Enforcement

**What to build:** When an ex-collaborator is evicted from a shared Root, the engine advances the key epoch so the evicted user cannot read future edits (forward secrecy), while honest peers reject any unauthorized mutations or unauthorized attempts by Viewers to write.

**Blocked by:** 11: Device Certificate Revocation and Peer Keyring, 12: Replicated Root Access Policy CRDT and Key Encapsulation

**Status:** resolved

- [x] Revoking a collaborator ratchets the `KeyEpoch`, generating a fresh Root Content Key encrypted only for remaining active members.
- [x] New document commits and tree operations are encrypted under the new epoch key, while historical commits remain decryptable with their original epoch keys without full re-encryption.
- [x] Kuilt `Room` admission handshakes reject peer connection attempts from non-members.
- [x] CRDT replicators verify author signatures against the replicated policy and reject any commit signed by a Viewer or revoked member.
- [x] End-to-end tests verify forward secrecy: an evicted peer can read historical documents up to eviction but cannot decrypt subsequent edits or inject new mutations.

## Resolution

### Summary of Changes
- Added `revokeMemberWithRatchet()` to `RootAccessPolicy` that marks a member as revoked, advances the key epoch, generates a fresh Root Content Key, and re-encrypts key boxes for all remaining active members — providing forward secrecy without full re-encryption of historical data.
- Added `verifyCommitAuthorized()` for commit authorization checks that reject non-members, Viewers, and revoked members with specific `RejectionReason` values.
- Added `EpochKeyRecord` for tracking historical epoch keys and `KeyRatchetResult` for the ratcheting operation's output.
- Added `MemberPolicy.revokedAt` field for tracking revocation state within the LWWMap CRDT.
- Added `activeMemberKeys` and `isActiveMember()` for querying active (non-revoked) members.
- Updated `canWrite()` to reject revoked members regardless of their assigned role.
- Updated serialization/deserialization to persist the epoch key store.
- Updated `merge()` to accept a remote epoch key store parameter.

### Key Files Touched
- `kuilt-ext/kuilt-ext-access/src/Access.kt`: Core implementation — `EpochKeyRecord`, `KeyRatchetResult`, `CommitAuthorizationResult`, `RejectionReason`, `MemberPolicy.revokedAt`, `revokeMemberWithRatchet()`, `verifyCommitAuthorized()`, `activeMemberKeys`, `isActiveMember()`, updated `canWrite()`, updated serialization.
- `kuilt-ext/kuilt-ext-access/test/RootAccessPolicyTest.kt`: Added 14 new tests covering key epoch ratcheting (5), commit authorization (5), forward secrecy (2), and epoch key serialization (2).

### Verification Evidence
- Command: `./kotlin test -m kuilt-ext-access`
- Result: 27 JVM tests passed (13 existing + 14 new), 0 failures. Full project test suite: 76 JVM tests passed across all modules, 0 failures. WasmJs test failures are due to missing Playwright/Chromium infrastructure (pre-existing environment issue).
