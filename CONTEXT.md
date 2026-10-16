# Lava Domain Context

Lava is a local-first, peer-to-peer knowledge and document collaboration system combining CRDT-driven rich-text editing, hierarchical document tree organization, and Linked Data semantic graph projections.

## Language

**Root**:
A top-level organizational and peer-to-peer replication boundary containing a single `MovableTree` CRDT hierarchy and its companion node metadata registry.
_Avoid_: Workspace, vault, repository

**Tree Node**:
A structural position within a Root's hierarchy, representing either an interior Folder, a leaf DocRef, or a secondary DocAlias.
_Avoid_: File, directory entry, vertex

**Folder**:
An interior Tree Node that contains other Tree Nodes and defines hierarchical categorization.
_Avoid_: Directory, collection, category

**DocRef**:
A leaf Tree Node referencing a distinct Document by its immutable DocId and DocTypeId without embedding the document's content.
_Avoid_: File leaf, document pointer, item

**DocAlias**:
A non-canonical leaf Tree Node referencing an existing Document located elsewhere, preserving single-parent tree invariants without DAG cycles.
_Avoid_: Symlink, shortcut, soft link

**DocId**:
The globally unique, immutable identifier for a Document, serving as its permanent link target across reorganizations.
_Avoid_: Document UUID, doc key

**DocTypeId**:
The semantic URN specifying a Document's data model and compatible editor plugins (e.g., `lava:type:markdown-ld`, `lava:type:canvas`).
_Avoid_: File extension, MIME type, doc kind

**Canonical URL**:
An immutable URI of the form `lava:doc:<docId>` that resolves deterministically to a document regardless of moves, renames, or path adjustments.
_Avoid_: File path, permanent link, doc locator

**Path Alias**:
A human-friendly, hierarchical URI of the form `lava:<userId>/<root>/<path>` dynamically resolved against the active tree index.
_Avoid_: File URL, path link, slug

**Fragment**:
A sub-document target in `<docid>#<fragment>` resolved in deterministic priority order across Linked Data entity IRIs, heading slugs, or CRDT span anchor identifiers.
_Avoid_: Hash tag, sub-anchor, section ref

**User Master Identity**:
The permanent, root cryptographic identity of a user represented by a long-lived Ed25519 public key.
_Avoid_: Account name, username, user UUID

**Device Key**:
A local cryptographic keypair generated and held exclusively by a single physical device for signing and encryption.
_Avoid_: User key, session token, client secret

**Device Certificate**:
A cryptographic attestation signed by the User Master Identity delegating authoring and replication authority to a specific Device Key.
_Avoid_: API token, bearer token, auth header

**Peer Keyring**:
A local, decentralized registry of trusted user master public keys and verified contact cards stored on each peer.
_Avoid_: User directory, contacts database, address book

**Pairing QR**:
An ephemeral, high-utility QR code containing a short-lived rendezvous token and public key used to enroll secondary devices.
_Avoid_: Login barcode, auth code, sync link
