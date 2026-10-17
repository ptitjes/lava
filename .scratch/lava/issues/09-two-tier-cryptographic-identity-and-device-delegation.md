# 09: Two-Tier Cryptographic Identity and Device Delegation

**What to build:** Users can manage a permanent sovereign User Master Identity while their physical devices use separate delegated Device Keys, ensuring that losing or retiring a device never compromises the user's permanent cryptographic identity.

**Blocked by:** 04: P2P Tree Channel Replication over Kuilt Room

**Status:** ready-for-agent

- [ ] `kuilt-ext-identity` implements two-tier key hierarchy using `cryptography-kotlin`: Ed25519 User Master Identity and local Ed25519 signing / X25519 encryption Device Keys.
- [ ] User Master Identity issues a signed `DeviceCertificate` delegating authoring and replication authority to the device public key.
- [ ] Generated document commits and tree operations are signed with the active device key accompanied by the device certificate.
- [ ] Peers verify device signatures against the root user identity using the certificate chain.
- [ ] End-to-end tests verify key creation, delegation certificate issuance, and cryptographic verification of signed mutations.
