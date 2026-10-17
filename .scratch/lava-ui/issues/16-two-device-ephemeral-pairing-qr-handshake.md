# 16: Two-Device Ephemeral Pairing QR Handshake and Device Delegation

**What to build:** An intuitive two-device pairing screen featuring an ephemeral Pairing QR code with an animated countdown ring and Short Authentication Code (SAS) fallback, camera scanner viewfinder, and one-click Device Certificate delegation without exposing the User Master Identity private key.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** ready-for-agent

- [ ] Enrolling device opens an ephemeral rendezvous listener and displays a compact Pairing QR with a 180-second circular countdown timer.
- [ ] Monospace 8-character Short Authentication Code (SAS) displays as a human-verifiable fallback for camera-less device pairing.
- [ ] Authorizing device scans the QR code or verifies the SAS code, confirms device fingerprint, and assigns a friendly device name.
- [ ] Authorizing device signs a Device Certificate and transmits pairwise encrypted key boxes without exposing master private keys.
- [ ] Device management settings display enrolled devices with one-click revocation actions.
