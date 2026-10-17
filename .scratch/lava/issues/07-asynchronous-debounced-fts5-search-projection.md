# 07: Asynchronous Debounced FTS5 Search Projection

**What to build:** Authors can perform instant, sub-millisecond full-text searches across all their documents with ranked results and highlighted snippets, while high-frequency typing is efficiently debounced to protect disk and battery life on mobile devices.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room

**Status:** ready-for-agent

- [ ] Document text updates are queued and debounced with a 300ms trailing-edge window before committing to SQLite.
- [ ] Debounced changes project into an SQLite FTS5 virtual table (`fts_documents`) tokenized with `unicode61`.
- [ ] `LavaEngine` provides full-text search queries returning matching document IDs, relevance ranks, and context snippets.
- [ ] Rapid typing bursts coalesce into single database transactions rather than writing on every keystroke.
- [ ] End-to-end tests verify search query accuracy and assert that high-frequency keystrokes trigger debounced batch updates.
