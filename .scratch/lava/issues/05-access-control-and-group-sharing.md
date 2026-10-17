# Access Control and Group Sharing Model

Type: grilling
Status: resolved
Blocked by: 

## Question

How should document and tree sharing permissions (read/write access granted to individual users and groups) be declared, cryptographic keys distributed, and access rights verified offline without a central authority?

## Research & Context

- **Research Artifact:** [docs/research/03-decentralized-access-control-and-group-sharing.md](../../../docs/research/03-decentralized-access-control-and-group-sharing.md)

### 1. Decentralized Access Control in Peer-to-Peer Systems
- **Capability-Based Tokens (UCAN / Macaroons)**: Provide delegable, self-contained bearer proofs. However, revocation in offline-first, partition-tolerant topologies requires complex distributed revocation accumulators or short-lived expirations that fail when nodes are disconnected for days or weeks. Furthermore, transmitting certificate chains on every network frame introduces significant bandwidth overhead on constrained mobile networks.
- **Replicated Access Control Lists (ACL CRDTs)**: Encoding permissions as a causally consistent state within the replication channel (e.g., an LWW-Element-Set or single-writer policy registry) ensures that authorization rules converge deterministically offline without third-party coordination. All authorized peers evaluate the same state machine locally.

### 2. Group Cryptography and Key Encapsulation
- **Messaging Layer Security (MLS / RFC 9420)**: Provides optimal asymptotic scaling ($O(\log N)$ tree ratcheting) and fine-grained post-compromise security for massive groups. However, MLS requires complex asynchronous commit sequencing, server-assisted handshake ordering, and heavy state-machine maintenance that introduces substantial computational complexity and failure modes into local-first peer-to-peer environments.
- **Pairwise Direct Key Encapsulation (Asymmetric Key Wrapping)**: Symmetric content encryption keys are wrapped directly to each collaborator's verified `UserMasterPubKey` using X25519 Diffie-Hellman and ChaCha20-Poly1305. For typical real-world document collaboration groups (2 to 50 peers), the $O(N)$ distribution overhead is negligible (a few kilobytes), while eliminating protocol fragility and synchronization deadlocks.

### 3. Forward Secrecy vs. Retroactive Privacy Trade-Offs
- In a decentralized CRDT, any revoked collaborator already possesses all decrypted historical mutations up to the point of eviction. Retroactive re-encryption of all historical commits across mobile devices yields zero actual confidentiality gain while consuming severe network bandwidth and battery life.
- **Lazy Epoch Key Ratcheting**: When a member is evicted or rights are revoked, the root administrator generates a new symmetric content key identified by an incremented `KeyEpoch`. Future CRDT commits and new attachments are encrypted exclusively with the new epoch key, guaranteeing forward secrecy for all future revisions without disturbing historical records.

---

## Answer

### 1. Decision Summary
To achieve maximum practical utility, minimize computational and battery waste, and deliver rock-solid partition-tolerant security, Lava standardizes on a **Root-Scoped, Dual-Tier Access Control Architecture with Lazy Epoch Key Distribution**:

1. **Root as the Atomic Sharing & Cryptographic Boundary**:
   Sharing and encryption are scoped strictly at the **Root** level. Sub-folders inherit their parent Root's access boundary, avoiding the high complexity, metadata leaks, and causal cycle risks of sub-tree access partitioning. Individual document sharing outside a workspace is achieved via dedicated, lightweight single-document Roots.
2. **Replicated Root Access Policy CRDT**:
   Authorization rules are recorded as a deterministic policy state within the root's companion metadata channel (`"lava:root:<rootId>:meta"`). Policies define explicit roles (`Owner`, `Editor`, `Viewer`) keyed by the user's permanent `UserMasterPubKey`.
3. **Pairwise X25519 Encrypted Key Boxes**:
   The active symmetric **Root Content Key** is distributed to authorized collaborators via pairwise encrypted key boxes. An administrator encapsulates the key directly to each collaborator's verified master identity using X25519 ECDH and ChaCha20-Poly1305.
4. **Lazy Epoch Key Ratcheting for Revocation & Forward Secrecy**:
   Evicting a member increments the `KeyEpoch` and re-encrypts the new epoch key only for the remaining authorized members. Subsequent CRDT edits use the new epoch key. Historical commits remain decryptable with their original epoch keys, avoiding destructive full-history re-encryption.
5. **Dual-Tier Offline Verification**:
   - **Network Tier**: Kuilt's `Room` admission gate verifies that connecting peers possess at least `Viewer` permissions on the requested root before granting sub-channel access.
   - **CRDT Mutation Tier**: Every CRDT delta is signed by an authoring device key and accompanied by its `DeviceCertificate`. Replicators reject and drop any commit whose originating master identity lacks active `Editor` or `Owner` status in the Root Access Policy.

---

### 2. Core Architectural Specifications

#### 2.1 Role Hierarchy & Privilege Matrix

| Role | Sync Room Admission | Decrypt Content & Tree | Sign & Publish CRDT Commits | Mutate Root Access Policy | Rotate Epoch Keys |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Owner** | Yes | Yes | Yes | Yes (Full Admin) | Yes |
| **Editor** | Yes | Yes | Yes | No | No |
| **Viewer** | Yes | Yes | No (Read-Only) | No | No |

- **Viewer Security Invariant**: While a `Viewer` possesses the symmetric decryption key to render the text and tree, any forged CRDT mutations authored by a `Viewer` are rejected deterministically by all honest peers during signature validation.

#### 2.2 Replicated Policy & Key Distribution Models

```kotlin
/**
 * Root-level replicated policy governing membership and permissions.
 */
data class RootAccessPolicy(
    val rootId: String,
    val ownerId: UserMasterPubKey,
    val members: Map<UserMasterPubKey, MemberPolicy>,
    val activeEpoch: Long,
    val keyDistribution: Map<UserMasterPubKey, EncryptedKeyBox>,
    val policyVersion: Long,
    val adminSignature: ByteArray
)

data class MemberPolicy(
    val role: AccessRole,
    val addedAt: Long,
    val addedBy: UserMasterPubKey
)

enum class AccessRole {
    Owner,
    Editor,
    Viewer
}

/**
 * X25519 encrypted key box delivering the symmetric root key to a specific user.
 */
data class EncryptedKeyBox(
    val epoch: Long,
    val ephemeralSenderPubKey: ByteArray, // 32-byte X25519 ephemeral public key
    val ciphertext: ByteArray,            // ChaCha20-Poly1305 encrypted Root Content Key
    val nonce: ByteArray                  // 12-byte nonce
)

/**
 * Frame envelope attached to encrypted CRDT deltas and blobs.
 */
data class EncryptedFrameEnvelope(
    val rootId: String,
    val epoch: Long,                      // Identifies which Root Content Key decrypts this frame
    val authorDeviceId: ByteArray,        // 32-byte Ed25519 device public key
    val authorSignature: ByteArray,       // 64-byte Ed25519 signature over plaintext hash
    val payloadCiphertext: ByteArray      // Encrypted CRDT delta
)
```

#### 2.3 Member Revocation & Epoch Transition Workflow

When an `Owner` revokes access for user $U_{evicted}$:
1. **Policy Mutation**: The owner updates `RootAccessPolicy`, removing $U_{evicted}$ from `members`.
2. **Epoch Increment**: The owner generates a new symmetric key $K_{epoch+1}$ and increments `activeEpoch = epoch + 1`.
3. **Key Box Re-encapsulation**: For each remaining member $U_i \in members$, the owner encrypts $K_{epoch+1}$ to $U_i$'s public key, updating `keyDistribution`.
4. **Publish Policy**: The owner signs the new policy and publishes it to `"lava:root:<rootId>:meta"`.
5. **Session Eviction**: The owner sends a termination frame over Kuilt's `Room` to $U_{evicted}$ and disconnects direct seams. Any reconnect attempt by $U_{evicted}$ fails at `AdmitMessage` verification.
6. **Forward Secrecy Enforced**: All newly committed `Fugue` and `MovableTree` deltas are encrypted with $K_{epoch+1}$, rendering them permanently unreadable to $U_{evicted}$.

---

### 3. Utility & Trade-Off Evaluation

- **Bandwidth and Mobile Battery Welfare**: Pairwise key encapsulation requires mere tens of kilobytes to share an entire Root with dozens of collaborators. Avoiding eager historical re-encryption protects battery life and mobile data limits while preserving strict forward secrecy.
- **Cognitive & Operational Simplicity**: Root-level scoping eliminates the confusing edge cases of partial-tree permissions (e.g., moving an unshared file into a shared folder, or cyclical folder references across security boundaries).
- **Decentralized Verification**: Every authorization decision is independently verifiable offline by checking cryptographic signatures against local append-only policy state, eliminating reliance on third-party identity servers.

Domain terminology is codified in `CONTEXT.md` and architectural specifics are recorded in `docs/adr/0004-access-control-and-group-sharing.md`.
