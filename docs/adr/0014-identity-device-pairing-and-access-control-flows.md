# Cryptographic Identity, Device Pairing, and Access Control Workflows

Lava establishes a two-device ephemeral Pairing QR handshake with real-time countdown timers and Short Authentication Code (SAS) verification, a decentralized Peer Keyring contact manager with visual identicon hashes and formatted public key fingerprints, a Root-scoped sharing dialog with clear role assignment and transparent Key Epoch rotation explaining forward secrecy without cryptographic jargon, and a live Kuilt Sync Room diagnostics drawer for real-time peer topology inspection and self-healing resynchronization.

## Status

Accepted

## Context

Decentralized, local-first collaboration introduces significant security and user experience challenges. In the absence of central identity providers and account login portals, users and teams face critical usability pitfalls and security risks:
1. **Pairing Friction & Key Exposure**: Manual key copying or complex terminal commands intimidate non-technical users and risk leaking User Master Identity private keys across untrusted hardware.
2. **Identity Ambiguity & Man-in-the-Middle Vulnerabilities**: Connecting with collaborators without verified public key fingerprints creates impersonation vulnerabilities and distrust across distributed networks.
3. **Sharing Misconfiguration & Cryptographic Jargon**: Complex cryptographic concepts like forward secrecy, pairwise key encapsulation, and key ratcheting confuse users, leading to accidental permission leaks or unwarranted fear of historical data loss.
4. **Opaque Network Topology & Diagnostic Blindspots**: When peer-to-peer sync experiences latency or transport falls back to relays, users have no visibility into root causes, creating frustration and perceived instability.

## Decisions

1. **Two-Device Ephemeral Pairing QR Handshake (`DevicePairingScreen`)**:
   - **Ephemeral Host Rendezvous**: When enrolling a secondary device, the new device generates an isolated ephemeral keypair, opens a temporary Kuilt rendezvous listener on the local subnet (mDNS/LAN), and renders a compact Base64URL `Pairing QR` (`lava:pair?k=...&r=...&t=...`).
   - **Circular Countdown & Copyable Pairing URI (Step 1)**: Renders a 180-second countdown ring with color-coded urgency alongside a copyable `lava:pair?...` URI for camera-less pairing. *(Updated: the pre-handshake SAS fallback tab was removed because the 8-character SAS alone cannot initiate rendezvous; see ADR-0017.)*
   - **Post-Handshake SAS Verification & Single-Click Delegation (Step 2)**: The existing device scans the QR code via a Compose camera viewfinder or pastes the `lava:pair?...` URI from the clipboard. Once the ECDH handshake completes (`WaitingForConfirmation`), both devices transition to a dedicated verification step displaying the ECDH-derived Short Authentication Code for out-of-band visual comparison. The authorizing device collects no manual SAS input and exposes **Authorize & Endorse Device** (endorsing the device without ever exposing private keys) and **Codes Don't Match**.
   - **Enrolled Devices & Revocation**: In `Settings > Devices`, users view enrolled devices and can execute single-click revocation, broadcasting signed revocation statements over active Sync Rooms and ratcheting Root Content Keys.

2. **Decentralized Peer Keyring & Contact Verification (`PeerKeyringScreen`)**:
   - **Contact Directory**: Displays verified collaborators with avatars, custom local aliases, and formatted 16-character hexadecimal fingerprints (`XXXX-XXXX-XXXX-XXXX`) derived from `UserMasterPubKey`.
   - **Contact Cards & Ingestion**: Enables users to share their `Contact Card` via QR code or invite URI (`lava:user?id=...&name=...`), scan collaborator cards in person (badged as "Verified in Person"), or paste links from external communication channels.

3. **Root Access Policy & Sharing Dialog (`ShareRootDialog`)**:
   - **Root-Level Security Boundary**: Sharing is strictly scoped to the `Root`. The dialog manages members and assigns roles: `Owner` (full administration and key rotation), `Editor` (read/write signed CRDT mutations), and `Viewer` (read-only with mutation rejection).
   - **Transparent Forward Secrecy & Revocation**: Revoking a member triggers a jargon-free explanation: "Revoking [User] will generate fresh security keys for this Shared Root. They will immediately lose access to all future edits and additions, while historical edits already synced will remain on their device." The system ratchets the `Key Epoch`, re-encapsulates `Encrypted Key Boxes` for remaining members, and updates the `Root Access Policy` CRDT without UI stalls.

4. **Live Kuilt Sync Room Diagnostics Drawer (`NetworkDiagnosticsDrawer`)**:
   - **Topology & Latency Inspector**: An accessible slide-out panel from the Status Bar sync icon showing connected peers, transport medium (Direct P2P via mDNS/LAN vs Relay Fallback), round-trip ping latencies (RTT in ms), and packet loss rates.
   - **Per-Channel Synchronization Metrics**: Monitors the Tree Content Channel (`lava:root:<rootId>:tree`), Document Content Channels (`lava:doc:<docId>:content`), Presence Channels (`lava:doc:<docId>:presence`), and SQLite projection watermarks.
   - **Non-Destructive Maintenance Actions**: Includes "Force Anti-Entropy Resync" to reconcile Kuilt Merkle trees and "Rebuild Derived Projections" to rebuild SQLite indices from authoritative CRDT snapshots stored in the `Durable Store`.

5. **Slack Circuit Architecture & Domain Integration**:
   - Unidirectional Circuit contracts (`Screen`, `UiState`, `Presenter`, `Ui`) backed by `IdentityRepository`, `AccessRepository`, and `NetworkRepository` in `core`, isolating cryptographic operations and network actors from the Compose main thread.
