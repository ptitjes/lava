# 02: BlockMarker, BlockAttributeMap, and Compound WrapperId Block Schema

**What to build:** Extend the rich-text CRDT sequence item and attribute schema with zero-length `RichTextItem.BlockMarker`, lattice-merging `BlockAttributeMap<B : Quilted<B>>` keyed by `BlockId`, and compound block attributes (`BlockKind`, `BlockWrapper`, and `WrapperId`) implementing the contiguous equivalence-class rule so multi-paragraph blockquotes, callouts, and list items never produce orphaned blocks when preceding blocks are deleted or unwrapped.

**Blocked by:** 01: Generic MetricBTree and Rope/Editor Coordinate Contracts

**Status:** resolved

- [x] `RichTextItem.BlockMarker` is added as a zero-length sequence item alongside `RichTextItem.Text` and `RichTextItem.Anchor`, with compact CBOR serialization and backward-compatible test coverage.
- [x] `BlockAttributeMap<B : Quilted<B>>` (or a shared generic `AttributeMap<K, V : Quilted<V>>` backing both `BlockAttributeMap` and `SpanAttributeMap`) merges concurrent updates per `BlockId` via `Quilted.piece`, supports `removeAll(keys)` for causal GC compaction, and provides `NoBlock : Quilted<NoBlock>` for span-only consumers.
- [x] Compound block attribute models (`WrapperId`, `BlockKind`, `BlockWrapper` for `Blockquote`, `Callout`, and `ListItem`, and `BlockAttributes : Quilted<BlockAttributes>`) are implemented with deterministic LWW/semilattice `piece` resolution and CBOR serialization.
- [x] A contiguous equivalence-class projection helper determines whether each block's wrapper at depth $d$ opens a new container or continues the immediately preceding visible block's container strictly by comparing `wrappers[d].id`, with tests covering orphaned first blocks (deleted or converted to heading) and interrupted middle blocks (un-indented middle paragraph).

## Resolution

### Summary of Changes
- Added zero-length `RichTextItem.BlockMarker` with compact `@SerialName("b")` CBOR serialization and backward-compatible legacy CBOR deserialization, and updated `RichTextCrdt` to step past active `BlockMarker`s after `\n`.
- Implemented generic `AttributeMap<K, V : Quilted<V>>` and `BlockAttributeMap<B : Quilted<B>>` (with `SpanAttributeMap<T : Quilted<T>>` delegating to `AttributeMap`), supporting per-key `Quilted.piece` merges, `removeAll(keys)` / `purge(keys)` for causal GC compaction, and `NoBlock : Quilted<NoBlock>` for span-only consumers.
- Implemented compound block attribute models (`WrapperId`, `BlockListKind`, `BlockCalloutKind`, `BlockKind`, `BlockWrapper` for `Blockquote`, `Callout`, and `ListItem`, and `BlockAttributes : Quilted<BlockAttributes>`) with deterministic LWW/semilattice `piece` resolution and CBOR serialization.
- Implemented `WrapperProjection` (`WrapperStepProjection`, `BlockWrapperProjection`, `continuesAtDepth`, `opensNewContainerAtDepth`, `projectBlock`, `project`, `projectRanges`, and `rebindTrailingContiguousWrappers`) implementing the contiguous equivalence-class rule by comparing `wrappers[d].id`.

### Key Files Touched
- `core/src/crdt/span/SpanRange.kt`: Added `RichTextItem.BlockMarker`.
- `core/src/crdt/AttributeMap.kt`: Implemented generic `AttributeMap<K, V>` and `NoBlock`.
- `core/src/crdt/block/BlockAttributeMap.kt`: Implemented `BlockAttributeMap<B>` keyed by `BlockId`.
- `core/src/crdt/span/SpanAttributeMap.kt`: Backed `SpanAttributeMap<T>` with `AttributeMap<SpanId, T>` and added `removeAll`.
- `core/src/crdt/block/BlockSchema.kt`: Implemented `WrapperId`, `BlockKind`, `BlockWrapper`, `BlockAttributes`, and `WrapperProjection`.
- `core/src/crdt/LWWRegister.kt`: Added deterministic tie-breaking on identical `(lamport, replicaId)` stamps.
- `core/test/crdt/block/BlockMarkerAndSchemaTest.kt`: Added unit and serialization tests for `BlockMarker`, `AttributeMap`, `BlockAttributeMap`, `NoBlock`, `BlockAttributes`, and `WrapperProjection`.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core -p jvm && TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
- Result: All test suites passed without regressions (451 `core` tests and 90 `shared` tests).
