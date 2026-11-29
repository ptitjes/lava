# Local Storage Architecture and Incremental Document Projections

Lava standardizes on a dual-tier local storage architecture that couples crash-safe, authoritative CRDT snapshot persistence via `kuilt-store` (`DurableStore`) with disposable, reactive relational projections via SQLDelight and SQLite, coordinated by an asynchronous debounced projection pipeline.

## Status

Accepted — *Driver and concurrency layer amended by [ADR-0027](0027-all-platform-sqlite-androidx-and-wasm-worker.md) (direct `androidx.sqlite`, `LavaDatabase`, `BundledSQLiteDriver`, and WasmJS `opfs-sahpool` Web Worker replacing SQLDelight).*

## Context

Lava combines peer-to-peer CRDT synchronization (`Fugue` sequence trees, `MovableTree` hierarchies, and `LWWMap` metadata) with rich-text authoring, hierarchical document navigation, and Linked Data semantic graph queries. Storing collaborative state and answering queries presents distinct architectural challenges:
1. **Replication vs. Querying Friction**: Relational databases (like SQLite) are poorly suited to act directly as multi-peer CRDT replication engines, while in-memory CRDT trees cannot perform sub-millisecond full-text searches, B-tree hierarchy traversals, or multi-field graph joins.
2. **Crash Resilience and Data Safety**: Mobile and desktop peers can encounter sudden power failure, operating system process termination, or disk corruption. Local writes to the authoritative state must be crash-safe without delaying user interactions.
3. **High-Frequency Writing Overhead**: Real-time keystrokes emit rapid mutations (10–20 ops/sec). Re-tokenizing text, extracting RDF statements, and executing disk I/O on every character insert exhausts CPU, drains mobile battery, and introduces UI latency.
4. **Disposability & Self-Healing**: Local relational schemas inevitably evolve across releases. If index migrations fail or local cache files corrupt, the peer must recover completely without centralized support or data loss.

## Decisions

1. **Dual-Tier Storage Architecture in a Single SQLite Database (`lava.db`)**:
   - **Authoritative Tier (`SqliteDurableStore`)**: `DurableStore` serves as the single source of truth for all persistent domain state, backed in SQLite by the `durable_store (key TEXT NOT NULL PRIMARY KEY, value BLOB NOT NULL)` table (`SqliteDurableStore`). It stores compacted snapshots of `Fugue` sequences, `MovableTree` hierarchies, `LWWMap` registries, `RootAccessPolicy` configurations, and cryptographic device keys using deterministic `StoreKey` identifiers. Every `write` operation executes an atomic SQLite upsert. Optional long-term edit archives use `kuilt-bolt` beside live replicas on capable peers.
   - **Derived Projection Tier (SQLDelight + SQLite)**: Derived projection tables (`tree_nodes`, `documents`, `fts_documents`, `ld_quads`, `projection_watermarks`) reside in the same SQLite database (`lava.db`) and serve strictly as an ephemeral, read-optimized cache. If projection schemas evolve or projection tables become out of sync, `ProjectionManager.rebuildAll()` drops and reconstructs only the derived projection tables 100% from the authoritative `durable_store` snapshots without affecting authoritative state or local UI tables (`tree_expansion_states`, `workbench_geometry`).

2. **Specialized SQLite Projection Indices**:
   - **Tree Hierarchy (`tree_nodes`, `documents`)**: Mirrors folder structures and document metadata for instant tree traversal and path resolution without traversing CRDT graphs.
   - **Full-Text Search (`fts_documents`)**: An SQLite FTS5 virtual table providing BM25-ranked text search, prefix queries, and highlighted context snippets across titles and prose content.
   - **Linked Data Graph (`ld_quads`)**: Stores RDF statements extracted from MD-LD value carriers or anchors, indexed on `(subject, predicate, object)` (SPO), `(object, predicate, subject)` (OPS), and `(predicate, subject, object)` (PSO) for instant backlink lookups and graph traversal.
   - **Vector Embeddings (`vector_embeddings`)**: Persists document chunk embeddings and vector dimensions for semantic search.
   - **Causal Watermarks (`projection_watermarks`)**: Tracks the latest applied Lamport timestamp and state hash per entity to guarantee idempotent, causal projection updates.

3. **Asynchronous, Debounced Projection Pipeline**:
   - Ingestion is decoupled from UI rendering and network loops using a buffered Kotlin Coroutines channel.
   - **Keystroke Debouncing**: Document text and semantic span mutations are debounced using a **300ms trailing-edge window**, coalescing rapid consecutive keystrokes into single SQLite transactions and eliminating redundant FTS re-indexing.
   - **Immediate Structural Updates**: Folder renames, tree relocations, and access policy changes execute with **0ms debounce** to preserve immediate UI responsiveness.
   - **Decoupled Heavy Embeddings**: Semantic vector chunking and local model inference run via an asynchronous, low-priority background queue during idle states to protect frame rates and battery life.

4. **Evolutionary Extraction (Phase 1 to Phase 2)**:
   - **Phase 1 (MVP)**: Plain text is stripped of CommonMark syntax for FTS5; RDF quads are parsed from `{...}` blocks in MD-LD prose.
   - **Phase 2 (Production)**: Text for FTS5 is extracted in a single linear pass skipping `LavaElement.Anchor` tokens; RDF quads are synthesized directly from paired `Anchor` annotations without parsing text or syntax delimiters.

5. **Self-Healing Index Recovery**:
   - A `ProjectionManager.rebuildAll()` routine provides automated recovery by scanning `kuilt-store` snapshots and streaming them through the projection pipeline into a clean SQLite database.
