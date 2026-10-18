# 27: Decouple RichText Formatting into Dual-CRDT Architecture

**What to build:** Rich-text document sequences decouple character topology from style formatting by storing zero-length structural anchors in `Fugue` and span formatting attributes in a companion `LWWMap` CRDT, preventing anchor deletion/re-insertion cycles and duplicate anchor collisions during concurrent style edits.

**Blocked by:** 23: Adopt Quilted Interface for CRDT State Models, 24: First-Class Fugue Wire Serialization and Deserialization

**Status:** resolved

- [x] `Fugue` sequence items represent immutable structural positions (characters, span start anchors, span end anchors) without embedded mutable style payloads.
- [x] Span formatting payloads, style attributes, and Linked Data annotations are maintained in a companion `LWWMap<String, Payload>` attribute CRDT keyed by unique span ID.
- [x] Modifying the formatting or attributes of an existing span updates the companion `LWWMap` without tombstoning, deleting, or re-inserting anchors in the `Fugue` sequence.
- [x] Concurrent updates to the same span's formatting attributes merge deterministically according to semilattice / LWW rules without duplicating span markers.
- [x] The composite document state combines `Fugue` sequence topology and `LWWMap` span attributes as a single `Quilted` entity that replicates atomically over `RoomReplicator`.
- [x] Multi-peer tests verify that concurrent text editing and overlapping formatting changes converge without corrupted span boundaries or orphaned anchors.

## Resolution

### Summary of Changes
- Decoupled `RichTextItem.Anchor` to represent immutable zero-length structural positions without embedded style payloads.
- Added companion `LWWMap<String, T>` attribute CRDT inside `RichTextState<T>` to maintain span formatting payloads and Linked Data annotations keyed by span ID.
- Implemented `RichTextState<T>` as a composite join-semilattice conforming to Kuilt's native `Quilted` interface, serializable via deterministic binary CBOR.
- Implemented `RichTextReplicator<T>` to replicate composite rich-text documents over Kuilt `RoomReplicator` on channel `"lava:doc:<docId>:content"`.
- Updated `MDLDSerializer`, `MDLDParser`, and `FragmentResolver` to query payloads from companion span attributes.
- Authored comprehensive test suites in `RichTextTest`, `RichTextReplicatorTest`, and `MultiPeerQuiltedConvergenceTest` verifying CRDT semilattice properties, boundary expansion, and multi-peer convergence without anchor duplication.

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Dual-CRDT rich-text sequence combining Fugue and companion LWWMap attributes in `RichTextState`.
- `core/src/RichTextReplicator.kt`: P2P replication over Room using RoomReplicator and Content Channel binding.
- `core/src/MDLDSerializer.kt`: Serializer querying span payloads from companion attributes.
- `core/src/FragmentResolver.kt`: Resolution querying span payloads from companion attributes.
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: Unit tests for dual-CRDT semilattice properties, indexing, and multi-peer convergence.
- `core/test/RichTextReplicatorTest.kt`: Multi-peer atomic replication tests for RichTextReplicator.
- `core/test/MultiPeerQuiltedConvergenceTest.kt`: Integration tests verifying cross-CRDT multi-peer convergence across tree hierarchy, metadata, and rich text.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed without regressions across all modules.
