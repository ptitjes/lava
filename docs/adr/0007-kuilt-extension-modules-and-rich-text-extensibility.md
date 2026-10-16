# Kuilt Extension Modules and Dual-CRDT Rich-Text Extensibility Architecture

Lava organizes its underlying distributed collaboration primitives into five standalone, deep extension modules located under `kuilt-ext/` prefixed with `kuilt-ext-*`. In particular, `kuilt-ext-rich-text` adopts a dual-CRDT architecture parameterizable as `RichText<T>` where Fugue sequence tracks anchor topology and the anchor payload `T` can resolve concurrent edits via native CRDT merge mechanics.

## Status

Accepted

## Context

Lava's core technical specifications (Issues 01 through 07) resolve complex distributed mechanics across rich-text sequence editing, hierarchical tree replication, cryptographic identity and pairing, session topology, access control, storage projections, and collaborative undo/redo. 

To maximize net architectural utility, enhance reusability across Kuilt applications, and avoid shallow pass-through layers, these capabilities must be decomposed into deep, domain-agnostic modules independent of Lava's specific data formats (Markdown-LD, `lava:doc:` canonical URIs, and SQLite schemas). Furthermore, rich-text anchors must be extensible from the start so that Lava can attach typed Linked Data annotations (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`) without altering core sequence CRDT logic.

## Decisions

1. **Uniform Module Suite under `kuilt-ext/`**:
   All reusable Kuilt extension modules reside in the `kuilt-ext/` directory and follow the uniform naming prefix `kuilt-ext-*`:
   - `kuilt-ext/kuilt-ext-rich-text`: Sequence CRDT with paired anchors, intent preservation, dual indexing, collaborative undo/redo, and extensible payloads.
   - `kuilt-ext/kuilt-ext-tree`: Hierarchical tree CRDT wrapping `MovableTree` with companion node metadata, cycle-safe moves, and stable node identifiers.
   - `kuilt-ext/kuilt-ext-identity`: Cryptographic device key hierarchy (Ed25519/X25519), delegation certificates, ephemeral QR-code pairing protocol, and peer keyring.
   - `kuilt-ext/kuilt-ext-access`: Replicated access policy CRDT, pairwise X25519 encrypted key boxes, and lazy epoch ratcheting for forward secrecy.
   - `kuilt-ext/kuilt-ext-projector`: Generic asynchronous debounced event projection pipeline with causal watermark tracking and an abstract `ProjectionSink` interface.

2. **Domain Boundary Retention in `core`**:
   - **Session and Transport Coordination**: Retained directly in `core`. Kuilt's native `kuilt-session` already provides `Room`, `RoomReplicator`, `EphemeralMapTracker`, and `ElectionLobby`. Lava's additions (hierarchical channel naming `lava:root:...` / `lava:doc:...`, eager tree replication, and lazy document sync with pinning) are Lava-specific domain policies that do not warrant a shallow wrapper module.
   - **Secondary Projection Sinks**: Retained in `core`. Concrete database engines (SQLite/SQLDelight, FTS5 virtual tables, MD-LD quad store) implement `kuilt-ext-projector`'s `ProjectionSink` interface without polluting generic modules with relational dependencies.
   - **Markdown-LD Syntactic Translation**: Retained in `core`. Translates between CommonMark MD-LD text syntax and `kuilt-ext-rich-text` element sequences.

3. **Unified `Document<S>`, `EditResult<S, R>`, and Dual-CRDT Architecture for `kuilt-ext-rich-text` (`Text` & `RichText<T>`)**:
   - Pure CRDT mutators on `TextCrdt`, `RichTextCrdt<T>`, and `TreeState<K, M>` return a unified `EditResult<S, R>(val state: S, val patch: Patch<S>, val value: R)` satisfying the Delta-Mutator Law (`priorState.piece(patch.delta) == state`).
   - Stateful collaborative sequences `Text` (`Document<TextCrdt>`) and `RichText<T>` (`Document<RichTextCrdt<T>>`) extend a shared `Document<S : Quilted<S>>` base class in `kuilt-ext-rich-text` that manages `stateFlow: StateFlow<S>`, `patches: SharedFlow<Patch<S>>` (for local delta replication), `mutations: SharedFlow<S>` (for both local edits and remote `piece`/`applyPatch` merges), and a shared `UndoManager<S, E>`.
   - `Document<S>`, `Text`, and `RichText<T>` expose only visible character coordinates (`0..length`) and `SpanId` at the document editing boundary, keeping `FugueId` strictly encapsulated inside the pure CRDT layer (`TextCrdt` / `RichTextCrdt<T>`) and `UndoManager` entries.
   - `ReplicatedTree<K, M>` in `kuilt-ext-tree` mirrors `Document<S>` by exposing the same reactive triple (`stateFlow: StateFlow<TreeState<K, M>>`, `patches: SharedFlow<Patch<TreeState<K, M>>>`, `mutations: SharedFlow<TreeState<K, M>>`).
   - `RichText<T>` is generic over payload type `T : Quilted<T>`:
     - **Fugue Sequence Layer**: Manages text characters, topological anchor positions, Peritext boundary expansion rules (`ExpandBehavior.None` for entities vs `ExpandBehavior.Both` for formatting), and selective local inverse operations for undo/redo.
     - **Payload CRDT Layer**: Concurrent edits to an anchor's payload merge deterministically using `T`'s native `Quilted.piece` mechanics rather than losing attributes through simple Last-Write-Wins overwrites.
     - Lava leverages this extensibility to attach typed Linked Data annotations as CRDT payloads on anchors.

4. **Deep Module Interfaces & Decoupling**:
   Each `kuilt-ext-*` module exposes a minimal, cohesive public API while encapsulating high internal distributed complexity (Lamport sequencing, cryptographic handshakes, Merkle anti-entropy, and causal watermark tracking). None of the extension modules have dependencies on `core` or Lava domain concepts.
