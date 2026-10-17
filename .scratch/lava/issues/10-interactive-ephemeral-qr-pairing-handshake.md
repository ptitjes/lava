# 10: Interactive Ephemeral QR Pairing Handshake

**What to build:** Users can enroll a new secondary device (such as a mobile phone) into their personal network by scanning an ephemeral, low-density Pairing QR code displayed on an existing paired device over the local network.

**Blocked by:** 09: Two-Tier Cryptographic Identity and Device Delegation

**Status:** resolved

- [x] The enrolling device generates an ephemeral keypair and displays a low-density QR code payload (`lava:pair?k=...&r=...&t=...`).
- [x] Existing device scans the QR code and establishes a mutually authenticated, X25519 encrypted channel over local network transport.
- [x] Both devices present visual fingerprint verification confirmation to prevent man-in-the-middle attacks.
- [x] Upon confirmation, the existing device issues a signed `DeviceCertificate` and securely transfers symmetric Root Content Keys to the new device.
- [x] End-to-end tests verify the full two-stage pairing protocol and credential exchange between two simulated devices.

## Resolution

### Summary of Changes
- Implemented `PairingQRCode` with low-density URI format (`lava:pair?k=...&r=...&t=...`), Base32-encoded ephemeral X25519 public keys, configurable TTL, and URI payload parsing.
- Implemented `ShortAuthenticationCode` (SAC) deriving an 8-character grouped alphanumeric verification fingerprint (`XXXX-XXXX`) from the shared secret for visual MITM protection.
- Implemented `PairingProtocol` orchestrating two-stage X25519 ECDH key agreement between initiator and responder peers.
- Implemented symmetric `RootContentKey` packaging and `EncryptedRootKeyBox` envelope encryption/decryption via AES-256-GCM using the derived shared secret.
- Added comprehensive TestBalloon suites verifying low-density QR encoding, URI parsing, deterministic SAC derivation, certificate issuance, symmetric Root Content Key transfer, and end-to-end delegated commit verification.

### Key Files Touched
- `kuilt-ext/kuilt-ext-identity/src/Identity.kt`: Pairing QR generator/parser, ShortAuthenticationCode derivation, Root Content Key encryption/decryption, and PairingProtocol handshake.
- `kuilt-ext/kuilt-ext-identity/test/IdentityTest.kt`: Multi-stage handshake tests, SAC determinism tests, symmetric Root Content Key transfer tests, and simulated two-device end-to-end verification.

### Verification Evidence
- Command: `./kotlin task :kuilt-ext-identity:testJvm`
- Result: All 20 tests across 12 containers passed in 346 ms with zero failures.
- Command: `./kotlin task :core:testJvm`
- Result: All 64 tests across 43 containers passed with zero failures.
- Command: `./kotlin task :kuilt-ext-tree:testJvm`
- Result: All 5 tests across 8 containers passed with zero failures.
