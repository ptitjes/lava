# 11: Device Certificate Revocation and Peer Keyring

**What to build:** Users can revoke lost or compromised devices so they are immediately excluded from future replication, and maintain a trusted local keyring of collaborator contact cards exchanged out-of-band.

**Blocked by:** 10: Interactive Ephemeral QR Pairing Handshake

**Status:** resolved

- [x] User Master Identity can publish a signed `DeviceRevocation` statement designating a revoked device public key.
- [x] Replicators verify incoming operations against the active revocation list and immediately drop mutations from revoked devices.
- [x] A local append-only `PeerKeyring` stores verified public identity cards exchanged via contact QR codes or URIs (`lava:user?...`).
- [x] End-to-end tests verify that revoking a device immediately prevents it from contributing further updates to connected peers.

## Resolution

### Summary of Changes
- Added `DeviceRevocation` and `SignedDeviceRevocation` data classes for signed revocation statements.
- Added `UserIdentity.revokeDevice()` extension function for publishing revocations.
- Added `UserIdentity.verifyRevocation()` for verifying revocation signatures against the issuing user's master key.
- Added `RevocationList` for tracking active revocations with immutable `add()` and `merge()` operations.
- Added `RevocationList.verifyCommitNotRevoked()` extension for rejecting commits from revoked devices.
- Added `ContactCard` data class for exportable identity credentials with `lava:user?...` URI encoding/decoding.
- Added `PeerKeyring` for storing verified contact cards with lookup by user ID.
- Added `UserIdentity.toContactCard()` for creating contact cards from user identities.

### Key Files Touched
- `kuilt-ext/kuilt-ext-identity/src/Identity.kt`: Added DeviceRevocation, SignedDeviceRevocation, RevocationList, ContactCard, ContactCardEntry, PeerKeyring, and associated functions.
- `kuilt-ext/kuilt-ext-identity/test/IdentityTest.kt`: Added 24 new tests covering device revocation, revocation lists, commit verification, contact cards, peer keyring, and end-to-end revocation blocking.

### Verification Evidence
- Command: `./kotlin test -m kuilt-ext-identity`
- Result: 44 JVM tests passed (20 existing + 24 new), 0 failures.
