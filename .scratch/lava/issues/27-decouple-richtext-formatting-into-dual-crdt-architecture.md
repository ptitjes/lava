# 27: Decouple RichText Formatting into Dual-CRDT Architecture

**What to build:** Rich-text document sequences decouple character topology from style formatting by storing zero-length structural anchors in `Fugue` and span formatting attributes in a companion `LWWMap` CRDT, preventing anchor deletion/re-insertion cycles and duplicate anchor collisions during concurrent style edits.

**Blocked by:** 23: Adopt Quilted Interface for CRDT State Models, 24: First-Class Fugue Wire Serialization and Deserialization

**Status:** ready-for-agent

- [ ] `Fugue` sequence items represent immutable structural positions (characters, span start anchors, span end anchors) without embedded mutable style payloads.
- [ ] Span formatting payloads, style attributes, and Linked Data annotations are maintained in a companion `LWWMap<String, Payload>` attribute CRDT keyed by unique span ID.
- [ ] Modifying the formatting or attributes of an existing span updates the companion `LWWMap` without tombstoning, deleting, or re-inserting anchors in the `Fugue` sequence.
- [ ] Concurrent updates to the same span's formatting attributes merge deterministically according to semilattice / LWW rules without duplicating span markers.
- [ ] The composite document state combines `Fugue` sequence topology and `LWWMap` span attributes as a single `Quilted` entity that replicates atomically over `RoomReplicator`.
- [ ] Multi-peer tests verify that concurrent text editing and overlapping formatting changes converge without corrupted span boundaries or orphaned anchors.
