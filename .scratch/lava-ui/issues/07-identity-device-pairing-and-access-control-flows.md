# Cryptographic Identity, Device Pairing, and Access Control Workflows

Type: grilling
Status: resolved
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

---

## Answer

### 1. Decision Summary

To maximize collective security utility, eliminate cognitive strain during cryptographic ceremonies, and ensure uninterrupted collaborative productivity across decentralized peers, Lava establishes an **Intuitive, Zero-Trust Cryptographic Identity, Device Pairing, and Access Control Interaction Architecture**:

1. **Two-Device Ephemeral Pairing QR Handshake (`DevicePairingScreen`)**:
   - **Introducing a New Device**: Generates an isolated ephemeral keypair, activates a transient Kuilt rendezvous listener on the local subnet (mDNS/LAN), and renders a compact Base64URL `Pairing QR` with a real-time circular countdown timer (180s expiry), animated liveness sweep, and an 8-character Short Authentication Code (`SAS Code`) fallback for camera-less environments.
   - **Enrolling from an Authorized Device**: Delivers a full-screen camera scanner overlay with auto-framing visual reticles, torch toggle, and manual code entry tabs. Validates the incoming device fingerprint, prompts for a memorable device name, and completes enrollment with a single-click "Authorize Device" action that signs a `DeviceCertificate` delegating access without ever exposing the `User Master Identity` private key.
   - **Resilient Error Recovery & Lifecycle Management**: Features automated countdown expiration handling with instant regeneration, graceful network timeout recovery, and a centralized `Enrolled Devices` panel enabling single-click device revocation that rotates root keys and broadcasts revocation statements across the network.

2. **Decentralized Peer Keyring & Contact Verification (`PeerKeyringScreen`)**:
   - **Cryptographic Contact Management**: Provides an organized contact directory displaying trusted collaborator identities, customized local contact aliases, visual identicon block hashes, and formatted 16-character public key fingerprints (`XXXX-XXXX-XXXX-XXXX`).
   - **Peer Contact Ingestion**: Supports direct camera scanning of contact QR codes (`lava:user?id=<b64>&name=<alias>&hint=<rendezvous>`), one-click clipboard ingestion of shareable URIs, and explicit trust indicators differentiating "In-Person Verified" peers from "Link Imported" contacts.

3. **Root Access Policy & Jargon-Free Sharing Dialog (`ShareRootDialog`)**:
   - **Root-Scoped Access Boundary**: Embeds access control directly in the Root context menu and header bar, listing active collaborators with assigned roles: `Owner` (full administration and policy mutation), `Editor` (read/write signed CRDT mutations), and `Viewer` (read-only decryption with write rejection).
   - **Transparent Key Epoch Rotation & Forward Secrecy**: Revoking an ex-member triggers a clear, reassuring confirmation explaining forward secrecy in plain language: "Revoking [User] will generate fresh security keys for this Shared Root. They will immediately lose access to all future edits and additions, while historical edits already synced will remain on their device." The system asynchronously ratchets the `Key Epoch`, re-encapsulates `Encrypted Key Boxes` for remaining authorized members, and updates the `Root Access Policy` CRDT without UI stalls.

4. **Live Kuilt Sync Room Diagnostics Drawer (`NetworkDiagnosticsDrawer`)**:
   - **Real-Time Mesh Transparency**: An accessible slide-out inspector displaying active `Sync Room` topology, peer connection transport types (Direct P2P via mDNS/LAN vs Relay Fallback), round-trip ping latencies (RTT in ms with color-coded health indicators), active peer counts, and per-channel replication metrics.
   - **Proactive Self-Healing Controls**: Equips power users and team leads with non-destructive diagnostics: "Force Anti-Entropy Resync" to trigger immediate Merkle tree reconciliation and "Rebuild Derived Projections" to reconstruct SQLite indices from authoritative CRDT snapshots.

5. **Slack Circuit Architecture & Domain Integration**:
   - Clean unidirectional separation where Circuit presenters (`DevicePairingPresenter`, `PeerKeyringPresenter`, `ShareRootPresenter`, `NetworkDiagnosticsPresenter`) bind to specialized domain repositories in `core` (`IdentityRepository`, `AccessRepository`, `NetworkRepository`), decoupling the Compose UI thread from cryptographic signing, encryption operations, and socket transport management.

---

### 2. Multi-Device Pairing Handshake UX

#### 2.1 The Two-Device Enrollment Lifecycle

To optimize end-user time and eliminate enrollment failure modes, device pairing divides into two complementary, highly focused screens: introducing a new device (host) and authorizing from an existing device (scanner).

```
┌────────────────────────────────────────────────────────────────────────┐
│                        New Device (Host View)                          │
│                                                                        │
│   1. Generates ephemeral keypair & starts local rendezvous listener    │
│   2. Displays Pairing QR (Base64URL) with 180s countdown timer         │
│   3. Displays Short Authentication Code (SAS): "7K9P-4M2X"             │
│   4. Status: [●] Waiting for scan on local network...                  │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │ Camera Scan or Manual SAS Entry
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                    Authorized Device (Scanner View)                    │
│                                                                        │
│   1. Scans Pairing QR via camera viewfinder or enters SAS code         │
│   2. Connects to rendezvous listener over encrypted Kuilt channel      │
│   3. Displays Verification Prompt:                                     │
│      - Device: "Work MacBook Pro"                                      │
│      - Fingerprint: "8F4A ... C92E" (SAS: "7K9P-4M2X" Matches [✓])     │
│   4. User clicks [Authorize Device]                                    │
│   5. Signs DeviceCertificate using User Master Identity                │
│   6. Encapsulates active Root Content Keys into Encrypted Key Boxes    │
│   7. Transmits credentials; Host displays "Device Paired [✓]"          │
└────────────────────────────────────────────────────────────────────────┘
```

#### 2.2 Host Screen: Introducing a New Device (`DevicePairingHostScreen`)

When a user installs Lava on a secondary device (laptop, phone, or tablet) and selects "Pair with Existing Device", the application opens the `DevicePairingHostScreen`:

1. **Rendezvous Initialization & Ephemeral Key Generation**:
   - The device generates an ephemeral X25519 key exchange pair and Ed25519 authentication key.
   - It registers a temporary Kuilt rendezvous listener on LAN/mDNS broadcasting an ephemeral discovery token.
2. **Pairing QR Display Component**:
   - A high-contrast, centered QR code formatted with low module density (Version 3–4, Error Correction Level M) containing the pairing URI:
     ```
     lava:pair?k=<b64-ephemeral-key>&r=<b64-rendezvous-addr>&t=<timestamp>&sas=<b64-sas-hash>
     ```
   - Wrapped in a dedicated card with generous padding (quiet zone) conforming to `LavaTheme.colors.surfaceCard`.
3. **Circular Countdown Expiration Timer**:
   - Surrounding the QR code or positioned directly beneath is a circular progress ring and countdown timer initialized to 180 seconds (3 minutes).
   - As time elapses, the indicator transitions from subtle accent color (`LavaTheme.colors.accent`) to warning amber at 30 seconds, providing clear urgency without anxiety.
   - When the timer reaches 0, the QR code blurs slightly with an overlay: "Pairing code expired for your security" with a prominent [Generate New Code] action.
4. **Short Authentication Code (SAS Code) Fallback**:
   - Directly beneath the QR card, an 8-character, grouped alphanumeric code is displayed in high-legibility monospace typography:
     ```
     SAS Code: 7K9P - 4M2X
     ```
   - Derived deterministically via BLAKE3 from the ephemeral public keys, allowing users whose secondary device lacks a functional camera to complete enrollment by typing the code manually.
5. **Real-Time Handshake Status Stepper**:
   - An animated, 4-state horizontal status indicator at the bottom:
     - `1. Waiting for scan`: Animated radar pulse icon.
     - `2. Connecting`: Peer discovered, establishing encrypted channel.
     - `3. Awaiting authorization`: Existing device confirming fingerprint.
     - `4. Transferring root keys`: Secure transmission in progress.
     - `5. Complete`: Smooth animated checkmark transitioning into the Workbench Shell.

#### 2.3 Scanner Screen: Enrolling from an Authorized Device (`DevicePairingClientScreen`)

On an already authorized device, the user navigates to `Settings > Devices > Add Device`:

1. **Multiplatform Camera Viewfinder**:
   - Opens a responsive Compose camera preview with a centered square targeting reticle and darkened outer mask.
   - Renders animated corner markers and a continuous vertical scan line to confirm live optical analysis.
   - Top-right controls include a torch/flashlight toggle for low-light environments and a camera switch toggle on mobile devices.
2. **Manual SAS Entry Tab**:
   - A segmented top tab switcher: `[Camera Scanner] | [Manual Code Entry]`.
   - The manual tab provides a formatted text input field auto-advancing across two 4-character blocks (`____ - ____`), validating input against the rendezvous network hints.
3. **Cryptographic Fingerprint Verification Prompt**:
   - Upon optical recognition or manual code submission, the viewfinder smoothly transitions into an authorization sheet:
     - **Device Type & Name Input**: Displays detected OS/device family with an editable text field pre-filled with the device's advertised hostname (e.g., "Alice's iPad Air").
     - **Verification Fingerprint**: Renders the new device's ephemeral public key fingerprint formatted into four 4-character hex chunks alongside the SAS code:
       ```
       Device Fingerprint: 4E91 - A38C - F012 - BC77
       Confirmation Code:  7K9P - 4M2X
       ```
     - A clear prompt: "Verify that this code matches the screen of your new device."
4. **Single-Click Authorization & Key Delegation**:
   - Clicking `[Authorize Device]` initiates cryptographic delegation:
     - Signs a `DeviceCertificate(userMasterPubKey, devicePubKey, deviceEncPubKey, deviceName, issuedAt, expiresAt, signature)` using the `User Master Identity` or active authorized device key.
     - Encapsulates the active `Root Content Key` for all local Roots into `Encrypted Key Boxes` addressed to the new device's encryption public key.
     - Transmits the signed certificate and encrypted keys over the established rendezvous channel.
   - The user receives immediate success confirmation: "Device successfully authorized and enrolled."

#### 2.4 Device Lifecycle Management & Revocation UX

In `Settings > Devices`, users maintain full visibility and control over their authorized hardware:

1. **Enrolled Devices List**:
   - Renders a table of active devices showing hardware platform icon (macOS, Windows, Linux, iOS, Android), device name, enrollment date, last active synchronization timestamp, and current connection status (Online [●] / Offline [○]).
   - Distinguishes "Current Device" with an accent badge.
2. **Single-Click Device Revocation**:
   - Each enrolled device entry features a secondary `[Revoke]` button.
   - Clicking `[Revoke]` triggers a high-visibility modal explaining the exact outcome:
     - "Revoking **Work Laptop** will permanently bar this device from syncing future changes to your Roots."
     - Explains key rotation: "New security keys will be generated and distributed to your remaining devices automatically."
   - Confirming revocation immediately broadcasts a signed `DeviceRevocation` statement over all active `Sync Room` channels and ratchets the `Key Epoch` on all local Roots.

---

### 3. Peer Keyring & Contact Verification

#### 3.1 Peer Keyring Screen (`PeerKeyringScreen`)

To foster trusted peer-to-peer collaboration without centralized directories, the `PeerKeyringScreen` provides an organized management hub in the primary sidebar or settings:

1. **Contact List Anatomy**:
   - **Visual Avatar & Identicon**: Circular avatar displaying either a user-selected profile image or a deterministic geometric identicon derived from the peer's `UserMasterPubKey`.
   - **Primary Display Alias**: The peer's self-asserted name accompanied by an editable local alias (e.g., "Dr. Elena Rostova (Research Collaborator)").
   - **Public Key Fingerprint**: Formatted 16-character hex string representing the BLAKE3 digest of their `UserMasterPubKey`:
     ```
     ID: B92A - 41DF - 8801 - E4C2
     ```
   - **Trust Status Badge**:
     - `Verified in Person [✓]`: Green badge indicating mutual camera QR scan.
     - `Imported via Link [?]`: Subtle neutral badge indicating URI import without direct out-of-band verification.
   - **Shared Roots Count**: Displays the number of shared Roots in common (e.g., "3 Shared Roots").
2. **Contact Detail Drawer**:
   - Clicking any contact opens an inspector panel displaying full cryptographic metadata:
     - Complete Base64URL `UserMasterPubKey`.
     - Direct "Copy Public ID" action.
     - Direct "Edit Local Alias" action.
     - List of mutual Shared Roots with current role badges (`Editor`, `Viewer`).
     - Network rendezvous hints and peer latency telemetry.

#### 3.2 Contact Card Sharing & Ingestion Flows

```
┌────────────────────────────────────────────────────────────────────────┐
│                        My Contact Card Modal                           │
│                                                                        │
│   [ Avatar ]  Dr. Elena Rostova                                        │
│   Public ID:  B92A-41DF-8801-E4C2                                      │
│                                                                        │
│   ┌──────────────────────────────────────────────┐                     │
│   │                                              │                     │
│   │              Contact QR Code                 │                     │
│   │         (lava:user?id=...&name=...)          │                     │
│   │                                              │                     │
│   └──────────────────────────────────────────────┘                     │
│                                                                        │
│   Share Link: lava:user?id=B92A41DF...&name=Elena                      │
│   [ Copy Link ]        [ Export Card ]        [ Close ]                │
└────────────────────────────────────────────────────────────────────────┘
```

1. **Sharing Personal Contact Cards**:
   - Selecting "Share My Contact" in the header opens a compact modal displaying the user's permanent `Contact Card`:
     - Personal QR code encoding the stage-1 URI:
       ```
       lava:user?id=<b64-user-master-pubkey>&name=<alias>&hint=<rendezvous-addr>
       ```
     - One-click `[Copy Invite Link]` button generating a shareable URI suitable for messaging apps.
2. **Importing Collaborator Contacts**:
   - Selecting "Add Contact" presents a dialog with two intake paths:
     - **Scan Contact QR**: Activates camera to scan a collaborator's displayed card in person, automatically marking the contact as `Verified in Person`.
     - **Paste Invite Link**: An input field accepting `lava:user?...` URIs. Parses the cryptographic key and pre-fills the alias with an option for the user to customize their local contact alias before saving.
   - **Duplicate & Conflict Handling**: If an imported link shares an ID with an existing contact, the UI highlights: "Contact already in Peer Keyring. Updated rendezvous hints." If the alias differs, it prompts: "Update alias to [New Name]?"

---

### 4. Root Access Policy & Sharing Dialog

#### 4.1 Root Sharing Modal (`ShareRootDialog`)

Sharing boundaries in Lava are strictly scoped to the `Root` level. Clicking "Share Root" in the Workbench Header or Root context menu opens the `ShareRootDialog`:

```
┌────────────────────────────────────────────────────────────────────────┐
│                 Share Root: "Distributed Systems Lab"                  │
│                                                                        │
│   Access Boundary: All folders and documents in this Root are shared.  │
│                                                                        │
│   Add Collaborators:                                                   │
│   [ Search Peer Keyring or paste contact link... ] [ Add ]             │
│                                                                        │
│   Current Members (4):                                                 │
│   ┌──────────────────────────────────────────────────────────────────┐ │
│   │ [Avatar] You (MacBook Pro)          Owner            (Active)    │ │
│   │ [Avatar] Dr. Elena Rostova          Editor [▼]       [Revoke]    │ │
│   │ [Avatar] Marcus Vance               Editor [▼]       [Revoke]    │ │
│   │ [Avatar] Library Auditor            Viewer [▼]       [Revoke]    │ │
│   └──────────────────────────────────────────────────────────────────┘ │
│                                                                        │
│   Encrypted Share Link:                                                │
│   lava:invite?root=r_8f91a&epoch=3&key=...                             │
│   [ Copy Encrypted Invite ]                           [ Done ]         │
└────────────────────────────────────────────────────────────────────────┘
```

1. **Member List & Role Selectors**:
   - Displays all members authorized by the `Root Access Policy`:
     - Avatar, display alias, and truncated public key fingerprint.
     - Role dropdown selector with clear, descriptive options:
       - **Owner**: Full administrative control, can modify policy, invite/revoke peers, and rotate encryption keys.
       - **Editor**: Can read, write, and sign collaborative edits across all documents and tree structures in this Root.
       - **Viewer**: Read-only access. Possesses decryption keys to read and sync documents, but edits are cryptographically rejected by honest peers.
2. **Adding Members from Peer Keyring**:
   - An autocomplete search bar querying local contacts from `PeerKeyringScreen` by alias or public key fingerprint.
   - Selecting a contact instantly prepares their `Encrypted Key Box` using their public key and sets default role to `Editor`.
3. **Encrypted Share Links**:
   - Renders an ephemeral or multi-use encrypted invite link:
     ```
     lava:invite?root=<rootId>&epoch=<keyEpoch>&key=<b64-encrypted-key-box>&policy=<sig>
     ```
   - Includes a one-click `[Copy Encrypted Invite]` button with a copy confirmation tooltip.

#### 4.2 Collaborator Revocation & Jargon-Free Forward Secrecy UX

Revoking access must guarantee forward secrecy while keeping users fully confident in system behavior:

```
┌────────────────────────────────────────────────────────────────────────┐
│                      Revoke Collaborator Access                        │
│                                                                        │
│   Are you sure you want to remove Marcus Vance from this Root?         │
│                                                                        │
│   What happens next:                                                   │
│   ● Marcus will immediately lose access to all future edits and        │
│     new documents created in this Root.                                │
│   ● Security encryption keys will be rotated automatically for all     │
│     remaining members.                                                 │
│   ● Historical document revisions already synchronized to Marcus's    │
│     device cannot be erased, but no new changes will sync.             │
│                                                                        │
│   [ Cancel ]                                  [ Revoke & Rotate Keys ] │
└────────────────────────────────────────────────────────────────────────┘
```

1. **Jargon-Free Revocation Explanation**:
   - Eliminates cryptographic terms ("ratcheting", "re-encryption", "epoch advance", "forward secrecy").
   - Clearly states what the revoked user loses (all future edits and documents) and transparently acknowledges what cannot be physically revoked (past content already cached on their hardware).
2. **Automated Key Epoch Rotation Progress Indicator**:
   - Upon clicking `[Revoke & Rotate Keys]`, the dialog displays an inline, non-blocking progress status:
     - `1. Rotating Root encryption keys...` (generates new symmetric key for `KeyEpoch + 1`).
     - `2. Updating Root Access Policy...` (removes revoked `UserMasterPubKey` from CRDT policy).
     - `3. Encapsulating keys for remaining 3 members...` (computes fresh pairwise X25519 `Encrypted Key Boxes`).
     - `4. Broadcasting updated policy...` (publishes over `"lava:root:<rootId>:meta"` channel).
   - Completes in under 200ms on modern devices, smoothly transitioning back to the member list with an ephemeral confirmation toast: "Access revoked. Security keys updated."

---

### 5. Network & Synchronization Diagnostics Drawer

To provide full trust transparency into decentralized communication without cluttering daily editing flow, Lava provides a dedicated slide-out inspector accessible via the Status Bar sync icon or `View > Network Diagnostics`:

```
┌────────────────────────────────────────────────────────────────────────┐
│                   Network & Sync Diagnostics                           │
│                                                                        │
│   Active Sync Room: lava:cluster:personal-work                         │
│   Topology: Direct P2P Mesh (3 Peers)                                  │
│                                                                        │
│   Connected Peers:                                                     │
│   ┌──────────────────────────────────────────────────────────────────┐ │
│   │ [●] Work MacBook Pro (Direct LAN)      RTT: 4ms   Loss: 0.0%     │ │
│   │ [●] Pixel 9 Pro      (Direct Wi-Fi)    RTT: 18ms  Loss: 0.1%     │ │
│   │ [●] Elena Rostova    (Relay Fallback)  RTT: 62ms  Loss: 0.8%     │ │
│   └──────────────────────────────────────────────────────────────────┘ │
│                                                                        │
│   Channel Sync Telemetry:                                              │
│   ● Root Tree Channel:        Synced (Merkle Root: a3f1...89c0)        │
│   ● Active Document Channel:  In Sync (0 pending local ops)            │
│   ● Presence Channel:         Streaming (60 fps, 16ms window)          │
│   ● Projection Watermark:     Lamport Ts: 10,482 (0ms lag)             │
│                                                                        │
│   Self-Healing & Maintenance:                                          │
│   [ Force Anti-Entropy Resync ]        [ Rebuild Derived Projections ] │
└────────────────────────────────────────────────────────────────────────┘
```

#### 5.1 Real-Time Topology & Peer Telemetry
1. **Peer Connection Cards**:
   - Displays each connected peer device with PeerId, advertised device name, and connection medium:
     - `Direct LAN / mDNS`: Highlighted with a green direct-link icon indicating high-throughput, low-latency local communication.
     - `Relay Fallback`: Highlighted with an amber route icon indicating NAT-traversal relay assistance.
   - **Performance Metrics**: Round-trip time (RTT in milliseconds) updated every 2 seconds via Kuilt room heartbeats, paired with measured packet loss percentages.
2. **Channel Replication Telemetry**:
   - **Tree Content Channel** (`"lava:root:<rootId>:tree"`): Displays synchronization state, Merkle root hash alignment, and pending tree delta count.
   - **Document Content Channel** (`"lava:doc:<docId>:content"`): Displays number of replicated sequence operations, uncommitted local keystroke buffer, and remote delta ingest rate.
   - **Presence Channel** (`"lava:doc:<docId>:presence"`): Shows frame rate of incoming cursor/selection packets and active collaborator presence count.
   - **Projection Pipeline Watermarks**: Shows current projected Lamport timestamp and SQLite write-queue depth.

#### 5.2 Self-Healing Controls & Troubleshooting
1. **Force Anti-Entropy Resync**:
   - A manual override button triggering an immediate Kuilt `Quilter` Merkle tree exchange across all connected peers, resolving any subtle sync desynchronizations caused by packet drops.
2. **Rebuild Derived Projections**:
   - A maintenance utility button that drops and reconstructs secondary SQLite tables (`tree_nodes`, `documents`, `fts_documents`, `ld_quads`) directly from authoritative CRDT snapshots stored in `kuilt-store` (`DurableStore`), ensuring 100% self-healing resilience against local database corruption.
3. **Export Diagnostic Report**:
   - Copies an anonymized JSON summary of room topologies, latencies, and projection watermarks for peer-to-peer troubleshooting.

---

### 6. Slack Circuit Architecture & State Models

All identity, pairing, and access control screens adhere strictly to the Slack Circuit unidirectional data flow (UDF) contracts established in ADR 0008.

#### 6.1 Screen & State Definitions

```kotlin
// --- Device Pairing ---
@Parcelize
data object DevicePairingHostScreen : Screen

@Parcelize
data object DevicePairingClientScreen : Screen

data class DevicePairingHostUiState(
    val pairingUri: String,
    val sasCode: String,
    val remainingSeconds: Int,
    val status: PairingStatus,
    val isExpired: Boolean,
    val eventSink: (DevicePairingHostUiEvent) -> Unit
) : CircuitUiState

sealed interface DevicePairingHostUiEvent : CircuitUiEvent {
    data object RegenerateCode : DevicePairingHostUiEvent
    data object CancelPairing : DevicePairingHostUiEvent
}

data class DevicePairingClientUiState(
    val detectedDevice: DiscoveredDevice?,
    val isScanning: Boolean,
    val isTorchOn: Boolean,
    val sasCodeInput: String,
    val deviceNameInput: String,
    val verificationPrompt: VerificationPrompt?,
    val eventSink: (DevicePairingClientUiEvent) -> Unit
) : CircuitUiState

sealed interface DevicePairingClientUiEvent : CircuitUiEvent {
    data class QrCodeScanned(val rawPayload: String) : DevicePairingClientUiEvent
    data class SasCodeChanged(val code: String) : DevicePairingClientUiEvent
    data class DeviceNameChanged(val name: String) : DevicePairingClientUiEvent
    data object ToggleTorch : DevicePairingClientUiEvent
    data object ConfirmAuthorization : DevicePairingClientUiEvent
    data object DismissPrompt : DevicePairingClientUiEvent
}

// --- Peer Keyring ---
@Parcelize
data object PeerKeyringScreen : Screen

data class PeerKeyringUiState(
    val contacts: ImmutableList<KeyringContactItem>,
    val searchQuery: String,
    val selectedContact: KeyringContactItem?,
    val myContactCard: MyContactCardData?,
    val eventSink: (PeerKeyringUiEvent) -> Unit
) : CircuitUiState

sealed interface PeerKeyringUiEvent : CircuitUiEvent {
    data class SearchQueryChanged(val query: String) : PeerKeyringUiEvent
    data class SelectContact(val contactId: String) : PeerKeyringUiEvent
    data class UpdateContactAlias(val contactId: String, val newAlias: String) : PeerKeyringUiEvent
    data class ImportContactUri(val uri: String) : PeerKeyringUiEvent
    data object ShowMyContactCard : PeerKeyringUiEvent
    data object DismissDetails : PeerKeyringUiEvent
}

// --- Root Sharing & Access Policy ---
@Parcelize
data class ShareRootScreen(val rootId: String) : Screen

data class ShareRootUiState(
    val rootId: String,
    val rootName: String,
    val members: ImmutableList<RootMemberItem>,
    val searchCandidates: ImmutableList<KeyringContactItem>,
    val pendingRevocation: RootMemberItem?,
    val isRotatingKeys: Boolean,
    val shareLink: String,
    val eventSink: (ShareRootUiEvent) -> Unit
) : CircuitUiState

sealed interface ShareRootUiEvent : CircuitUiEvent {
    data class AddMember(val userMasterPubKey: String, val role: MemberRole) : ShareRootUiEvent
    data class ChangeRole(val userMasterPubKey: String, val newRole: MemberRole) : ShareRootUiEvent
    data class RequestRevocation(val member: RootMemberItem) : ShareRootUiEvent
    data object ConfirmRevocation : ShareRootUiEvent
    data object CancelRevocation : ShareRootUiEvent
    data object CopyShareLink : ShareRootUiEvent
    data object DismissDialog : ShareRootUiEvent
}

// --- Network Diagnostics ---
@Parcelize
data object NetworkDiagnosticsScreen : Screen

data class NetworkDiagnosticsUiState(
    val activeRoomId: String,
    val peers: ImmutableList<PeerConnectionItem>,
    val channelTelemetry: ChannelTelemetryData,
    val isResyncing: Boolean,
    val isRebuildingIndices: Boolean,
    val eventSink: (NetworkDiagnosticsUiEvent) -> Unit
) : CircuitUiState

sealed interface NetworkDiagnosticsUiEvent : CircuitUiEvent {
    data object TriggerAntiEntropyResync : NetworkDiagnosticsUiEvent
    data object TriggerProjectionRebuild : NetworkDiagnosticsUiEvent
    data object CopyDiagnosticReport : NetworkDiagnosticsUiEvent
    data object CloseDrawer : NetworkDiagnosticsUiEvent
}
```

#### 6.2 Domain Repository Integration in `core`

Presenters never touch raw crypto keys or network channels directly:
- **`IdentityRepository`**: Encapsulates `kuilt-ext-identity`, local device key generation, `DeviceCertificate` signing, ephemeral rendezvous listeners, and `PeerKeyring` storage in the `DurableStore`.
- **`AccessRepository`**: Encapsulates `kuilt-ext-access`, managing `RootAccessPolicy` CRDT mutations, `Encrypted Key Box` wrapping/unwrapping via X25519, and `Key Epoch` ratcheting upon collaborator revocation.
- **`NetworkRepository`**: Interfaces with Kuilt `Room` actors, tracking active peer topologies, latency round-trip measurements, channel telemetry flows, and anti-entropy triggers.

---

### 7. Design System & Theme Integration

All security dialogs, pairing overlays, and diagnostics panels leverage `LavaTheme` and JetBrains Jewel components:

1. **Pairing QR Card Styling**:
   - Rendered using Compose canvas with crisp vector modules on pure white backgrounds (`#FFFFFF`) even in dark mode, guaranteeing maximum contrast ratio ($\ge 7:1$) for fast camera capture.
   - Rounded card corners (`12.dp`) with subtle drop shadow and clear quiet zones ($\ge 16.dp$).
2. **Circular Expiration Timer Component**:
   - Smooth animated stroke with non-linear easing; uses `LavaTheme.colors.accent` transitioning to `LavaTheme.colors.warning` below 30 seconds.
   - Monospace typography for remaining seconds (`mm:ss`) to prevent layout shift during countdown ticks.
3. **Role Badges & Dropdown Selectors**:
   - `Owner`: Purple accent badge (`LavaTheme.colors.badgePurple`).
   - `Editor`: Primary blue accent badge (`LavaTheme.colors.badgeBlue`).
   - `Viewer`: Neutral slate badge (`LavaTheme.colors.badgeNeutral`).
4. **Network Health Indicators**:
   - Direct P2P: Green indicator dot (`#2ECC71`) with latency tag.
   - Relay: Amber indicator dot (`#F39C12`) with warning tooltip.
   - High Latency (>150ms): Red accent outline alerting user to degraded collaborative responsiveness.
