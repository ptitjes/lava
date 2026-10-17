# 16: Polymorphic RichText Sequence and Intent-Preserving Anchors

**What to build:** Writers can format text (bold, italic) and attach entity annotations without syntax delimiter corruption during concurrent editing, with formatting expanding naturally to new typing while entity boundaries remain strictly non-expanding.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room

**Status:** ready-for-agent

- [ ] `kuilt-ext-rich-text` implements polymorphic `RichText<T>` over `Fugue<RichTextItem<T>>` with text characters and paired zero-length `StartAnchor` and `EndAnchor` tokens.
- [ ] Peritext boundary expansion rules are enforced: formatting styles (`bold`, `italic`) configure `ExpandBehavior.Both` or `After`, while entity annotations configure `ExpandBehavior.None`.
- [ ] Characters typed at the boundary of an entity annotation remain strictly outside the entity, preventing adjacent prose from being swallowed into links or semantic tags.
- [ ] Dual coordinate indexing is maintained: Unicode index (length 1 for text, 0 for anchors) for UI carets and Entity index (length 1 for all items) for CRDT positioning.
- [ ] Multi-peer tests verify that concurrent formatting and typing preserve author intent without delimiter interleaving.
