# Research: Decentralized Access Control, Group Key Distribution, and Revocation in Local-First P2P

**Date:** 2026-10-17  
**Context:** Lava Headless Core Architecture — Decision Ticket 05 ([Access Control and Group Sharing Model](../../.scratch/lava/issues/05-access-control-and-group-sharing.md))  
**Authors/Investigators:** Lava Core Team  
**Primary References & Literature:** See Section 7 ([Primary Sources & Literature Citations](#7-primary-sources--literature-citations)).

---

## 1. Executive Summary

Traditional web applications rely on centralized servers acting as authoritative bouncers: when a user performs an action, the server validates their session cookie against a database permissions table, and access revocation is as immediate as toggling a database flag. In **Lava**, there is no central server. Data lives directly on user devices (laptops, phones, tablets) and synchronizes over direct local-first transports (Wi-Fi, mDNS, LAN, Bluetooth) via Kuilt. Collaborators must be able to continue reading and writing seamlessly while completely disconnected from the internet.

Because there is no central coordinator to enforce access rules at runtime, **cryptographic invariants and deterministic state machines must perform the role of the bouncer**. Every access control decision in a decentralized, offline-first system represents a trade-off between **data confidentiality**, **computational and battery efficiency**, and **system resilience**.

This research investigates the theoretical foundations, attack surfaces, and architectural trade-offs of decentralized access control for Lava:
1. **Sharing Granularity**: Why scoping access boundaries at the `Root` level prevents metadata leaks and causal DAG cycle corruption in `MovableTree` CRDTs.
2. **The Read vs. Write Paradox**: Resolving how read-only participants are cryptographically prevented from publishing forged CRDT edits without requiring centralized sequencing.
3. **Group Key Encapsulation**: Evaluating pairwise asymmetric key wrapping against Messaging Layer Security (MLS / RFC 9420) for small-to-medium collaborative workspaces.
4. **Eviction and Forward Secrecy**: The mechanics of lazy epoch key ratcheting versus eager re-encryption in partition-tolerant offline environments.
5. **Authorization Declaration**: Comparing replicated Access Control List (ACL) CRDTs against decentralized capability tokens (UCANs).

---

## 2. The Core Paradigm Shift: Access Control in Local-First P2P

In client-server architectures, access control is stateless for the client and stateful for the server:
- The server checks access permissions before reading or mutating database records.
- Evicting a user or downgrading permissions takes effect immediately on the next HTTP/WebSocket request.
- Content is encrypted in transit via TLS and at rest via server-managed storage keys.

In local-first peer-to-peer topologies, this model collapses due to three fundamental constraints:
1. **Autonomous Offline Execution**: Nodes must continue to read and write without consulting any external identity authority.
2. **Untrusted Intermediate Transport**: Synchronization may traverse untrusted peer relays, local Wi-Fi networks, or public message brokers. Encryption must be end-to-end between authorized collaborators.
3. **Symmetric Decryption vs. State Integrity**: Holding a symmetric decryption key gives a node the mathematical ability to decrypt document state, but does **not** grant authorization to publish mutations to the shared document history.

To maximize overall utility and system reliability across heterogeneous mobile and desktop hardware, the access control model must prevent unauthorized state tampering while minimizing cryptographic overhead, battery drain, and network bandwidth.

---

## 3. The 5 Core Architectural Dilemmas

### 3.1 Dilemma 1: Sharing Granularity (Where to Draw the Security Boundary)

In Lava, documents are organized in hierarchical workspaces using Kuilt's `MovableTree` CRDT, with interior `Folder` nodes and leaf `DocRef` pointers. When a user shares content, at what structural level should cryptographic boundaries and permissions be defined?

```
┌────────────────────────────────────────────────────────────────────────┐
│ Workspace Root (Shared Root)                                          │
│  ├── Folder: Engineering                                              │
│  │    ├── DocRef: Architecture Spec                                   │
│  │    └── DocRef: Kuilt Integration                                   │
│  └── Folder: Operations                                               │
│       └── DocRef: On-Call Runbook                                     │
└────────────────────────────────────────────────────────────────────────┘
```

#### Evaluated Approaches:

1. **Option A: Root-Level Boundary (Recommended)**
   - Sharing permissions and symmetric encryption keys are scoped strictly at the **Root**. All folders and documents within that Root share its security boundary and cryptographic keys.
   - **Why this maximizes overall utility**: In `MovableTree`, moving a node generates a causal operation across the entire tree DAG to prevent cycle formation. If sub-folders possessed differing access boundaries, a peer without access to a sibling folder would either receive broken causal histories or leak confidential folder names in move-logs. Root-level scoping eliminates move-log leakage, keeps replication completely clean, and provides an unambiguous mental model for users.
   - **Single-Document Sharing**: To share an individual document outside a shared workspace, Lava creates a dedicated single-document Root.

2. **Option B: Sub-Folder Granularity**
   - Individual folders within a Root carry distinct read/write permissions.
   - **Consequences**: Requires complex partial-tree CRDT synchronization, path-filtering transforms, and risks leaking metadata when documents move between private and shared sub-trees.

3. **Option C: Per-Document Granularity**
   - Every individual document possesses its own cryptographic key and access control list.
   - **Consequences**: Key explosion (thousands of distinct symmetric keys per user), severe battery and CPU drain during folder scans, and significant handshake latency when opening folders containing multiple documents.

---

### 3.2 Dilemma 2: The "Read vs. Write" Paradox in Offline CRDTs

In symmetric cryptography, anyone possessing the decryption key can read the document. However, what prevents a collaborator granted read-only access (`Viewer`) from authoring a malicious or unauthorized CRDT delta and broadcasting it to peers?

#### Evaluated Approaches:

1. **Option A: Dual-Tier Verification (Decryption + Cryptographic Signatures) (Recommended)**
   - **Read Access**: Enforced via possession of the symmetric **Root Content Key** (ChaCha20-Poly1305). Anyone with the key can decrypt `Fugue` text sequences and `MovableTree` structures.
   - **Write Access**: Enforced via digital signatures. Every CRDT delta is signed with the authoring device's private `DeviceKey` (Ed25519) and accompanied by its `DeviceCertificate`.
   - **Enforcement Invariant**: When an honest peer receives a CRDT delta, it checks the author's public key against the replicated `RootAccessPolicy`. If a `Viewer` publishes a commit, honest peers deterministically drop the mutation without applying it to their local state. State integrity is mathematically guaranteed without central coordination.

2. **Option B: Admission-Only Gating (Trust the Room)**
   - Relies exclusively on network-level admission checks, assuming any peer admitted to a sync room will behave honestly.
   - **Consequences**: Leaves shared workspaces vulnerable to accidental or intentional history corruption by read-only participants.

---

### 3.3 Dilemma 3: Group Key Distribution (Exchanging Keys without a Key Server)

When an administrator creates a shared Root, they generate a symmetric **Root Content Key**. How should this key be securely distributed to group members without a central key directory?

#### Evaluated Approaches:

1. **Option A: Pairwise X25519 Key Encapsulation (Encrypted Key Boxes) (Recommended)**
   - The Root Owner encapsulates the Root Content Key directly to each member's verified permanent `UserMasterPubKey` using X25519 Diffie-Hellman and ChaCha20-Poly1305.
   - The resulting encrypted key boxes (`EncryptedKeyBox`, ~80 bytes each) are published directly within the root's metadata channel.
   - **Why this maximizes overall utility**: Real-world document collaboration groups typically range from 2 to 50 members. Distributing 50 key boxes requires only ~4 KB of metadata. It is completely deterministic, requires zero multi-party rounds, never deadlocks when members are offline, and executes instantaneously on low-power mobile CPUs.

2. **Option B: Decentralized Asynchronous Ratchets (Messaging Layer Security / RFC 9420)**
   - Implements full MLS tree ratchets across peer nodes.
   - **Consequences**: While MLS achieves $O(\log N)$ scaling for thousands of participants, it assumes an external delivery service (sequencer) to order handshake commits. In an ad-hoc P2P mesh where peers disconnect and reconnect unpredictably, concurrent MLS proposals cause state desynchronization and frequent merge deadlocks.

3. **Option C: Shared Out-of-Band Passphrase**
   - Symmetric keys are derived from a human password entered by participants.
   - **Consequences**: Eliminates individual accountability, makes targeted member eviction impossible without manual password re-entry by every user, and provides weak security against dictionary attacks.

---

### 3.4 Dilemma 4: Member Eviction and Forward Secrecy

When a collaborator is removed from a shared Root, what are the privacy guarantees and operational costs? In a local-first system, the evicted collaborator already possesses the decrypted historical state on their physical drive. Retroactive deletion is physically impossible. The technical objective is **forward secrecy**: ensuring the evicted collaborator cannot read future edits.

#### Evaluated Approaches:

1. **Option A: Lazy Epoch Key Ratcheting (Recommended)**
   - When a collaborator is evicted, the Root Owner increments the `KeyEpoch` (e.g., from Epoch 1 to Epoch 2) and generates a fresh Root Content Key.
   - The owner encapsulates the new key only for the remaining authorized members.
   - **Subsequent Edits**: All new CRDT deltas and file attachments from that moment forward are encrypted with Epoch 2. The evicted user cannot decrypt them.
   - **Historical Commits**: Remain encrypted with Epoch 1.
   - **Why this maximizes overall utility**: Provides immediate, cryptographically sound forward secrecy for all future work while avoiding the massive computational, battery, and bandwidth penalty of re-encrypting gigabytes of historical CRDT deltas that the evicted user already read.

2. **Option B: Eager Full Re-encryption**
   - The owner re-encrypts every historical commit, snapshot, and attachment with the new key and forces all peers to redownload the entire archive.
   - **Consequences**: Severely wastes cellular bandwidth and mobile battery life, causes synchronization spikes, and provides an illusory benefit since the evicted user already possesses the historical plaintext.

---

### 3.5 Dilemma 5: Policy Declaration (Where Permissions Live)

How should membership and authorization rules be declared and verified offline?

#### Evaluated Approaches:

1. **Option A: Replicated Root Access Policy CRDT (Recommended)**
   - Access policies are stored as causally consistent state in the root's companion metadata channel (`"lava:root:<rootId>:meta"`).
   - Maps each member's permanent `UserMasterPubKey` to their assigned role (`Owner`, `Editor`, `Viewer`), signed by the Root Owner.
   - **Why this maximizes overall utility**: Every collaborator receives the policy automatically via Kuilt's native sync engine. Any device can verify incoming commits offline against its local copy of the policy, converging deterministically across all peers.

2. **Option B: Signed Bearer Delegation Tokens (UCANs / Macaroons)**
   - Users pass cryptographic delegation chains with every network request or frame.
   - **Consequences**: Revocation in offline networks is notoriously brittle (requiring either short-lived expirations that fail during extended offline travel or complex revocation accumulators), and token chains bloat network frame headers.

---

## 4. Concrete Architectural Blueprint

```
┌──────────────────────────────────────────────────────────────────────────────┐
│                           LAVA ACCESS CONTROL MODEL                          │
├──────────────────────────────────────────────────────────────────────────────┤
│ 1. IDENTITY TIER (User Master & Delegated Device Keys)                       │
│    • UserMasterIdentity: Ed25519 signing key + X25519 key-agreement key      │
│    • DeviceKey: Ed25519 signing key certified by UserMasterIdentity          │
├──────────────────────────────────────────────────────────────────────────────┤
│ 2. POLICY TIER ("lava:root:<rootId>:meta")                                   │
│    • Replicated RootAccessPolicy (Owner, Editor, Viewer)                     │
│    • Key Distribution: Pairwise EncryptedKeyBoxes for active KeyEpoch        │
├──────────────────────────────────────────────────────────────────────────────┤
│ 3. CONTENT ENCRYPTION TIER (ChaCha20-Poly1305)                               │
│    • RootContentKey_EpochN: Encrypts Fugue text and MovableTree deltas       │
│    • Lazy Epoch Ratchet: Rotated upon member eviction                        │
├──────────────────────────────────────────────────────────────────────────────┤
│ 4. ENFORCEMENT & VERIFICATION TIER                                           │
│    • Kuilt Room Admission: Checks UserMasterPubKey has >= Viewer role       │
│    • CRDT Commit Validation: Verifies DeviceSignature against Editor/Owner   │
└──────────────────────────────────────────────────────────────────────────────┘
```

### 4.1 Privilege Matrix

| Role | Sync Room Admission | Decrypt Content & Tree | Sign & Publish CRDT Commits | Mutate Root Access Policy | Rotate Epoch Keys |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Owner** | Yes | Yes | Yes | Yes (Full Admin) | Yes |
| **Editor** | Yes | Yes | Yes | No | No |
| **Viewer** | Yes | Yes | No (Read-Only) | No | No |

---

## 5. Formal Data Models & Wire Framing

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

---

## 6. Member Eviction & Epoch Transition Workflow

When an `Owner` revokes access for user $U_{evicted}$:

```
Owner                             Peers (Bob, Carol)                  Evicted (Dave)
  │                                       │                                 │
  ├─ 1. Mutate Policy (remove Dave)       │                                 │
  ├─ 2. activeEpoch = epoch + 1           │                                 │
  ├─ 3. Generate fresh RootContentKey     │                                 │
  ├─ 4. Encapsulate key boxes for Bob/Carol                                 │
  ├─ 5. Sign and publish new Policy ─────►│                                 │
  ├─ 6. Disconnect Dave over Kuilt ────────────────────────────────────────►X (Disconnected)
  │                                       │                                 │
  ├─ 7. Publish edits with Epoch N+1 ────►│ (Decrypts with Epoch N+1)       │
  │                                       │                                 │ (Cannot decrypt
  │                                       │                                    new edits)
```

1. **Policy Mutation**: Owner updates `RootAccessPolicy`, removing $U_{evicted}$ from `members`.
2. **Epoch Increment**: Owner increments `activeEpoch = epoch + 1` and generates fresh key $K_{epoch+1}$.
3. **Key Box Re-encapsulation**: Owner encrypts $K_{epoch+1}$ pairwise for remaining members and updates `keyDistribution`.
4. **Publish Policy**: Owner signs and broadcasts the new policy over `"lava:root:<rootId>:meta"`.
5. **Session Eviction**: Owner sends a disconnect frame over Kuilt `Room` to $U_{evicted}$. Future reconnection attempts fail at `AdmitMessage` verification.
6. **Forward Secrecy Enforced**: Subsequent `Fugue` and `MovableTree` deltas are encrypted with $K_{epoch+1}$, rendering them permanently unreadable to $U_{evicted}$.

---

## 7. Primary Sources & Literature Citations

1. **Local-First Software: You own your data, in spite of the cloud**  
   Kleppmann, M., Wiggins, A., van Hardenberg, P., & McGranaghan, M. (2019). *Proceedings of the ACM on Human-Computer Interaction*, 3(Onward!), 1–26.  
   *Relevance:* Grounding access control in user agency, data ownership, and autonomous offline operation without central gatekeepers.  
   Link: [https://www.inkandswitch.com/local-first/](https://www.inkandswitch.com/local-first/)

2. **RFC 9420: The Messaging Layer Security (MLS) Protocol**  
   Barnes, R., Beurdouche, B., Robert, R., Millican, D., Omara, M., & Cohn-Gordon, K. (2023). Internet Engineering Task Force (IETF).  
   *Relevance:* State-of-the-art asynchronous group key exchange standard. Examined for its $O(\log N)$ tree ratcheting benefits and why its reliance on delivery sequencers introduces failure modes in partition-tolerant P2P document meshes.  
   Link: [https://www.rfc-editor.org/rfc/rfc9420.html](https://www.rfc-editor.org/rfc/rfc9420.html)

3. **Peergos: A P2P private file storage and sharing network**  
   Center, I., & Nixon, M. (2019). Technical Report, Peergos.  
   *Relevance:* Investigates capability trees (cryptrees), hierarchical access control, and lazy epoch-based key re-encryption in decentralized storage networks.  
   Link: [https://peergos.org](https://peergos.org)

4. **UCAN (User Controlled Authorization Networks) Specification**  
   Fission Codes & UCAN Working Group. (2022).  
   *Relevance:* Decentralized, cryptographically verifiable bearer delegation tokens. Evaluated against replicated state-machine ACLs for offline revocation feasibility.  
   Link: [https://github.com/ucan-wg/spec](https://github.com/ucan-wg/spec)

5. **Ink & Switch Research Community**  
   Collaborative research lab focused on local-first software and distributed computing.  
   *Relevance:* Real-world post-mortems and design explorations on P2P collaboration and end-to-end encryption.  
   Link: [https://www.inkandswitch.com/](https://www.inkandswitch.com/)

6. **Kuilt Framework & Tractat Community**  
   Tractat-us. (2026). `us.tractat.kuilt:*` v0.7.3.  
   *Relevance:* Primary upstream transport, session, and CRDT replication infrastructure powering Lava.  
   Link: [https://tractat.us](https://tractat.us) / [https://github.com/tractat-us/kuilt](https://github.com/tractat-us/kuilt)

7. **Cryptography Kotlin**  
   whyoleg. `dev.whyoleg.cryptography`.  
   *Relevance:* Pure Kotlin Multiplatform cryptographic primitives supporting WebCrypto, OpenSSL, Apple CryptoKit, and Android/Java JCA providers.  
   Link: [https://github.com/whyoleg/cryptography-kotlin](https://github.com/whyoleg/cryptography-kotlin)
