# 10: Interactive Ephemeral QR Pairing Handshake

**What to build:** Users can enroll a new secondary device (such as a mobile phone) into their personal network by scanning an ephemeral, low-density Pairing QR code displayed on an existing paired device over the local network.

**Blocked by:** 09: Two-Tier Cryptographic Identity and Device Delegation

**Status:** ready-for-agent

- [ ] The enrolling device generates an ephemeral keypair and displays a low-density QR code payload (`lava:pair?k=...&r=...&t=...`).
- [ ] Existing device scans the QR code and establishes a mutually authenticated, X25519 encrypted channel over local network transport.
- [ ] Both devices present visual fingerprint verification confirmation to prevent man-in-the-middle attacks.
- [ ] Upon confirmation, the existing device issues a signed `DeviceCertificate` and securely transfers symmetric Root Content Keys to the new device.
- [ ] End-to-end tests verify the full two-stage pairing protocol and credential exchange between two simulated devices.
