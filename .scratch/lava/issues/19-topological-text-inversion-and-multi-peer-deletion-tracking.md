# 19: Topological Text Inversion and Multi-Peer Deletion Tracking

**What to build:** Collaborative authors can press Undo to revert their own text insertions and deletions without destroying concurrent edits made by co-authors, restoring deleted text to its exact original position even if surrounding words were edited concurrently.

**Blocked by:** 08: Single-Peer Undo/Redo & Keystroke Burst Coalescing, 16: Polymorphic RichText Sequence and Intent-Preserving Anchors

**Status:** ready-for-agent

- [ ] Undoing a text insertion synthesizes a forward-moving tombstone operation (`DeleteText`), broadcasting to all peers.
- [ ] Undoing a text deletion synthesizes an `UndeleteText` operation that revives the character to its exact topological slot using Fugue's `leftOrigin` and `rightOrigin`.
- [ ] Nodes track concurrent deletions from multiple peers via a `deletingPeers` set; revived text becomes visible only when no active deleting peers remain.
- [ ] Undoing an edit inverts only the local peer's actions, leaving concurrent co-author typing in the same paragraph intact.
- [ ] Multi-peer tests verify convergence when Peer A undos a deletion while Peer B concurrently edits adjacent characters.
