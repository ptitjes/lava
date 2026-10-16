# Cryptographic Identity and Device Pairing Protocol

Type: grilling
Status: closed
Blocked by: 

## Question

What cryptographic primitives (public-key hierarchy: user master identity vs per-device signing keys), trust establishment rules, and QR-code exchange payload format should Lava specify for pairing devices and establishing peer-to-peer trust?

## Resolution

Through structured design interrogation, the cryptographic identity architecture, key hierarchy, pairing workflows, and payload schemes are resolved as follows:

1. **Two-Tier Key Hierarchy (Delegated Device Keys)**:
   - **User Master Identity**: A long-lived Ed25519 keypair representing the user's permanent identity across the decentralized network. The private key remains in secure cold storage or hardware enclaves, strictly protected against routine network exposure.
   - **Per-Device Keypairs**: Each physical device generates its own independent Ed25519 signing keypair and X25519 Diffie-Hellman encryption keypair stored in local secure platform keystores (e.g., Keychain, KeyStore).
   - **Delegation Certificates**: The master identity issues signed delegation certificates to authorized devices (`DeviceCertificate(masterPubKey, devicePubKey, deviceEncPubKey, deviceName, issuedAt, expiresAt, signature)`).
   - **Fault & Compromise Isolation**: If a secondary device is lost or compromised, its individual delegation certificate can be revoked without invalidating the user's permanent identity or breaking previously authored document links.

2. **Standard Cryptographic Primitives via `cryptography-kotlin`**:
   - The engine standardizes on the `cryptography-kotlin` (`dev.whyoleg.cryptography`) library for idiomatic, multiplatform access to hardware-accelerated, constant-time cryptographic implementations across Kotlin Multiplatform targets (macOS/iOS CommonCrypto, Linux/JVM OpenSSL, Android Keystore, WebCrypto).
   - **Digital Signatures**: Ed25519 for compact (32-byte public key, 64-byte signature), high-throughput signing of CRDT commits, Kuilt admission messages, and delegation certificates.
   - **Key Agreement & Encryption**: X25519 Diffie-Hellman combined with ChaCha20-Poly1305 (or hardware AES-256-GCM) for end-to-end encrypted device-to-device synchronization and private group channels.
   - **Hashing & Digesting**: BLAKE3 / SHA-256 for content addressing, Merkle tree root digests in `Quilter`, and ephemeral pairing session authentication strings.

3. **Ephemeral Interactive QR Pairing Protocol (Zero-Trust Enrollment)**:
   - Enrollment of a secondary device executes an interactive, ephemeral mutual authentication handshake:
     1. The newly introduced device generates temporary session keys, binds an ephemeral rendezvous listener over local-first transport (mDNS / LAN or Wi-Fi Direct), and displays an ephemeral pairing QR code.
     2. An existing authorized device scans the QR code, securely connects to the rendezvous point over an X25519-encrypted channel, and validates the single-use pairing token.
     3. The existing device presents a confirmation prompt displaying the new device's name and fingerprint to the user.
     4. Upon user confirmation, the existing device issues and signs a `DeviceCertificate` for the new device and transmits the root catalog synchronization keys.
     5. The new device ingests its certificate, joining the user's Kuilt synchronization room without ever possessing the User Master Private Key.

4. **Decentralized User Trust & Peer Keyring**:
   - Trust establishment between distinct users (friends and collaborators) operates peer-to-peer without central identity providers or certificate authorities.
   - Users exchange permanent identity cards (`UserMasterPubKey`, human-readable alias, avatar hash, and rendezvous hints) via direct contact QR code scanning or secure invite links (`lava:user?...`).
   - Each peer maintains a local, append-only `PeerKeyring` storing trusted user identities. Shared document roots (Ticket 05) encrypt workspace root symmetric keys directly to the recipient's verified master identity.

5. **Phased Two-Stage QR Payload Architecture**:
   - **Stage 1 (MVP — Maximum Practical Utility & Low-Density Scan Reliability)**:
     - Implements compact Base64URL-encoded query URIs to minimize QR module density, guaranteeing instantaneous camera focus and recognition even on budget mobile lenses:
       - Device Pairing: `lava:pair?k=<b64-ephemeral-key>&r=<b64-rendezvous-addr>&t=<expiry>`
       - Contact Exchange: `lava:user?id=<b64-user-master-pubkey>&name=<alias>&hint=<rendezvous>`
   - **Stage 2 (Production — Self-Describing Linked Data Credentials)**:
     - Expands the payload envelope into a W3C DID / JSON-LD Verifiable Credential standard format (`did:key:z6M...`), aligning natively with Lava's Linked Data semantic model and enabling rich machine-readable attestations while maintaining backwards compatibility with Stage 1 field decoders.

Domain terminology is codified in `CONTEXT.md` and architectural specifics are documented in `docs/adr/0002-cryptographic-identity-and-pairing.md`.
