# 07: Asynchronous Debounced FTS5 Search Projection

**What to build:** Authors can perform instant, sub-millisecond full-text searches across all their documents with ranked results and highlighted snippets, while high-frequency typing is efficiently debounced to protect disk and battery life on mobile devices.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room

**Status:** resolved

- [x] Document text updates are queued and debounced with a 300ms trailing-edge window before committing to SQLite.
- [x] Debounced changes project into an SQLite FTS5 virtual table (`fts_documents`) tokenized with `unicode61`.
- [x] `LavaEngine` provides full-text search queries returning matching document IDs, relevance ranks, and context snippets.
- [x] Rapid typing bursts coalesce into single database transactions rather than writing on every keystroke.
- [x] End-to-end tests verify search query accuracy and assert that high-frequency keystrokes trigger debounced batch updates.

## Resolution

### Summary of Changes
- Implemented `FTS5SearchProjection` class with FTS5 virtual table (`fts_documents`) using `unicode61` tokenizer for full-text search indexing.
- Added 300ms trailing-edge debouncer that coalesces rapid document text updates into single batched SQLite transactions.
- Exposed `searchDocuments()`, `indexDocumentText()`, and `flushSearchIndex()` APIs on `LavaEngine` for full-text search with ranked results and highlighted snippets.
- Added `insertText()` method to `DocumentSequence` for Phase 1 MVP text editing.
- FTS5 table creation is wired into `TreeProjection.createTables()` so it's automatically created when projection driver is available.

### Key Files Touched
- `core/src/FTS5SearchProjection.kt`: FTS5 virtual table management, debounced queuing, search queries with snippets, and index rebuild
- `core/src/LavaEngine.kt`: Added `ftsProjection`, `searchDocuments()`, `indexDocumentText()`, and `flushSearchIndex()` APIs
- `core/src/TreeProjection.kt`: Added FTS5 table creation to `createTables()`
- `core/src/DocumentSequence.kt`: Added `insertText()` method for Phase 1 MVP text editing
- `core/test@jvm/FTS5SearchProjectionTest.kt`: 8 tests covering search accuracy, ranking, debouncing, coalescing, and end-to-end search
- `core/module.yaml`: Added JVM-only test dependencies for SQLDelight SQLite driver and SQLite JDBC
- `libs.versions.toml`: Added `sqldelight-sqlite-driver` and `sqlite-jdbc` version catalog entries

### Verification Evidence
- Command: `./kotlin test`
- Result: All 58 JVM tests passed without regressions (49 core tests including 8 new FTS5 tests, 5 kuilt-ext-tree tests, 3 server tests, 1 shared test).
- Note: WASM tests failed due to missing Playwright/Chromium browser (environmental issue, not code-related).
