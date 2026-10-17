Status: ready-for-agent

# Lava Headless Core Engine Specification

## Problem Statement

Users and distributed teams who create, organize, and synthesize knowledge across multiple devices face severe friction with contemporary collaborative tools. Centralized cloud platforms compromise data ownership, create single-point-of-failure vulnerabilities during network partitions, and impose subscription costs and privacy concerns. Conversely, existing local-first and peer-to-peer editors suffer from critical reliability and usability pitfalls:

1. **Collaborative Editing Fragility**: Concurrent text editing often results in character interleaving or syntax delimiter corruption, breaking document structure and destroying user trust.
2. **Brittle Organization**: Moving or renaming documents within shared folders frequently breaks cross-document references, causes merge conflicts in folder hierarchies, or generates circular parent-child loops during concurrent moves.
3. **Resource Waste on Constrained Devices**: Multi-device synchronization mechanisms frequently download full historical revision logs and unopened document content greedily, exhausting mobile battery life, cellular data plans, and local storage.
4. **Destructive Collaborative Undo**: Reverting an edit using conventional undo in a collaborative setting either wipes out concurrent contributions from co-authors or leaves dangling, corrupted formatting tags and semantic assertions.
5. **Key Management Burden**: Cryptographic key ceremonies in decentralized systems are typically confusing and error-prone for non-technical users, risking permanent data lockout or accidental key leakage across untrusted physical devices.
6. **Inflexible Access Control**: Teams lack partition-tolerant access control that allows seamless offline authoring while preserving forward secrecy when members leave or are revoked.

## Solution

Lava provides a resilient, local-first, peer-to-peer headless core engine that maximizes collaborative utility, protects authoring flow, and preserves data integrity across personal devices and multi-user groups without centralized coordination. Built upon the Kuilt distributed runtime and `cryptography-kotlin`, Lava delivers:

1. **Cycle-Safe Hierarchical Tree Management**: Isolated per-Root hierarchies managed via `kuilt-ext-tree` with cycle-free moves, decoupled LWW metadata registries for instant renames, lightweight DocRef leaves, and immutable Canonical URLs (`lava:doc:<docId>`) that never break across reorganizations.
2. **Dual-CRDT Rich-Text and Linked Data Architecture**: High-throughput rich-text editing managed via `kuilt-ext-rich-text`, combining Fugue sequence topology with paired zero-length anchors to guarantee Peritext intent preservation and non-expanding entity boundaries for Linked Data annotations.
3. **Selective Local Undo/Redo**: Forward-moving inverse CRDT mutations over a bounded local undo stack that preserve concurrent co-author contributions, revive tombstoned characters to their exact topological positions, and cleanly invert formatting and semantic spans.
4. **Two-Tier Cryptographic Identity & Ephemeral Pairing**: Separation of permanent User Master Identities from delegated Device Keys via `kuilt-ext-identity`, enabling zero-trust, low-density interactive Pairing QR handshakes without exposing master keys.
5. **Root-Scoped Decentralized Access Control**: Granular role-based permissions (Owner, Editor, Viewer) managed via `kuilt-ext-access` using replicated access policy CRDTs, pairwise X25519 Encrypted Key Boxes, and lazy Key Epoch ratcheting for efficient forward secrecy upon member revocation.
6. **Unified Session Multiplexing & Tiered Sync**: Single admitted Kuilt Sync Rooms per peer connection multiplexing eager tree sync, lazy on-demand document replication with Pinned Nodes, and volatile Presence Channels with zero head-of-line blocking.
7. **Dual-Tier Crash-Safe Persistence & Incremental Projections**: Authoritative CRDT snapshot persistence in `kuilt-store` (`DurableStore`) paired with an asynchronous, debounced projection pipeline (`kuilt-ext-projector`) updating reactive SQLite indices for full-text search, relational quad queries, and fast tree traversal.

## User Stories

### Personal Multi-Device Sync & Root Topology
1. As a knowledge worker with a laptop and phone, I want changes made to my folder tree on my laptop to appear immediately on my phone, so that my Root structure remains consistent across all my devices.
2. As a mobile user with limited bandwidth, I want unopened documents in my Root to sync only lightweight metadata until I explicitly open them, so that I conserve mobile data and battery life.
3. As a frequent traveler, I want to designate specific Folders or Roots as Pinned Nodes, so that their full document content is eagerly synced and guaranteed available offline before I board a flight.
4. As an author editing offline during a commute, I want to create new Folders and documents without network connectivity, so that my productivity is never interrupted by lack of internet.
5. As an author reconnecting after a network partition, I want my offline edits to merge smoothly with edits made on my other devices, so that no work is lost and convergence is automatic.
6. As a multi-device user, I want background synchronization between my devices to use battery-efficient adaptive heartbeats, so that my mobile devices do not experience unnecessary battery drain during quiet hours.

### Document Tree Organization & Addressing
7. As an organizer rearranging research materials, I want to move Folders and DocRefs across the tree hierarchy without causing circular tree loops, so that tree invariants remain intact even during concurrent reorganizations.
8. As a writer, I want to rename Folders and documents freely without causing heavy network sync churn or node recreations, so that cosmetic updates remain lightweight and immediate.
9. As a researcher linking notes, I want cross-document links to reference immutable Canonical URLs (`lava:doc:<docId>`), so that my references remain intact regardless of how many times documents are moved or renamed.
10. As a reader navigating a knowledge base, I want human-friendly Path Aliases (`lava:<userId>/<root>/<path>`) to resolve dynamically to the target document, so that paths in user interfaces are easy to understand.
11. As a knowledge curator, I want to place a document in multiple relevant Folders using DocAlias nodes, so that documents can be categorized across multiple contexts without violating single-parent tree invariants.
12. As a researcher citing specific paragraphs, I want fragment identifiers in URLs (`<docId>#<fragment>`) to resolve deterministically against Linked Data entity IRIs, heading slugs, or CRDT span anchors, so that deep links navigate directly to the intended context.

### Rich-Text Editing & Linked Data Annotations
13. As a writer, I want to type prose simultaneously with collaborators without experiencing character interleaving or duplicated characters, so that collaborative editing feels natural and reliable.
14. As an author applying bold or italic formatting, I want characters typed inside formatted spans to inherit the formatting while characters typed outside remain unstyled, so that my formatting intent is preserved.
15. As a researcher annotating text with Linked Data concepts (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`), I want adjacent characters typed by co-authors to remain outside the entity boundary, so that semantic graph assertions are never unintentionally distorted.
16. As a semantic graph author, I want Linked Data annotations to merge deterministically across concurrent edits using their native CRDT payload logic, so that concurrent attribute additions are preserved rather than overwritten by Last-Write-Wins.
17. As an author deleting the text carrier of a semantic annotation, I want the empty span to emit zero RDF quads to the Quad Store, so that phantom graph assertions do not pollute search and backlink queries.
18. As a writer importing existing Markdown documents, I want CommonMark prose and embedded MD-LD annotations to convert cleanly into rich-text sequence elements and anchors, so that existing document collections can be ingested without data loss.

### Collaborative Real-Time Awareness
19. As a team member collaborating live in a document, I want to see my collaborators' cursor positions and selection ranges in real time, so that we can coordinate our writing without stepping on each other's work.
20. As a collaborative author, I want high-frequency cursor and viewport updates to stream over an ephemeral Presence Channel without polluting durable CRDT document history, so that editing history remains compact and free of awareness tombstones.
21. As an editor working over an unstable local network, I want lost or delayed presence packets to be dropped without blocking incoming document edits, so that typing responsiveness remains fast and unblocked.
22. As a collaborator in a peer cluster, I want peer liveness and host election to converge deterministically using `min(PeerId)` without roundtrip voting, so that ad-hoc collaboration rooms form instantaneously.

### Collaborative Undo/Redo
23. As a collaborative writer, I want pressing `Cmd+Z` / `Ctrl+Z` to invert only my own recent edits, so that my co-authors' concurrent additions in the same document remain untouched.
24. As an author undoing a text deletion, I want revived characters to return to their exact original positions without creating text interleaving anomalies, so that the restored text is cleanly integrated with surrounding edits.
25. As an editor undoing a deletion where another collaborator also deleted the same text, I want the text to remain hidden until all deleting peers undo their deletion, so that collaborative intent is respected.
26. As an author undoing a formatting style, I want the formatting anchors to be tombstoned while the enclosed text remains intact, so that formatting can be removed without risking loss of prose.
27. As a researcher undoing the creation of an annotated Linked Data entity, I want both the text and its bounding semantic anchors to revert atomically, so that no orphaned tags or invalid RDF assertions remain.
28. As a writer making rapid consecutive keystrokes, I want typing bursts to coalesce into discrete Undo Groups based on idle time and punctuation boundaries, so that undo operations step back in logical increments rather than character-by-character.
29. As a mobile collaborator, I want the local undo stack to be capped at a predictable depth, so that undo history does not exhaust device memory during long editing sessions.

### Cryptographic Identity & Device Pairing
30. As a new user setting up Lava, I want my User Master Identity to remain securely held while my physical device uses its own delegated Device Key, so that losing a laptop does not compromise my permanent identity.
31. As a user adding a new phone to my personal network, I want to pair the phone by scanning an ephemeral Pairing QR code displayed on my laptop, so that enrollment is fast, intuitive, and mutually authenticated.
32. As a user pairing a device, I want the Pairing QR code to use low-density encoding, so that budget mobile cameras can recognize and scan it instantly even in low light.
33. As a user whose phone is lost or stolen, I want to revoke that phone's Device Certificate from my laptop, so that the lost device is immediately barred from replicating future Root updates.
34. As a collaborator connecting with a peer, I want to exchange identity cards via contact QR codes or URIs and store them in my local Peer Keyring, so that we can securely collaborate without central identity providers.

### Access Control & Group Sharing
35. As a project owner, I want to share an entire Root with team members with specific roles (Owner, Editor, Viewer), so that sharing boundaries are clear, predictable, and scoped to the Root.
36. As a project owner, I want root encryption keys to be distributed to authorized collaborators via pairwise Encrypted Key Boxes, so that collaborators can access shared content directly without relying on a key server.
37. As a project owner revoking an ex-member's access to a Shared Root, I want the Root Content Key to rotate to a new Key Epoch for remaining members, so that the revoked user cannot read future edits (forward secrecy).
38. As a team member on a mobile device, I want historical document commits to remain encrypted under their original Key Epoch upon a member's revocation, so that my device is not forced to re-encrypt gigabytes of historical data.
39. As a Viewer in a Shared Root, I want to read documents and view live edits in real time, while honest peers deterministically reject any unauthorized edits I might attempt to sign, so that document integrity is cryptographically guaranteed.
40. As an offline collaborator, I want to verify incoming CRDT mutations against the replicated Root Access Policy using author device signatures, so that access control is fully enforced without internet access.

### Local Storage & Query Projections
41. As a user restarting my device or experiencing an unexpected power loss, I want all authoritative CRDT states to recover without data loss from `kuilt-store`, so that my edits are safe across system crashes.
42. As a researcher searching for notes, I want sub-millisecond full-text search with ranked results and highlighted snippets via the FTS Index, so that I can instantly find relevant content across thousands of documents.
43. As a Linked Data analyst, I want forward and backward graph queries across entity annotations to execute in sub-milliseconds via the Quad Store, so that backlinks and semantic connections are instantly discoverable.
44. As a fast typist, I want rapid keystrokes to be debounced before updating SQLite projection indices, so that frequent writes do not degrade UI responsiveness or cause excessive disk wear.
45. As a user encountering a corrupted SQLite projection database, I want Lava to automatically rebuild all derived indices from authoritative CRDT snapshots, so that my search and graph capabilities self-heal without data loss.

## Implementation Decisions

### 1. Reusable Kuilt Extension Modules (`kuilt-ext-*`)
To maximize architectural utility and enable reusability across Kuilt applications without domain coupling, five standalone deep extension modules are established under `kuilt-ext/`:

- **`kuilt-ext/kuilt-ext-rich-text`**: Implements `RichText<T>` sequence editing over Kuilt's `Fugue` CRDT, providing paired zero-length anchors, Peritext boundary expansion policies, dual Unicode/Entity indexing, selective local inverse operation synthesis for undo/redo, and extensible CRDT anchor payloads.
- **`kuilt-ext/kuilt-ext-tree`**: Encapsulates cycle-safe hierarchical tree replication wrapping Kuilt's `MovableTree` with companion root-level LWW metadata registries, stable node identifiers, and lightweight pointer leaves.
- **`kuilt-ext/kuilt-ext-identity`**: Provides two-tier public-key identity management using `cryptography-kotlin` (Ed25519 signing and X25519 key exchange), signed delegation certificates, interactive ephemeral QR pairing protocols, and a decentralized peer keyring.
- **`kuilt-ext/kuilt-ext-access`**: Implements decentralized root-scoped access control via a replicated access policy CRDT, pairwise X25519 Encrypted Key Boxes, and lazy Key Epoch ratcheting.
- **`kuilt-ext/kuilt-ext-projector`**: Implements an asynchronous, debounced event projection pipeline with causal watermark tracking, routing CRDT mutations to abstract `ProjectionSink` implementations.

### 2. Domain Coordination and Persistence in `core`
The `core` module retains Lava-specific coordination logic, schemas, and syntactic translations:
- **Session and Transport Coordination**: Configures Kuilt `Room` instances, registers deterministic channel URN namespaces (`"lava:root:<rootId>:tree"`, `"lava:doc:<docId>:content"`, `"lava:doc:<docId>:presence"`), manages deterministic late host election (`min(PeerId)`), and implements eager tree sync and lazy document fetching with Pinned Nodes.
- **Secondary Relational Projections**: Implements SQLDelight SQLite projection sinks for tree navigation (`tree_nodes`, `documents`), full-text search (`fts_documents`), Linked Data graph indexing (`ld_quads`), and projection watermarks (`projection_watermarks`).
- **Markdown-LD Syntactic Translation**: Translates between CommonMark MD-LD syntax blocks (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`) and `kuilt-ext-rich-text` element sequences and anchor payloads.

### 3. Dual-CRDT Rich-Text Architecture (`RichText<T>`)
The sequence editing engine adopts a Dual-CRDT Model parameterizable over payload type `T`:
- **Sequence Layer**: Governed by `Fugue<RichTextItem<T>>`, tracking character tokens and paired zero-length control anchors within a single unified CRDT tree.
- **Anchor Payload Layer**: When payload `T` is a CRDT or provides a merge function, concurrent edits to anchor attributes merge deterministically using `T`'s native logic rather than relying on blunt Last-Write-Wins overwrites.
- **Boundary Expansion Invariants**: 
  - Formatting styles (`bold`, `italic`) configure `ExpandBehavior.Both` or `ExpandBehavior.After`, inheriting styles for text typed at boundaries.
  - Linked Data and entity annotations (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`) enforce strict `ExpandBehavior.None`, preventing concurrent typing at edges from expanding semantic entities.
- **Dual Coordinate System**: Maintains a Unicode Index (length 1 for text, 0 for anchors) for UI cursor placement and an Entity Index (length 1 for all elements) for CRDT positioning.

*(The following data shapes originated from the design prototype:)*
```kotlin
sealed interface RichTextItem<out T> {
    data class Text(val char: Char) : RichTextItem<Nothing>

    data class Anchor<T>(
        val opId: String,
        val type: AnchorType,
        val payload: T,
        val expand: ExpandBehavior,
        val lamport: Long,
        val peerId: String
    ) : RichTextItem<T>
}

enum class AnchorType { Start, End }
enum class ExpandBehavior { Before, After, Both, None }
```

### 4. Collaborative Undo/Redo via Selective Local Inversion
- **Forward-Moving Inverse Operations**: Undo and redo commands synthesize new forward-moving CRDT operations that invert designated past local actions, broadcasting through standard Kuilt channels to guarantee convergence without rolling back global document state.
- **Local Undo Scope**: Each peer maintains an independent local `UndoStack` bounded at 200 groups. Inverting local actions never mutates or revokes concurrent edits authored by co-authors.
- **Topological Text Inversion**: Reverting a text insertion tombstones the node (`DeleteText`). Reverting a deletion revives the node (`UndeleteText`) back to its exact topological slot using Fugue's immutable `leftOrigin` and `rightOrigin`. Concurrent deletions are tracked via a `deletingPeers` set on each node; a character is visible only when `deletingPeers` is empty.
- **Anchor Inversion**: Reverting a style or semantic span tombstones both the `StartAnchor` and `EndAnchor` (`DeleteAnchorPair`), cleanly removing the applied attributes while leaving enclosed text and concurrent co-author formatting completely intact.
- **Keystroke Coalescing**: Keystrokes coalesce into an `UndoGroup` based on a 750ms inactivity window, operation type transitions, and caret jumps.

### 5. Document Tree Hierarchy and Addressing
- **Per-Root CRDT Isolation**: Each top-level Root instantiates an isolated Kuilt `MovableTree` CRDT. This preserves cryptographic and replication boundaries, prevents unauthorized peers from observing unshared move-logs, and scopes causal history.
- **Decoupled Structural Topology and Metadata**: `MovableTree` tracks pure topological node identity and parentage (`Folder`, `DocRef`, `DocAlias`). Mutable metadata (names, titles, icons, sort order) resides in a companion root-level `LWWMap<NodeId, NodeMetadata>` CRDT, eliminating move-log churn and node recreation during renames.
- **DocRef Leaves**: Leaves in `MovableTree` hold lightweight `DocRef(docId, docTypeId)` pointers rather than embedded document CRDT streams, enabling instantaneous tree hierarchy sync.
- **Addressing**: Permanent links use immutable Canonical URLs (`lava:doc:<docId>` or `lava:<userId>/doc/<docId>`), while hierarchical path URLs (`lava:<userId>/<root>/<path>`) function as dynamic Path Aliases resolved against the tree index. Fragment identifiers (`<docId>#<fragment>`) resolve in priority order: first against Linked Data entity IRIs/anchors, second against CommonMark heading slugs, and third against CRDT span anchor identifiers.

### 6. Cryptographic Identity and Device Pairing
- **Two-Tier Public-Key Hierarchy**: Permanent User Master Identity uses an Ed25519 keypair kept in secure storage. Physical devices generate local Ed25519 signing keys and X25519 encryption keys stored in platform keystores. Devices author edits accompanied by a `DeviceCertificate` signed by the User Master Identity.
- **Revocation Isolation**: Compromise of a secondary device results in revoking its `DeviceCertificate` via a signed revocation statement, leaving the user's permanent identity and historical document links intact.
- **Interactive Ephemeral QR Pairing Protocol**: Secondary device enrollment uses a two-stage interactive handshake over local network/mDNS. The enrolling device displays a low-density ephemeral Pairing QR code (`lava:pair?k=...&r=...&t=...`). The existing device scans, connects over an X25519 encrypted channel, displays fingerprint confirmation, issues a signed `DeviceCertificate`, and transfers Root Content Keys.
- **Peer Keyring**: Trust between distinct users is established peer-to-peer via contact cards exchanged through contact QR codes or shareable URIs (`lava:user?...`), stored in a local append-only `PeerKeyring`.

### 7. Access Control and Group Sharing
- **Root-Scoped Sharing Boundary**: Access permissions and symmetric encryption boundaries are established strictly at the `Root` level. Sub-folders and documents inherit their parent Root's security boundary, preventing sub-tree move-log leaks. Single-document sharing is modeled via lightweight single-document Roots.
- **Replicated Root Access Policy CRDT**: Membership and roles (`Owner`, `Editor`, `Viewer`) are recorded as a causally consistent CRDT in the root's metadata channel.
- **Pairwise X25519 Encrypted Key Boxes**: The active symmetric Root Content Key (ChaCha20-Poly1305) is encapsulated directly to each authorized member's verified `UserMasterPubKey` using X25519 ECDH.
- **Lazy Key Epoch Ratcheting**: Evicting a collaborator increments `KeyEpoch` and encrypts a fresh Root Content Key for remaining members. New CRDT commits use the new epoch key, guaranteeing forward secrecy. Historical commits remain decryptable with their original epoch keys, avoiding destructive full-history re-encryption.
- **Dual-Tier Enforcement**: Kuilt `Room` admission handshakes gate transport access based on Root Access Policy membership, while replicators reject incoming CRDT deltas that lack valid signatures from an active `Editor` or `Owner`.

*(The following schema originated from the design prototype:)*
```kotlin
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

enum class AccessRole { Owner, Editor, Viewer }

data class EncryptedKeyBox(
    val epoch: Long,
    val ephemeralSenderPubKey: ByteArray,
    val ciphertext: ByteArray,
    val nonce: ByteArray
)
```

### 8. Storage Engine and Incremental Projection
- **Dual-Tier Storage Separation**:
  - *Authoritative Tier (`kuilt-store`)*: `DurableStore` acts as the sole source of truth, persisting compacted binary snapshots of `Fugue` sequences, `MovableTree` hierarchies, `LWWMap` registries, and root policies under deterministic `StoreKey` identifiers with crash durability.
  - *Derived Projection Tier (SQLDelight + SQLite)*: SQLite functions strictly as an ephemeral, read-optimized cache, completely reconstructible from authoritative CRDT snapshots via `ProjectionManager.rebuildAll()`.
- **Projection Pipeline & Debouncing**:
  - Keystroke and span mutations are debounced with a **300ms trailing-edge window**, coalescing rapid consecutive edits into single SQLite transactions to conserve CPU and disk resources.
  - Structural tree mutations (moves, renames) are projected with **0ms debounce** to ensure immediate UI responsiveness.
  - Causal idempotency is guaranteed via `projection_watermarks` recording the highest Lamport timestamp and state hash per entity.

*(The following projection schema originated from the design prototype:)*
```sql
CREATE TABLE tree_nodes (
    node_id TEXT NOT NULL PRIMARY KEY,
    root_id TEXT NOT NULL,
    parent_node_id TEXT,
    name TEXT NOT NULL,
    type TEXT NOT NULL,
    target_doc_id TEXT,
    doc_type_id TEXT,
    sort_order REAL NOT NULL DEFAULT 0.0,
    updated_at INTEGER NOT NULL
);

CREATE TABLE documents (
    doc_id TEXT NOT NULL PRIMARY KEY,
    root_id TEXT NOT NULL,
    doc_type_id TEXT NOT NULL,
    title TEXT NOT NULL,
    primary_subject TEXT,
    primary_type TEXT,
    primary_label TEXT,
    primary_comment TEXT,
    version_lamport INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE VIRTUAL TABLE fts_documents USING fts5(
    doc_id UNINDEXED,
    root_id UNINDEXED,
    title,
    content,
    tokenize = 'unicode61'
);

CREATE TABLE ld_quads (
    doc_id TEXT NOT NULL,
    subject TEXT NOT NULL,
    predicate TEXT NOT NULL,
    object TEXT NOT NULL,
    graph TEXT NOT NULL DEFAULT '',
    lamport INTEGER NOT NULL,
    PRIMARY KEY (doc_id, subject, predicate, object, graph)
);
CREATE INDEX idx_quads_spo ON ld_quads(subject, predicate, object);
CREATE INDEX idx_quads_ops ON ld_quads(object, predicate, subject);
CREATE INDEX idx_quads_pso ON ld_quads(predicate, subject, object);

CREATE TABLE projection_watermarks (
    entity_id TEXT NOT NULL PRIMARY KEY,
    watermark_lamport INTEGER NOT NULL,
    watermark_hash TEXT NOT NULL,
    projected_at INTEGER NOT NULL
);
```

## Testing Decisions

### What Makes a Good Test
Tests must strictly verify external system behaviors and convergence invariants rather than internal implementation details, private state transitions, or ephemeral serialization encodings. A good test exercises the public API of the headless engine across multi-peer topologies, validating:
1. **Convergence**: Connected peers eventually converge to identical document text, anchor states, and tree hierarchies regardless of operation ordering, network interleaving, or network delays.
2. **Security Invariants**: Unauthorized or revoked peers are deterministically prevented from reading content or injecting mutations, and valid signatures are verified offline.
3. **Intent Preservation**: Concurrent formatting and text insertions respect boundary expansion policies, and selective local undo preserves concurrent co-author edits.
4. **Resilience & Self-Healing**: Nodes recover cleanly from unexpected crashes, and derived projections rebuild accurately from authoritative snapshots.

### Testing Seams
To maximize test fidelity and minimize maintenance friction, testing is consolidated at the highest viable architectural seam:
- **Primary Seam (`LavaEngine` / `LavaPeer` Facade)**: The highest external seam of the headless engine. Multiple headless peer instances are initialized in-process, each backed by an independent `DurableStore`, an ephemeral SQLite projection database, and an in-memory or loopback Kuilt `Loom` transport. Tests issue commands through the public peer API (creating roots, editing rich text, executing local undo, moving nodes, rotating keys) and assert on peer convergence, search query outputs, and quad store query results. This provides end-to-end multi-peer verification through a single unified seam.
- **Secondary Module Seam (`kuilt-ext-*` Contracts)**: Direct contract tests verifying individual extension modules (`kuilt-ext-rich-text`, `kuilt-ext-tree`, `kuilt-ext-identity`, `kuilt-ext-access`, `kuilt-ext-projector`) against synthetic CRDT operation traces and cryptographic edge cases.

### Modules Tested
- `kuilt-ext/kuilt-ext-rich-text`
- `kuilt-ext/kuilt-ext-tree`
- `kuilt-ext/kuilt-ext-identity`
- `kuilt-ext/kuilt-ext-access`
- `kuilt-ext/kuilt-ext-projector`
- `core`

### Prior Art
- **Kuilt Replication & CRDT Suites**: Existing Kuilt test suites including `RoomReplicatorTest`, `QuilterTest`, `MovableTreeTest`, and `EphemeralMapTest`, which demonstrate simulated peer network loops, Lamport sequence verification, and state compaction.
- **Peritext & Loro Test Suites**: Literature benchmarks validating intent preservation across concurrent formatting and character insertion edge cases.
- **SQLDelight In-Memory Verification**: Standard SQLite in-memory test drivers verifying query performance, FTS5 tokenization, and trigger/index consistency.

## Out of Scope

The following capabilities are explicitly excluded from this technical specification:
1. **Desktop and Mobile GUI Components**: Jewel, Nucleus, Compose Multiplatform desktop UI themes, Circuit presenters, and interactive editor rendering views (the specification is strictly confined to the headless core engine).
2. **Camera Hardware Drivers & OS Capture**: Native operating system camera drivers, viewfinder overlays, and platform-specific video capture pipelines for scanning Pairing QR codes.
3. **Centralized Infrastructure**: Hosted user directories, proprietary cloud relay servers, centralized authentication portals, and managed sync backends.
4. **Symmetric NAT Traversal Relays**: Relay-assisted mesh fallbacks for peers behind double-symmetric NATs and corporate firewalls (deferred to a subsequent networking phase).
5. **Local Vector Model Weights & Inference Runtime**: Neural embedding generation model binaries and on-device ML inference execution (the specification defines only the projection storage schema for embedding vectors).
6. **Concurrent Diverging Root Reconciliation**: Automatic semantic reconciliation when multiple peers concurrently publish conflicting, diverging Root creation manifests.

## Further Notes

### Evolutionary Roadmap: Phase 1 (MVP) to Phase 2 (Production)
To deliver immediate practical utility while establishing a robust foundation for long-term production use, rich-text sequence editing and projections follow a phased evolution:
- **Phase 1 (MVP)**:
  - Synchronizes raw CommonMark prose with embedded `{...}` MD-LD annotations over `Fugue<Char>`.
  - Simple character-level undo/redo via `LavaUndoManager`.
  - Incremental string stripping for FTS5 indexing and regex/lexer parsing of MD-LD annotations for Quad Store insertion.
- **Phase 2 (Production)**:
  - Polymorphic `Fugue<RichTextItem<T>>` with paired zero-length control anchors.
  - Paired anchor inversion and multi-peer `deletingPeers` tracking on undo.
  - Direct zero-copy projection from anchor tokens into SQLite FTS5 and Quad Store without reparsing delimiters.
  - Bi-directional projection pipeline translating between in-memory CRDT sequences and CommonMark MD-LD documents for export and import.

### Resource and Battery Optimization
All distributed workflows are explicitly designed to conserve compute, memory, and battery resources on constrained mobile platforms:
- Keystroke projections are debounced at 300ms, preventing transaction thrashing on local flash storage.
- Local undo stacks are bounded at 200 groups to prevent unbounded memory growth.
- Document content replication is lazy by default, transferring heavy CRDT histories only when documents are explicitly opened or pinned.
- Adaptive heartbeats ramp down to 15s pings during inactive background synchronization, waking mobile radios only when active collaboration is occurring.
