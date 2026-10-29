# Collaborative Undo/Redo Model for Rich-Text and Linked Data Spans

Lava establishes a selective local undo/redo architecture over Kuilt's `Fugue` sequence CRDT that generates forward-moving inverse operations for text mutations and paired zero-length anchors, preserving concurrent peer edits and protecting Linked Data entity boundaries.

## Status

Accepted

## Context

Collaborative editing across peer-to-peer networks invalidates traditional state rollback models. Popping a historical snapshot or reverting a document to an earlier global state erases concurrent contributions made by other peers, destroying collaborative trust and data integrity. Furthermore, Lava's document model integrates prose text with zero-length `Anchor` pairs for rich-text formatting and Linked Data (MD-LD) semantic statements (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`). Reverting formatting or semantic spans without carefully structured inverse semantics risks interleaving anomalies, accidental revocation of co-author text, and corruption of entity boundaries.

## Decisions

1. **Selective Local Inversion (Forward-Moving CRDT Operations)**:
   Undo and redo never roll back CRDT state. Instead, executing an undo command synthesizes a new, forward-moving CRDT operation that inverts the effect of a designated past local action. The inverse operation is integrated into the local `Fugue` sequence tree and broadcast to peers as a standard update, preserving all concurrent peer edits.
2. **Local Undo Scope by Default**:
   Each peer maintains an independent, bounded `UndoStack` containing only operations originating from that peer's local authoring session. Invoking undo (`Cmd+Z` / `Ctrl+Z`) inverts only the user's own contributions, leaving concurrent modifications by remote collaborators within the same paragraph completely intact.
3. **Fugue Topological Text Inversion and Multi-Peer Tombstone Tracking**:
   - Reverting a text insertion emits a `Delete(id)` operation marking the target node as tombstoned.
   - Reverting a text deletion emits an `Undelete(id)` operation that revives the tombstone. Because Fugue retains immutable `leftOrigin` and `rightOrigin` references, the revived character re-occupies its exact topological slot without interleaving anomalies.
   - To prevent an undo from reviving characters that were also intentionally deleted by a collaborator, deletion state tracks the set of deleting peers (`deletingPeers`). An element is visible if and only if `deletingPeers` is empty.
4. **Anchor Inversion & Overlapping Span Resolution**:
   - Applying formatting inserts paired `StartAnchor` and `EndAnchor` tokens sharing an `opId`. Reverting formatting emits a `DeleteAnchor(opId)` operation that tombstones both anchors.
   - Tombstoned anchors are ignored by the projection and rendering pipeline, cleanly removing the applied style without affecting enclosed text or concurrent formatting applied by other peers.
   - Conflicting attribute values on overlapping spans resolve via Last-Write-Wins (LWW) on `(lamport, peerId)`. If a winning anchor is undone, the underlying style with the next-highest Lamport timestamp automatically reactivates.
5. **Entity Boundary Protection (`ExpandBehavior.None`) and Atomic Grouping**:
   - All Linked Data annotations maintain strict `ExpandBehavior.None`, ensuring adjacent characters inserted concurrently never expand the semantic entity.
   - Reverting an entity annotation tombstones its semantic anchors while leaving the underlying text carrier intact, retracting emitted RDF quads without corrupting prose.
   - Compound actions (e.g. pasting or inserting an annotated entity) are bound into an atomic `UndoGroup`, ensuring prose and bounding anchors revert together. Empty zero-length semantic spans emit no RDF quads to the Quad Store.
6. **Generic `UndoManager<S, E>`, Transactional Keystroke Coalescing & Stack Pruning**:
   - Undo/redo state management is factored into a generic `UndoManager<S, E>` in `kuilt-ext-rich-text` shared by both `Text` (`Document<TextCrdt>`) and `RichText<T>` (`Document<RichTextCrdt<T>>`).
   - Keystrokes coalesce into an `UndoGroup` based on a 750ms inactivity window (`coalesceWindowMs`), operation type transitions (typing vs deleting vs formatting), punctuation boundaries, and caret jumps.
   - The `UndoStack` is capped at a maximum of 200 groups to prevent unbounded memory growth on mobile peers. Local non-undo edits clear the `RedoStack`.
