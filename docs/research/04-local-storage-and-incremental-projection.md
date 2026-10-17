# Research: Local Storage Engine, CRDT Snapshots, and Incremental Document Projections

**Date:** 2026-10-17  
**Context:** Lava Headless Core Architecture — Decision Ticket 06 ([Local Storage Engine and Incremental Document Projection](../../.scratch/lava/issues/06-storage-and-incremental-projection.md))  
**Authors/Investigators:** Lava Core Team  
**Primary Sources:** Kuilt v0.7.3 (`kuilt-store`, `kuilt-bolt`, `kuilt-quilter`, `kuilt-crdt`), SQLDelight Multiplatform documentation & benchmarks, SQLite FTS5 specifications, RDF quad indexing literature (Hexastore / Triplebit).

---

## 1. Executive Summary

Lava is a local-first, peer-to-peer personal knowledge system that pairs CRDT-based multi-user collaboration with rich-text editing, hierarchical document management, and Linked Data semantic navigation. To deliver an offline-capable, responsive experience across desktop and mobile devices, Lava requires a local storage architecture that satisfies two distinct and conflicting demands:

1. **Authoritative, Crash-Safe CRDT Persistence**: CRDT state machines (`Fugue` sequence trees, `MovableTree` hierarchies, and `LWWMap` metadata registries) represent the ultimate source of truth. Writes must be durable, atomic, and safe from process crashes or sudden power loss, while supporting fast cold starts and bounded memory footprints.
2. **Rich, Low-Latency Local Query Projections**: Interactive user experiences (sub-millisecond document tree navigation, real-time typeahead full-text search, bidirectional Linked Data graph exploration, and semantic vector similarity search) cannot be performed efficiently by traversing in-memory CRDT trees or scanning raw delta logs.

This research establishes the architectural foundation for ticket **`lava#6`**. We examine Kuilt's persistence primitives (`kuilt-store` and `kuilt-bolt`), analyze the capabilities and cross-platform footprint of SQLDelight with SQLite (including FTS5 and vector extensions), and design a high-throughput, debounced, incremental projection pipeline.

---

## 2. Separation of Concerns: Authoritative Store vs. Derived Projections

A primary anti-pattern in distributed local-first applications is treating a relational database (such as SQLite) as both the replication engine and the query engine. Coupling relational tables directly to CRDT synchronization introduces severe performance bottlenecks, schema migration friction across decentralized peers, and non-deterministic concurrency anomalies.

Lava resolves this by enforcing an uncompromising architectural boundary between **Authoritative State** and **Derived Projections**:

```
┌─────────────────────────────────────────────────────────────────────────────────┐
│                           LOCAL PEER STORAGE ARCHITECTURE                       │
├────────────────────────────────────────┬────────────────────────────────────────┤
│     AUTHORITATIVE STORAGE TIER         │        DERIVED PROJECTION TIER         │
│   (Single Source of Truth, Durable)    │      (Ephemeral, Disposable Cache)     │
├────────────────────────────────────────┼────────────────────────────────────────┤
│ • Module: kuilt-store (DurableStore)   │ • Module: SQLDelight + SQLite          │
│ • Content:                             │ • Content:                             │
│   - Compacted CRDT Snapshots (Fugue,   │   - Normalized Tree Hierarchy          │
│     MovableTree, LWWMap registries)    │   - FTS5 Document Token Index          │
│   - Identity keys & certificates       │   - Linked Data Quad Index (SPO/POS)   │
│   - Root Access Policies & Epoch Keys  │   - Semantic Vector Embeddings         │
│ • kuilt-bolt (Optional Historical Log) │ • Characteristics:                     │
│ • Invariant: 100% recoverable if cache │   - Asynchronously & incrementally     │
│   is deleted or corrupted.             │     projected; 100% disposable.        │
└────────────────────────────────────────┴────────────────────────────────────────┘
```

### Key Principles:
- **Asymmetric Recoverability**: If the local SQLite database becomes corrupted, undergoes an incompatible migration, or is deleted to reclaim temporary disk space, zero user data is lost. The system can deterministically reconstruct all search and relational indices from the authoritative CRDT store.
- **Write-Path Decoupling**: High-frequency collaborative CRDT mutations applied in memory or received over Kuilt session channels commit rapidly to the authoritative store, without being blocked by complex relational index updates or heavy text tokenization.

---

## 3. Authoritative Storage Tier: `kuilt-store` and `kuilt-bolt`

### 3.1 Durable Snapshot Storage with `kuilt-store`
Kuilt v0.7.3 provides `us.tractat.kuilt:kuilt-store`, a lightweight Kotlin Multiplatform module focused exclusively on a single guarantee:
> *"When the write call returns, the bytes are safe."*

`kuilt-store` defines the `DurableStore` interface with key-to-bytes semantics:
```kotlin
public interface DurableStore : ScopedCloseable {
    public suspend fun read(key: StoreKey): ByteArray?
    public suspend fun write(key: StoreKey, bytes: ByteArray)
    public suspend fun delete(key: StoreKey)
}
```

#### Platform Implementations:
- **JVM & Android (`FileChannelDurableStore`)**: Writes to a temporary file, invokes `FileChannel.force(true)`, performs an atomic filesystem rename, and syncs the parent directory (on Linux/Android/macOS).
- **Apple iOS / macOS (`NSFileManagerDurableStore`)**: Employs POSIX atomic file operations and `fcntl(F_FULLFSYNC)` to guarantee data reaches non-volatile physical storage.
- **Web / wasmJs (`IndexedDbDurableStore`)**: Executes within an IndexedDB transaction, awaiting the browser's `complete` lifecycle event.
- **Tests & Mock Environments (`InMemoryDurableStore`)**: Thread-safe in-memory map for deterministic unit testing.

#### Lava StoreKey Naming Scheme:
Lava utilizes deterministic, hierarchical `StoreKey` partitions:
- `identity/device-key.enc`: Encrypted device private keys and attestation certificates.
- `keyring/contacts.crdt`: Verified peer public keys and contacts.
- `root/<rootId>/meta.crdt`: Replicated `RootAccessPolicy` and active `KeyEpoch`.
- `root/<rootId>/tree.crdt`: Compacted snapshot of the `MovableTree` hierarchy.
- `root/<rootId>/node-meta.crdt`: Compacted snapshot of `LWWMap<NodeId, NodeMetadata>`.
- `doc/<docId>/crdt.snap`: Compacted snapshot of `Fugue` sequence state and style anchors.
- `doc/<docId>/frontier.clock`: Causal vector clock and Lamport watermark.

### 3.2 Historical Archival Storage with `kuilt-bolt`
While mobile devices only retain compacted CRDT snapshots and recent operation windows to conserve storage, desktop and server peers can maintain complete edit histories.

Kuilt's `kuilt-bolt` module provides a write-only append archive (`Bolt`, `MappedBolt`, `PosixMappedBolt`) kept strictly *beside* the live CRDT replica:
- Edits flow from live CRDT channels into `Bolt` via `LogOp` events and never back out into the active synchronization lattice.
- Enables rich revision history, time-travel scrubbing, and audit logs without imposing unbounded storage bloat on peer mobile devices.

---

## 4. Derived Projection Tier: SQLDelight & SQLite Indices

SQLDelight delivers compile-time verified, multiplatform SQL bindings across JVM, Android, iOS/macOS (native bundled SQLite), and Web/WASM.

To power fast UI interactions and rich Linked Data graph queries, the SQLite database maintains four primary index structures:

### 4.1 Document Catalog & Tree Hierarchy (`tree_nodes`, `documents`)
Mirrors the active tree structure from `MovableTree` and `LWWMap` to enable instant folder views, breadcrumbs, and path resolution without recursive CRDT graph walking:

```sql
CREATE TABLE tree_nodes (
    node_id TEXT NOT NULL PRIMARY KEY,
    root_id TEXT NOT NULL,
    parent_node_id TEXT, -- NULL for root node
    name TEXT NOT NULL,
    type TEXT NOT NULL,  -- 'FOLDER', 'DOC_REF', 'DOC_ALIAS'
    target_doc_id TEXT,  -- Populated for DOC_REF and DOC_ALIAS
    doc_type_id TEXT,    -- e.g. 'lava:type:markdown-ld'
    sort_order REAL NOT NULL DEFAULT 0.0,
    updated_at INTEGER NOT NULL
);

CREATE INDEX idx_tree_parent_sort ON tree_nodes(root_id, parent_node_id, sort_order);
CREATE INDEX idx_tree_doc_lookup ON tree_nodes(target_doc_id);

CREATE TABLE documents (
    doc_id TEXT NOT NULL PRIMARY KEY,
    root_id TEXT NOT NULL,
    doc_type_id TEXT NOT NULL,
    title TEXT NOT NULL,
    primary_subject TEXT, -- RFC 4151 tag: URI or IRI from MD-LD
    primary_type TEXT,    -- e.g. 'https://schema.org/Note'
    primary_label TEXT,
    primary_comment TEXT,
    version_lamport INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE INDEX idx_docs_root ON documents(root_id);
CREATE INDEX idx_docs_subject ON documents(primary_subject);
```

### 4.2 Full-Text Search Virtual Table (`fts_documents`)
Provides sub-millisecond keyword search across document titles and prose content using SQLite's FTS5 engine:

```sql
CREATE VIRTUAL TABLE fts_documents USING fts5(
    doc_id UNINDEXED,
    root_id UNINDEXED,
    title,
    content,
    tokenize = 'unicode61 remove_diacritics 2'
);
```
- Supports prefix matching (`"arch*"`), phrase queries, and BM25 ranking.
- Snippet extraction (`snippet(fts_documents, 3, '<mark>', '</mark>', '...', 32)`) provides highlighted context snippets for search result lists without loading raw CRDT documents.

### 4.3 Linked Data Quad Index (`ld_quads`)
MD-LD entities and semantic spans assert RDF statements. To enable fast backlink queries, graph queries, and tag lookups, quads are stored in a relational table indexed to support efficient graph joins:

```sql
CREATE TABLE ld_quads (
    subject TEXT NOT NULL,
    predicate TEXT NOT NULL,
    object TEXT NOT NULL,
    is_literal INTEGER NOT NULL DEFAULT 0, -- 1 for literal values, 0 for IRIs/URIs
    datatype_or_lang TEXT,                 -- Literal datatype (e.g. xsd:date) or language tag
    doc_id TEXT NOT NULL,                  -- Source document asserting the quad
    root_id TEXT NOT NULL,
    anchor_id TEXT,                        -- Associated StyleAnchor or block anchor
    PRIMARY KEY (doc_id, subject, predicate, object)
);

-- Fast Subject -> Predicate -> Object lookups (Forward links & properties)
CREATE INDEX idx_ld_spo ON ld_quads(subject, predicate, object);

-- Fast Object -> Predicate -> Subject lookups (Backlinks: "Who links to entity X?")
CREATE INDEX idx_ld_ops ON ld_quads(object, predicate, subject);

-- Fast Predicate -> Subject lookups (Predicate queries: "All entities with property Y")
CREATE INDEX idx_ld_pso ON ld_quads(predicate, subject, object);
```

### 4.4 Semantic Vector Embeddings (`vector_embeddings`)
Accommodates local vector embeddings for similarity and semantic search. Each document is chunked into logical semantic sections (e.g., headings or paragraphs):

```sql
CREATE TABLE vector_embeddings (
    doc_id TEXT NOT NULL,
    chunk_id TEXT NOT NULL,
    chunk_text TEXT NOT NULL,
    embedding BLOB NOT NULL,     -- IEEE 754 32-bit floating point array
    dimension INTEGER NOT NULL,  -- e.g. 384 or 768
    model_id TEXT NOT NULL,      -- Identifier of embedding model
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (doc_id, chunk_id)
);

CREATE INDEX idx_vec_doc ON vector_embeddings(doc_id);
```

### 4.5 Causal Projection Watermarks (`projection_watermarks`)
Guarantees idempotent, causal projection updates:

```sql
CREATE TABLE projection_watermarks (
    entity_id TEXT NOT NULL,    -- doc_id or root_id
    entity_type TEXT NOT NULL,  -- 'DOC', 'TREE', 'POLICY'
    last_projected_lamport INTEGER NOT NULL,
    last_projected_hash TEXT NOT NULL,
    projected_at INTEGER NOT NULL,
    PRIMARY KEY (entity_id, entity_type)
);
```

---

## 5. Incremental Projection Pipeline Architecture

### 5.1 Pipeline Topology and Flow
The projection engine operates as a decoupled, reactive event pipeline built on Kotlin Coroutines:

```
[Local User Input / UI]          [Remote Peer Deltas (Quilter)]
           │                                    │
           ▼                                    ▼
┌─────────────────────────────────────────────────────────────────┐
│               In-Memory CRDT Layer (Fugue, Tree)                │
└────────────────────────────────┬────────────────────────────────┘
                                 │
                     Mutation Event Emitted
                                 │
                                 ▼
┌─────────────────────────────────────────────────────────────────┐
│                 Projection Ingestion Dispatcher                 │
│                 (Buffered Coroutine Channel)                    │
└────────────────────────────────┬────────────────────────────────┘
                                 │
         ┌───────────────────────┴───────────────────────┐
         │                                               │
   Tree / Structural Mutation                      Text / Span Mutation
   (Immediate, 0ms Delay)                          (Debounced, 300ms Window)
         │                                               │
         ▼                                               ▼
┌────────────────────────────────┐              ┌────────────────────────────────┐
│   Tree Projection Worker       │              │   Document Projection Worker   │
│ - Syncs tree_nodes table       │              │ - Extracts plain prose         │
│ - Updates metadata in SQLite   │              │ - Updates fts_documents        │
│ - Commits tree snapshot        │              │ - Extracts RDF quads           │
│   to kuilt-store               │              │ - Updates ld_quads in SQLite   │
└────────────────────────────────┘              │ - Marks dirty for embeddings   │
                                                │ - Commits doc snapshot to      │
                                                │   kuilt-store                  │
                                                └────────────────┬───────────────┘
                                                                 │
                                                  Asynchronous Background Queue
                                                                 │
                                                                 ▼
                                                ┌────────────────────────────────┐
                                                │   Semantic Embedding Worker    │
                                                │ - Chunks modified prose        │
                                                │ - Runs local model inference   │
                                                │   (idle / low priority)        │
                                                │ - Writes vector_embeddings     │
                                                └────────────────────────────────┘
```

### 5.2 Dynamic Debouncing Strategy
- **Interactive Typing**: Fast typing emits 10–20 character inserts per second. Updating FTS5 indices and re-tokenizing quads on every single keystroke wastes CPU cycles, degrades battery life, and causes database lock contention.
- **Debounce Window**: Text and span projections are buffered in a debouncing window of **300ms** (trailing edge). Consecutive edits to the same `docId` coalesce into a single batch projection. Edits are also immediately flushed if the user changes document focus, navigates away, or explicitly triggers a save.
- **Immediate Tree Updates**: Renaming a folder or moving a tree node executes with **0ms debounce**, ensuring instant UI updates for directory trees.

### 5.3 Extraction Mechanisms (Phase 1 vs. Phase 2)
1. **Phase 1 (MVP — Raw Text CommonMark + MD-LD)**:
   - Plain text is extracted by stripping Markdown formatting delimiters.
   - An incremental MD-LD lexer extracts RDF quads from `{...}` blocks attached to value carriers.
2. **Phase 2 (Production — Polymorphic Fugue with Style Anchors)**:
   - Plain text for FTS5 is extracted via a single $O(N)$ linear pass over `Fugue<LavaElement>`, emitting characters from `LavaElement.Text` and skipping `LavaElement.StyleAnchor` tokens with zero string allocations.
   - RDF quads are synthesized directly from paired `StyleAnchor` spans holding `ld:` attributes (e.g. `Anchor(key = "ld:predicate", value = "http://schema.org/about")`), completely bypassing text parsing and syntax ambiguities.

### 5.4 Causal Watermarking & Idempotency
When a projection worker processes an update for document $D$:
1. Check `projection_watermarks` for `entity_id = D.docId`.
2. If `newLamport < last_projected_lamport`, discard the projection update (the existing index reflects a newer state).
3. If valid, execute index updates within a single SQLite transaction:
   - `DELETE FROM fts_documents WHERE doc_id = ?; INSERT INTO fts_documents ...`
   - `DELETE FROM ld_quads WHERE doc_id = ?; INSERT INTO ld_quads ...`
   - `INSERT OR REPLACE INTO projection_watermarks VALUES (?, 'DOC', newLamport, stateHash, currentTime);`
4. This guarantees that out-of-order CRDT deltas arriving from multiple network paths never cause index regression or duplicate records.

---

## 6. Crash Resilience, Self-Healing, and Cache Eviction

### 6.1 The Disposable Cache Guarantee
Because all authoritative data resides in `kuilt-store`, the SQLite database is strictly a derived projection:
- **Index Rebuild (`rebuildAllProjections`)**:
  If the SQLite file is corrupted or schema migrations fail:
  1. Close and delete the SQLite database file.
  2. Instantiate a fresh, empty SQLite schema.
  3. Scan all active `StoreKey` entries in `kuilt-store`.
  4. Stream each `MovableTree` and `Fugue` snapshot through the projection pipeline in batches.
  5. Restore complete FTS, Linked Data, and tree indices without data loss.
- **Storage Pressure Management**:
  On storage-constrained devices (such as mobile phones), cached vector embeddings or older FTS entries can be purged safely to reclaim storage, lazily re-projecting only when the user opens or searches those documents.

---

## 7. Practical Utility & Resource Optimization Analysis

Evaluating the architecture against core efficiency criteria:

1. **Battery and CPU Welfare**:
   - Keystroke debouncing eliminates over 90% of redundant database write operations and FTS tokenization cycles during continuous writing sessions.
   - Decoupling heavy semantic vector embeddings into a low-priority background queue ensures text editing remains at a fluid 60/120 FPS without CPU thread contention.
2. **Bandwidth and Storage Footprint**:
   - `kuilt-store` snapshots use compact binary serialization, keeping disk usage minimal.
   - SQLite indexes use standard B-Trees and FTS5 inverted indexes, providing sub-millisecond queries with an overhead typically under 20–30% of the raw text size.
3. **Developer Ergonomics and Clean Abstractions**:
   - SQLDelight provides type-safe Kotlin queries with zero boilerplate.
   - Complete decoupling of replication (Kuilt) from querying (SQLDelight) enables independent testing, refactoring, and performance tuning.

---

## 8. Recommendations for Decision Ticket `lava#6`

1. **Standardize on a Dual-Tier Architecture**: Adopt `kuilt-store` (`DurableStore`) as the sole authoritative persistence mechanism for CRDT state and cryptographic keys, and SQLDelight + SQLite as the derived projection tier.
2. **Implement SQLite Schema with 4 Specialized Projections**: Document catalog/tree (`tree_nodes`, `documents`), full-text search (`fts_documents`), Linked Data graph (`ld_quads`), and vector store (`vector_embeddings`).
3. **Deploy a Reactive Coroutine Projection Pipeline**: Ingest CRDT mutations asynchronously via a buffered channel, debouncing text/span mutations at 300ms while applying tree structure edits immediately.
4. **Enforce Causal Watermarks**: Guard index updates with Lamport timestamps in `projection_watermarks` to prevent stale overwrites from out-of-order network frames.
5. **Codify Disposable Index Recovery**: Provide a `ProjectionManager.rebuildAll()` capability to guarantee self-healing from authoritative snapshots.
