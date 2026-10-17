# Decentralized Access Control, Group Key Encapsulation, and Revocation Architecture

Lava scopes sharing and end-to-end cryptographic encryption boundaries strictly at the Root level, encodes member permissions within a replicated Root Access Policy CRDT, distributes symmetric Root Content Keys via pairwise X25519 key encapsulation boxes, guarantees forward secrecy upon revocation using lazy epoch key ratcheting, and enforces access rights through dual-tier network admission gating and per-mutation cryptographic signature verification.

## Status

Accepted

## Context

Lava operates in an offline-first, peer-to-peer environment without centralized authorization servers or hosted key directories. Users need to share document trees with individuals and groups with varying levels of permissions (Owner, Editor, Viewer). A robust access control and group sharing design must address several fundamental constraints:
1. **Tree CRDT Integrity**: Partial-tree or sub-folder sharing within a single `MovableTree` leaks move-logs and structural metadata, creating complex DAG cycle anomalies and unauthorized information exposure.
2. **Cryptographic Efficiency**: Real-world document collaboration groups typically range from 2 to 50 peers. Heavy group ratcheting protocols like MLS introduce significant state-machine complexity and coordination stalls, whereas direct pairwise key encapsulation offers predictable, low-overhead key management.
3. **Partition Tolerance & Offline Verification**: Peers must be able to verify authoring permissions and validate incoming CRDT deltas while disconnected from any central coordinator.
4. **Mobile Resource Conservation**: Revoking access must prevent evicted collaborators from reading future updates (forward secrecy) without imposing heavy battery and bandwidth penalties from re-encrypting entire historical document and delta logs.

## Decisions

1. **Root-Scoped Sharing & Cryptographic Boundary**:
   - Sharing permissions and symmetric encryption boundaries are established strictly at the `Root` level. All sub-folders and documents within a Root share its security boundary.
   - Individual document sharing outside existing Roots is modeled by creating dedicated, single-document Roots, ensuring clear user mental models and preventing move-log metadata leakage.

2. **Replicated Root Access Policy CRDT**:
   - Access policies are stored as causally consistent state within the root's companion metadata channel (`"lava:root:<rootId>:meta"`).
   - Policies map `UserMasterPubKey` to explicit roles:
     - `Owner`: Full administrative rights, policy mutation, member admission/eviction, and key rotation.
     - `Editor`: Read and write rights, permitted to publish signed CRDT mutations.
     - `Viewer`: Read-only rights, possesses symmetric content decryption keys but mutations are rejected by honest peers.

3. **Pairwise X25519 Encrypted Key Boxes**:
   - The active symmetric **Root Content Key** (ChaCha20-Poly1305 / AES-256-GCM) is wrapped pairwise for each authorized member's `UserMasterPubKey` using X25519 Diffie-Hellman key encapsulation.
   - Key boxes are published directly in the `RootAccessPolicy` metadata, enabling authorized peers to decrypt the root without out-of-band key servers.

4. **Lazy Epoch Key Ratcheting for Revocation & Forward Secrecy**:
   - Evicting a user increments the `KeyEpoch` and generates a fresh Root Content Key, re-encapsulated only for remaining authorized members.
   - Future CRDT commits and attachments are encrypted under the new epoch key, guaranteeing forward secrecy.
   - Historical commits remain encrypted under their original epoch keys, avoiding destructive full-history re-encryption while reflecting the reality that evicted peers already accessed historical content.

5. **Dual-Tier Offline Verification & Kuilt Enforcement**:
   - **Admission Gating**: Kuilt's `Room` admission handshake verifies that connecting peers possess at least `Viewer` permissions on the requested root before admitting them to the room.
   - **Delta Signature Verification**: Replicating peers verify Ed25519 signatures on all incoming `Fugue` and `MovableTree` deltas against the author's `DeviceCertificate` and the Root Access Policy, rejecting unauthorized writes even if crafted by a peer holding decryption keys.
