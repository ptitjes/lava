# 04: Reactive ProjectionPipeline and Deepened SearchRepository for FTS5, Quad Store, and Watermarks

**What to build:** Extract a unified **Projection Pipeline** behind `SearchRepository` that subscribes reactively to `TreeRepository.treeEvents` and `DocumentRepository.documentEvents` to incrementally maintain SQLite `projected_nodes` (**Projection Watermarks**), the **FTS Index** (`document_fts`), and the **Quad Store** (`semantic_quads`), sharing the exact same projection code path with full index reconstruction (`rebuildProjections()`). Fold all full-text search, backlink, forward-link, semantic quad, and **Fragment** resolution operations directly into `SearchRepository` without imperative indexing calls from editors or tree repositories.

**Blocked by:** 03: Unify Active Document Ownership and Reactive documentEvents in DocumentSession and DocumentRepository

**Status:** ready-for-agent

- [ ] `ProjectionPipeline` subscribes reactively to `TreeRepository.treeEvents` and `DocumentRepository.documentEvents` (collected with `CoroutineStart.UNDISPATCHED` so synchronous mutations enqueue immediately) and updates SQLite `projected_nodes` (**Projection Watermarks**), the **FTS Index** (`FTS5SearchProjection`), and the **Quad Store** (`QuadStoreProjection`) without `TreeRepository`, `DocumentRepository`, or `DocumentSession` invoking projection methods.
- [ ] Incremental event projection and `SearchRepository.rebuildProjections()` (`ProjectionPipeline.rebuildAll()`) share a single unified implementation for projecting **Tree Nodes**, **Projection Watermarks**, document prose FTS5 tokens, and extracted MD-LD semantic quads.
- [ ] `SearchRepository.search(query)` flushes pending **Projection Pipeline** batches before executing BM25 full-text queries and returns up-to-date snippets after document content edits or **DocRef** title renames.
- [ ] `SearchRepository` owns `observeBacklinks`, `observeForwardLinks`, `observeEntities`, `queryQuads`, and `resolveFragment(docId, fragment)` (resolving Linked Data entity IRIs, CommonMark heading slugs, and CRDT span identifiers via `DocumentRepository` and `TreeRepository` rather than internal engine maps).
- [ ] Multiplatform tests verify reactive FTS5 indexing on text and title changes, reactive MD-LD quad extraction and backlink/unlinked-mention queries, **Fragment** resolution, and bit-for-bit parity between incremental projection and crash-recovery `rebuildProjections()` with `./kotlin test` passing.
