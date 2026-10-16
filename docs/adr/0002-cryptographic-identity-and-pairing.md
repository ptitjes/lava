# Cryptographic Identity, Key Hierarchy, and Device Pairing Architecture

Lava establishes a two-tier public-key hierarchy separating a permanent User Master Identity from delegated per-device keys, standardizes on Ed25519 and X25519 primitives using `cryptography-kotlin`, implements an interactive ephemeral QR handshake for zero-trust device enrollment, relies on a decentralized peer keyring for user collaboration, and deploys a phased QR payload architecture transitioning from compact binary URIs to self-describing JSON-LD credentials.

## Status

Accepted

## Context

Lava operates in an offline-first, peer-to-peer environment without centralized identity providers, authentication servers, or hosted directory services. Users manage multiple physical devices (laptops, phones, desktops) and collaborate with other users across local networks (mDNS/LAN) and direct P2P connections. A robust cryptographic architecture must satisfy several strict design constraints:
1. Compromise of a single physical device must not compromise the user's permanent identity or invalidate all historical signed documents.
2. Device enrollment must be intuitive and zero-friction for non-technical users while providing mutual cryptographic authentication.
3. Trust establishment between distinct users must be direct, partition-tolerant, and verifiable offline.
4. Cryptographic primitives must run natively and efficiently across all Kotlin Multiplatform targets (macOS, iOS, Android, JVM, Linux) with constant-time implementations.
5. QR code payloads must render with low module density for instant camera recognition, while retaining a clear evolutionary path toward Linked Data / Verifiable Credential interoperability.

## Decisions

1. **Two-Tier Public-Key Hierarchy (Delegated Device Keys)**:
   - **User Master Identity**: A long-lived Ed25519 keypair representing the user's permanent decentralized identity (`UserMasterPubKey`). The private key is retained exclusively in cold storage, paper backup, or password-protected secure hardware enclave.
   - **Per-Device Keypairs**: Each physical device generates independent Ed25519 signing keys and X25519 encryption keys residing within local OS keystores (Apple Keychain, Android KeyStore, Linux Secret Service).
   - **Delegation Certificates**: Devices author and sign CRDT mutations using their device key, accompanied by a delegation certificate signed by the User Master Identity: `DeviceCertificate(userMasterPubKey, devicePubKey, deviceEncPubKey, deviceName, issuedAt, expiresAt, signature)`.
   - **Revocation Isolation**: If a device is stolen or lost, a signed revocation statement distributed over Kuilt sync rooms invalidates only that device's certificate. The user's master identity and existing document links remain permanently intact.

2. **Standardized Primitives via `cryptography-kotlin`**:
   - Lava adopts `cryptography-kotlin` (`dev.whyoleg.cryptography`) to bridge platform-native, hardware-accelerated cryptographic providers across all Kotlin Multiplatform targets without external C-bindings or runtime vulnerabilities.
   - **Signatures**: Ed25519 for high-speed, constant-time, 64-byte deterministic signatures over CRDT deltas, Kuilt `AdmitMessage` handshakes, and delegation certificates.
   - **Key Agreement & Encryption**: X25519 Diffie-Hellman paired with ChaCha20-Poly1305 (or AES-256-GCM) for end-to-end encrypted transport and symmetric root key distribution.
   - **Hashing**: BLAKE3 and SHA-256 for content-addressed storage identifiers, Merkle anti-entropy tree root digests in `Quilter`, and ephemeral pairing confirmation strings.

3. **Ephemeral Interactive QR Pairing Protocol**:
   - Secondary device enrollment follows an interactive protocol:
     1. The new device generates temporary ephemeral keys, starts a transient Kuilt rendezvous listener on LAN/mDNS, and renders an ephemeral QR code.
     2. An existing authorized device scans the QR code and initiates an encrypted P2P channel to the rendezvous point.
     3. The existing device displays the new device's name and cryptographic fingerprint for user confirmation.
     4. Upon approval, the existing device issues and signs a `DeviceCertificate` delegating access, and securely transmits current workspace root encryption keys.
     5. The new device stores the credentials and begins replicating without ever receiving the User Master Private Key.

4. **Decentralized User Trust & Peer Keyring**:
   - Collaboration between separate users relies on direct public-key exchange without intermediary certificate authorities.
   - Users exchange permanent identity cards (`UserMasterPubKey`, alias, avatar hash, rendezvous hints) via contact QR code or shareable URI (`lava:user?...`).
   - Peers store verified contacts in a local `PeerKeyring`. Shared Roots and Documents (Ticket 05) encrypt root symmetric keys directly to the recipient's verified `UserMasterPubKey`.

5. **Phased Two-Stage QR Payload Architecture**:
   - **Stage 1 (MVP — Immediate High Utility & Scan Performance)**:
     - Encodes lightweight Base64URL-formatted query parameters:
       - Device Pairing: `lava:pair?k=<b64-ephemeral-key>&r=<b64-rendezvous-addr>&t=<expiry>`
       - Contact Exchange: `lava:user?id=<b64-user-master-pubkey>&name=<alias>&hint=<rendezvous>`
     - Keeps QR symbol versions low (Version 3–5) with high error correction, maximizing capture speed and reliability across mobile cameras.
   - **Stage 2 (Production — Self-Describing Linked Data Credentials)**:
     - Upgrades payload envelopes to W3C DID / JSON-LD Verifiable Credentials (`did:key:z6M...`), aligning with Lava's core MD-LD semantic engine and supporting verifiable decentralized claims. Stage 2 decoders retain backward compatibility with Stage 1 URI schemes.
