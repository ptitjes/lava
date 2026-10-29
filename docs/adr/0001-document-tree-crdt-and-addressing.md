# Document Tree Hierarchy and Addressing Architecture

Lava isolates each Root into its own Kuilt `MovableTree` instance accompanied by a root-level LWW metadata registry, decouples leaf references (`DocRef`) from underlying document CRDT streams, and establishes immutable ID-first canonical URLs (`lava:doc:<docId>`) with dynamic path aliases and multi-target fragment resolution.

## Status

Accepted

## Context

Kuilt provides `MovableTree<V>`, an IEEE TPDS 2021 cycle-free tree CRDT that enforces a single global root (`__root__`) and stores node values immutably upon creation. Lava requires multi-root user spaces, selective peer-to-peer sharing of folder trees, mutable names and icons, and permanent linking across document reorganizations.

## Decisions

1. **Per-Root Tree CRDT Isolation**: Rather than multiplexing all user workspaces under a single monolithic `MovableTree`, each Root constitutes an independent CRDT and replication room. This enforces cryptographic and transport isolation, prevents metadata leakage, and scopes move-log causal history.
2. **Decoupled Structural Topology, LWW Node Kinds, and Metadata**: `MovableTree` manages only pure topological node identity and parentage. Mutable attributes (folder names, display titles, ordering metadata) reside in a companion root-level `LWWMap<NodeId, NodeMetadata>` CRDT, and node kinds (`Folder`, `DocRef`, `DocAlias`) reside in a monotonic LWW registry (`LWWMap<NodeId, K>`) inside `TreeState<K, M>`, eliminating tree move-log churn during renames and ensuring alias relinking and node deletions (via `MovableTree.TRASH_ID` tombstones) converge monotonically under `Quilted.piece`. Every `TreeState` and `ReplicatedTree` mutation satisfies the Delta-Mutator Law via `EditResult<TreeState<K, M>, R>` and emits minimal delta `Patch<TreeState<K, M>>` updates over reactive `StateFlow`/`SharedFlow` streams.
3. **Lightweight DocRef Leaves**: Leaves in `MovableTree` store `DocRef(docId, docTypeId)` pointers rather than embedding document CRDTs. Peers synchronize directory hierarchies instantaneously, downloading heavy rich-text CRDT streams on-demand.
4. **Immutable Canonical URLs & Dynamic Path Aliases**: Inbound links and cross-references resolve permanently against immutable document IDs via `lava:doc:<docId>` (or `lava:<userId>/doc/<docId>`). Path-based URLs (`lava:<userId>/<root>/<path>`) function as human-readable aliases resolved dynamically against the tree index.
5. **Cross-Root Relocation**: Moving a document between distinct Roots executes an atomic unlink in the source Root and link in the destination Root, preserving the document's immutable `DocId` and editing history. Secondary references within a tree use explicit `DocAlias` nodes to uphold single-parent tree invariants.
6. **Multi-Target Fragment Resolution**: URLs with fragments (`<docid>#<fragment>`) resolve deterministically in priority order: first against Linked Data entity IRIs/anchors, second against CommonMark heading slugs, and third against CRDT span/Fugue anchor identifiers.
