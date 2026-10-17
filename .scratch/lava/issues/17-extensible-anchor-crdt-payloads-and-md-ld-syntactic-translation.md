# 17: Extensible Anchor CRDT Payloads and MD-LD Syntactic Translation

**What to build:** Authors can annotate prose with Linked Data semantics (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`), import and export standard CommonMark MD-LD files, and merge concurrent attribute edits deterministically using native CRDT payload logic.

**Blocked by:** 16: Polymorphic RichText Sequence and Intent-Preserving Anchors

**Status:** ready-for-agent

- [ ] Anchor payload type `T` supports CRDT merge semantics, allowing concurrent edits to anchor attributes to merge deterministically rather than relying on Last-Write-Wins overwrites.
- [ ] MD-LD parser in `core` translates CommonMark prose containing `{...}` blocks into `RichTextItem` character sequences and paired anchor payloads.
- [ ] MD-LD serializer exports `RichText` sequences back into valid CommonMark MD-LD text files for interoperability with external tools.
- [ ] Bidirectional round-trip tests confirm that importing, editing, and exporting MD-LD documents preserves all text and semantic annotations without loss.
