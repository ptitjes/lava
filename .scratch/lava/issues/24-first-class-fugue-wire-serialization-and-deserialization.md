# 24: First-Class Fugue Wire Serialization and Deserialization

**What to build:** Document sequence CRDTs utilize Kuilt's first-class `Fugue.wireSerializer` and `Fugue.opSerializer` for deterministic binary CBOR encoding, replacing lossy string representations with compact, round-trippable serialization for storage in the Durable Store and network transmission.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `DocumentSequence` and rich text data models encode and decode complete `Fugue` sequences and discrete `FugueOp` mutation operations using `Fugue.wireSerializer` and `Fugue.opSerializer`.
- [x] Saving and loading document states to and from `DurableStore` preserves full CRDT provenance (including `FugueId`, Lamport timestamps, replica identifiers, origin anchors, and tombstone positions) with zero data loss.
- [x] The lossy `toString()` formatting placeholder in document synchronization paths is completely eliminated in favor of deterministic binary serialization.
- [x] Round-trip serialization tests verify that arbitrary `Fugue` sequences containing interleaved insertions, concurrent deletions, and span anchors restore exact internal sequence topology and visible character output.

## Resolution

### Summary of Changes
- Integrated Kuilt's first-class `Fugue.wireSerializer` and `Fugue.opSerializer` with `kotlinx-serialization-cbor` to provide deterministic binary serialization for sequence CRDTs.
- Created `RichTextItemSerializer` and added companion and instance wire/op serialization methods (`wireSerializer`, `opSerializer`, `encode`, `decode`, `encodeOp`, `decodeOp`, `apply`, `fromBytes`) to `RichTextItem` and `RichText`.
- Replaced the placeholder `fugue.toString()` in `DocumentSequence.save` and empty initialization in `DocumentSequence.load` with CBOR encoding and decoding of `Fugue<Char>`, fully preserving CRDT provenance (`FugueId`, Lamport clocks, replica identifiers, origin anchors, and tombstone positions) in `DurableStore`.
- Updated `DocumentReplicator` to broadcast and process deterministic binary frames with `TAG_FULL` and `TAG_OP` prefixes, eliminating the lossy `toString()` formatting placeholder in network synchronization.
- Authored extensive round-trip serialization tests in `RichTextTest` and `DocumentSequenceTest` verifying that arbitrary sequences with interleaved inserts, concurrent deletes, and span anchors restore exact internal sequence topology and visible character output.

### Key Files Touched
- `kuilt-ext/kuilt-ext-rich-text/src/RichText.kt`: Implemented `RichTextItemSerializer`, annotated anchor types, and added wire/op serialization helpers to `RichText`.
- `kuilt-ext/kuilt-ext-rich-text/test/RichTextTest.kt`: Added comprehensive round-trip serialization test suite covering complete sequences, interleaved inserts/deletes, span anchors, and discrete mutation operations.
- `core/src/DocumentSequence.kt`: Added wire and op binary serialization helpers and updated `save` and `load` for zero-data-loss persistence in `DurableStore`.
- `core/src/DocumentReplicator.kt`: Eliminated `toString()` synchronization in favor of binary full-state and op replication over `Room`.
- `core/test/DocumentSequenceTest.kt`: Added unit and integration tests verifying provenance preservation in `DurableStore`, wire/op codecs, and binary network replication.
- `libs.versions.toml`, `core/module.yaml`, `kuilt-ext/kuilt-ext-rich-text/module.yaml`: Added `kotlinx-serialization-cbor` dependency.

### Verification Evidence
- Command: `./kotlin test -p jvm`
- Result: All test suites passed without regressions across all modules.
