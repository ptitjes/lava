# Cryptographic Identity, Device Pairing, and Access Control Workflows

Type: grilling
Status: unclaimed
Blocked by: 01

## Question

What user experience and interactive screens should guide users through multi-device pairing (ephemeral QR handshake), peer keyring contact exchanges, and Root Access Policy management (sharing, role assignment, and key epoch rotation)?

## Context & Objectives

To minimize setup friction, guarantee trust transparency, and empower users with seamless decentralized security:
1. **Multi-Device Pairing Handshake UX**:
   - Specify the two-device pairing flow:
     - Introducing a new device: generating an ephemeral rendezvous listener, rendering a compact Base64URL QR code with real-time countdown timer, rendezvous status indicator, and fallback short authentication code.
     - Enrolling from an existing device: multiplatform camera scanner screen (with manual text code fallback), cryptographic fingerprint verification prompt, device name confirmation, and single-click certificate delegation.
   - Design clear error handling and recovery for expired tokens, network timeouts, or rejected enrollments.
2. **Peer Keyring & Contact Verification**:
   - Establish contact management screens: listing trusted collaborator identities, displaying public key fingerprints, importing contacts via contact QR code / invite URI (`lava:user?...`), and assigning local contact aliases.
3. **Root Access Policy & Sharing Dialog**:
   - Design the workspace sharing modal: adding/removing peers or groups to a Root, assigning roles (Owner, Editor, Viewer), and copying encrypted share links.
   - Provide clear, non-technical feedback during collaborator revocation and key epoch rotation, ensuring users understand forward secrecy without cryptographic jargon.
4. **Network & Synchronization Diagnostics Drawer**:
   - Create a transparent network status view showing active Kuilt Room topology (direct P2P vs relay connection, round-trip latency, peer counts, and background sync replication queue progress).
