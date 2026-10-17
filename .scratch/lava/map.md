# Active Effort Map

## Decisions so far

- [Concurrent Tree Conflict Resolution and Projection Watermarks](issues/05-concurrent-tree-conflict-resolution-and-projection-watermarks.md): Implemented projection watermarks for idempotent SQLite writes and verified that MovableTree CRDT resolves concurrent cross-moves cycle-safely and LWWMap resolves concurrent renames deterministically — all 34 core JVM tests pass.
- [Asynchronous Debounced FTS5 Search Projection](issues/07-asynchronous-debounced-fts5-search-projection.md): Implemented FTS5 full-text search with 300ms trailing-edge debouncing, ranked results with highlighted snippets, and batched SQLite transactions — all 58 JVM tests pass.
- [Single-Peer Undo/Redo and Keystroke Burst Coalescing](issues/08-single-peer-undo-redo-and-keystroke-burst-coalescing.md): Implemented UndoManager with bounded stack (200 groups), keystroke coalescing (750ms window, caret jumps, edit type changes), and forward-moving inverse CRDT operations — all 56 core JVM tests pass.
- [Two-Tier Cryptographic Identity and Device Delegation](issues/09-two-tier-cryptographic-identity-and-device-delegation.md): Implemented Ed25519 User Master Identity, Ed25519/X25519 Device Keys, signed DeviceCertificates, and certificate-chain signature verification — all 10 JVM tests pass.
- [Replicated Root Access Policy CRDT and Key Encapsulation](issues/12-replicated-root-access-policy-crdt-and-key-encapsulation.md): Implemented RootAccessPolicy CRDT with LWWMap-based member role resolution, pairwise X25519 ECDH key encapsulation with ChaCha20-Poly1305 AEAD for EncryptedKeyBox distribution, and deterministic multi-peer merge semantics — all 13 JVM tests pass.
- [Interactive Ephemeral QR Pairing Handshake](issues/10-interactive-ephemeral-qr-pairing-handshake.md): Implemented ephemeral low-density QR pairing, two-stage X25519 ECDH key exchange, Short Authentication Code (SAC) verification, and AES-256-GCM Root Content Key distribution — all 20 JVM tests pass.
