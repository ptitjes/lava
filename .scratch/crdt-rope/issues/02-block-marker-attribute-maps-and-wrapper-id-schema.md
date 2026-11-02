# 02: BlockMarker, BlockAttributeMap, and Compound WrapperId Block Schema

**What to build:** Extend the rich-text CRDT sequence item and attribute schema with zero-length `RichTextItem.BlockMarker`, lattice-merging `BlockAttributeMap<B : Quilted<B>>` keyed by `BlockId`, and compound block attributes (`BlockKind`, `BlockWrapper`, and `WrapperId`) implementing the contiguous equivalence-class rule so multi-paragraph blockquotes, callouts, and list items never produce orphaned blocks when preceding blocks are deleted or unwrapped.

**Blocked by:** 01: Generic MetricBTree and Rope/Editor Coordinate Contracts

**Status:** ready-for-agent

- [ ] `RichTextItem.BlockMarker` is added as a zero-length sequence item alongside `RichTextItem.Text` and `RichTextItem.Anchor`, with compact CBOR serialization and backward-compatible test coverage.
- [ ] `BlockAttributeMap<B : Quilted<B>>` (or a shared generic `AttributeMap<K, V : Quilted<V>>` backing both `BlockAttributeMap` and `SpanAttributeMap`) merges concurrent updates per `BlockId` via `Quilted.piece`, supports `removeAll(keys)` for causal GC compaction, and provides `NoBlock : Quilted<NoBlock>` for span-only consumers.
- [ ] Compound block attribute models (`WrapperId`, `BlockKind`, `BlockWrapper` for `Blockquote`, `Callout`, and `ListItem`, and `BlockAttributes : Quilted<BlockAttributes>`) are implemented with deterministic LWW/semilattice `piece` resolution and CBOR serialization.
- [ ] A contiguous equivalence-class projection helper determines whether each block's wrapper at depth $d$ opens a new container or continues the immediately preceding visible block's container strictly by comparing `wrappers[d].id`, with tests covering orphaned first blocks (deleted or converted to heading) and interrupted middle blocks (un-indented middle paragraph).
