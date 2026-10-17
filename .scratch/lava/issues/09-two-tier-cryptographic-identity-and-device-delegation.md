# 09: Two-Tier Cryptographic Identity and Device Delegation

**What to build:** Users can manage a permanent sovereign User Master Identity while their physical devices use separate delegated Device Keys, ensuring that losing or retiring a device never compromises the user's permanent cryptographic identity.

**Blocked by:** 04: P2P Tree Channel Replication over Kuilt Room

**Status:** resolved

- [x] `kuilt-ext-identity` implements two-tier key hierarchy using `cryptography-kotlin`: Ed25519 User Master Identity and local Ed25519 signing / X25519 encryption Device Keys.
- [x] User Master Identity issues a signed `DeviceCertificate` delegating authoring and replication authority to the device public key.
- [x] Generated document commits and tree operations are signed with the active device key accompanied by the device certificate.
- [x] Peers verify device signatures against the root user identity using the certificate chain.
- [x] End-to-end tests verify key creation, delegation certificate issuance, and cryptographic verification of signed mutations.

## Resolution

### Summary of Changes
- Created `kuilt-ext/kuilt-ext-identity` module with two-tier cryptographic identity: `UserIdentity` (Ed25519 master keypair), `DeviceKeyPair` (Ed25519 signing + X25519 encryption), `DeviceCertificate` (signed delegation), and `SignedCommit` (authenticated operations).
- Bumped `cryptography-kotlin` from 0.4.0 to 0.6.0 to access EdDSA (Ed25519) and XDH (X25519) support.

### Key Files Touched
- `kuilt-ext/kuilt-ext-identity/module.yaml`: Module configuration with cryptography-kotlin dependency.
- `kuilt-ext/kuilt-ext-identity/src/Identity.kt`: Core identity types — `UserIdentity`, `DeviceKeyPair`, `DeviceCertificate`, `DeviceCertificatePayload`, `SignedCommit`.
- `kuilt-ext/kuilt-ext-identity/test/IdentityTest.kt`: 10 tests covering key generation, certificate issuance, chain verification, unauthorized device rejection, and tampered payload detection.
- `libs.versions.toml`: Bumped cryptography to 0.6.0, added `cryptography-provider-jdk` test dependency.
- `project.yaml`: Registered new `kuilt-ext-identity` module.

### Verification Evidence
- Command: `./kotlin test -m kuilt-ext-identity`
- Result: All 10 JVM tests passed (key generation, certificate issuance, signature verification, unauthorized device rejection, tampered payload rejection, signed commit packaging).
- Full suite: `./kotlin test` — 68 JVM tests passed across all modules with no regressions.
