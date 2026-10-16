# Document Tree Organization and Addressing Scheme

Type: grilling
Status: closed
Blocked by: 

## Question

How should Lava map multi-root document hierarchies, movable tree nodes, and leaves (doc IDs, doctype IDs) onto Kuilt's `MovableTree` CRDT, and how should canonical document URLs (`lava:<userid>/.../name`) and fragment links (`<docid>#<fragment>`) be resolved?

## Resolution

Through structured design interrogation, the document tree topology, metadata management, and addressing mechanics are resolved as follows:

1. **Per-Root CRDT Isolation**: Each top-level Root (e.g., personal folders, group-shared workspaces) instantiates an isolated Kuilt `MovableTree` CRDT. This preserves clean P2P replication boundaries, prevents unauthorized peers from observing unshared move-logs, and allows granular access control without composite tree filtering.
2. **Decoupled Node Metadata**: `MovableTree` tracks pure structural topology (`NodeId` and node type: `Folder`, `DocRef`, or `DocAlias`). Mutable metadata such as folder names, titles, icons, and display ordering are stored in a companion root-level `LWWMap<NodeId, NodeMetadata>` CRDT. This avoids node recreation upon rename and prevents move-log bloat.
3. **Decoupled DocRef Leaves**: Leaves in `MovableTree` hold lightweight `DocRef(docId, docTypeId)` pointers rather than embedded document contents. Peers can instantly synchronize directory structures, deferring heavy rich-text CRDT downloads until documents are opened.
4. **Immutable Canonical Addressing**: Canonical document links use immutable IDs (`lava:doc:<docId>` or `lava:<userId>/doc/<docId>`), ensuring links never break when documents are moved or renamed. Path-based URIs (`lava:<userId>/<root>/<path>`) function as human-readable aliases resolved dynamically via the tree index.
5. **Cross-Root Relocation & Aliasing**: Moving a document across Roots executes an atomic unlink in the source Root and link in the destination Root, retaining the document's immutable `DocId` and CRDT history. Documents appearing in multiple folders within a root use explicit `DocAlias` nodes, strictly maintaining single-parent tree invariants.
6. **Multi-Target Fragment Resolution**: In `<docid>#<fragment>`, fragment identifiers resolve in deterministic priority order:
   - First, against Linked Data entity IRIs/anchors (e.g., `#person-alice`)
   - Second, against CommonMark heading slugs (e.g., `#system-architecture`)
   - Third, against CRDT span/Fugue anchor identifiers for precise collaborative text cursors.

Domain concepts and architectural decisions are formalized in `CONTEXT.md` and `docs/adr/0001-document-tree-crdt-and-addressing.md`.
