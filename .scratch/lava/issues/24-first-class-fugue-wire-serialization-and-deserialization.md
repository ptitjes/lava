# 24: First-Class Fugue Wire Serialization and Deserialization

**What to build:** Document sequence CRDTs utilize Kuilt's first-class `Fugue.wireSerializer` and `Fugue.opSerializer` for deterministic binary CBOR encoding, replacing lossy string representations with compact, round-trippable serialization for storage in the Durable Store and network transmission.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `DocumentSequence` and rich text data models encode and decode complete `Fugue` sequences and discrete `FugueOp` mutation operations using `Fugue.wireSerializer` and `Fugue.opSerializer`.
- [ ] Saving and loading document states to and from `DurableStore` preserves full CRDT provenance (including `FugueId`, Lamport timestamps, replica identifiers, origin anchors, and tombstone positions) with zero data loss.
- [ ] The lossy `toString()` formatting placeholder in document synchronization paths is completely eliminated in favor of deterministic binary serialization.
- [ ] Round-trip serialization tests verify that arbitrary `Fugue` sequences containing interleaved insertions, concurrent deletions, and span anchors restore exact internal sequence topology and visible character output.
