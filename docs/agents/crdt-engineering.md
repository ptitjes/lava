# CRDT & Architecture Guidelines

Engineering standards and safety invariants for implementing Kuilt extension modules and CRDT coordination.

## Architectural Boundaries & Domain Isolation

Lava enforces strict separation between domain-agnostic Kuilt extensions and the domain-specific application engine:

```
┌────────────────────────────────────────────────────────┐
│                        core                            │
│  - Engine facade (LavaEngine)                          │
│  - Session and transport routing ("lava:root:...")     │
│  - SQLite SQLDelight projections (FTS5, Quads, Trees)  │
│  - Markdown-LD syntax translation                      │
└──────────────────────────┬─────────────────────────────┘
                           │ depends on
                           ▼
┌────────────────────────────────────────────────────────┐
│                   kuilt-ext/*                          │
│  - kuilt-ext-tree: Replicated hierarchy & metadata    │
│  - kuilt-ext-rich-text: Fugue sequence, paired anchors │
│  - kuilt-ext-identity: Keypairs, certs, QR pairing     │
│  - kuilt-ext-access: Replicated policy, key boxes      │
│  - kuilt-ext-projector: Watermark-tracked pipeline     │
└────────────────────────────────────────────────────────┘
```

### Domain Isolation Rules
1. **Pure Extensions**: Modules under `kuilt-ext/` must remain reusable across any Kuilt application. They must never import or reference `core` packages, Lava domain entities, canonical URIs (`lava:doc:...`), or UI components.
2. **Domain Facade**: All Lava-specific lifecycle coordination, channel name generation, and schema projections belong exclusively in `core`.

---

## Core CRDT Safety Invariants

### 1. Causality & Logical Time
- **Lamport Timestamps**: Use Lamport clocks and Kuilt `PeerId` for causal ordering and deterministic tie-breaking.
- **No Wall Clocks**: Wall-clock timestamps (`System.currentTimeMillis()`) must never be used to establish causal precedence or resolve concurrent edit conflicts.

### 2. Dual-CRDT Model
- **Sequence Topology**: Governed by `Fugue<RichTextItem<T>>`, which orders character tokens and zero-length control anchors in a single tree.
- **Anchor Payload Merging**: When anchor attributes change concurrently, resolve mutations using the payload's native CRDT merge logic rather than blunt Last-Write-Wins overwriting.

### 3. Paired Zero-Length Anchors
- **Strict Pairing**: Formatting styles and Linked Data annotations must use paired start and end anchors (`AnchorStart`, `AnchorEnd`) with identical span identifiers.
- **Anchor Tombstones**: Deleting a formatting style or semantic assertion tombstones the bounding anchors while leaving the enclosed text topology intact.
- **Non-Expanding Boundaries**: Characters inserted by collaborators immediately adjacent to a semantic entity boundary must stay outside the anchor span to protect RDF assertions.

### 4. Selective Collaborative Undo/Redo
- **Forward-Moving Inverses**: Undo/redo operations must synthesize forward-moving inverse CRDT mutations. Never roll back or mutate CRDT history in place.
- **Multi-Peer Deletion Tracking**: Reviving a deleted character requires all peers who concurrently deleted it to undo their deletion before the character becomes visible.

---

## Authoritative References

- **Domain Terminology**: [`CONTEXT.md`](../../CONTEXT.md) — Consult before naming classes or APIs.
- **Kuilt Library APIs**: [`libraries.md`](libraries.md) — Inspect Kuilt CRDT data structures, Fugue, and session signatures via Kotlin Lib MCP.
- **Rich Text & Anchors**: [`docs/adr/0001-document-tree-crdt-and-addressing.md`](../adr/0001-document-tree-crdt-and-addressing.md), [`docs/adr/0006-collaborative-rich-text-undo-redo-model.md`](../adr/0006-collaborative-rich-text-undo-redo-model.md).
- **Extension Architecture**: [`docs/adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md`](../adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md).
