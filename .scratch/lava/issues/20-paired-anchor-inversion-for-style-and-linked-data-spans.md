# 20: Paired Anchor Inversion for Style and Linked Data Spans

**What to build:** Authors can undo formatting changes (e.g. bold) or Linked Data annotations, removing the applied styles or semantic tags cleanly while leaving the enclosed text and co-author formatting completely intact.

**Blocked by:** 18: Reactive SQLite Quad Store Projection & Fragment Resolution, 19: Topological Text Inversion and Multi-Peer Deletion Tracking

**Status:** ready-for-agent

- [ ] Undoing an applied style or semantic span tombstones both the `StartAnchor` and `EndAnchor` (`DeleteAnchorPair`), broadcasting to all peers.
- [ ] The text enclosed within the undone span remains untouched and visible.
- [ ] Redoing the span revives the anchor pair, re-applying the style or Linked Data assertion.
- [ ] Undoing a Linked Data entity creation immediately retracts the corresponding quads from the SQLite `ld_quads` projection.
- [ ] End-to-end tests verify that undoing styles and annotations leaves underlying prose intact and updates the quad store.
