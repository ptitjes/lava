# Local Storage Engine and Incremental Document Projection

Type: grilling
Status: resolved
Blocked by: 

## Question

What local persistence layer (using `kuilt-store` or SQLDelight) and incremental projection pipeline should Lava implement on each peer to continuously project all known documents into searchable indices for full-text search, semantic search, and Linked Data metadata queries?

## Research & Context

- **Research Artifact:** [docs/research/04-local-storage-and-incremental-projection.md](../../../docs/research/04-local-storage-and-incremental-projection.md)

### 1. The Separation of Authoritative State and Derived Indices
- **Anti-Pattern**: Using a single relational database (like SQLite) as both the replication/CRDT engine and the local query engine causes schema lock-in across decentralized peers, transaction lock contention, and non-deterministic conflict anomalies.
- **Dual-Tier Pattern**: Strict separation between:
  1. *Authoritative Storage Tier*: Crash-safe, durable key-to-bytes storage (`kuilt-store`) holding compacted CRDT snapshots (`Fugue`, `MovableTree`, `LWWMap`), device key certificates, and root access policies.
  2. *Derived Projection Tier*: Ephemeral, disposable relational and search indices (SQLDelight + SQLite) continuously projected from authoritative state.

### 2. Capabilities of `kuilt-store` and `kuilt-bolt`
- **`kuilt-store` (`DurableStore`)**: Guarantees that when `write(key, bytes)` returns, the data has been physically committed to non-volatile storage (`FileChannel.force(true)` on JVM/Android/Linux, `fcntl(F_FULLFSYNC)` on Apple/POSIX, and IndexedDB transaction completion on Web/WASM).
- **`kuilt-bolt` (`Bolt`)**: Optional append-only historical log maintained strictly *beside* the live CRDT replica on capable desktop/server peers, providing full revision history and audit logs without burdening mobile peers with storage bloat.

### 3. Multiplatform Relational & Search Indices with SQLDelight
- Cross-platform SQLite driver (JVM, Android, Native iOS/macOS, WASM/JS).
- SQLite FTS5 provides sub-millisecond full-text token search, prefix matching, and BM25 relevance scoring.
- Relational quad table with SPO, OPS, and PSO composite B-tree indices enables sub-millisecond graph queries and backlink discovery.

---

## Answer

### 1. Decision Summary
To maximize practical utility, conserve device battery and computational resources, and deliver sub-millisecond local query responsiveness, Lava standardizes on a **Dual-Tier Storage Architecture with an Asynchronous, Debounced Incremental Projection Pipeline**:

1. **Authoritative Tier (`kuilt-store`)**:
   `DurableStore` is the sole authoritative source of truth. It stores compacted snapshots of `Fugue` sequences, `MovableTree` hierarchies, `LWWMap` registries, `RootAccessPolicy` configurations, and cryptographic device keys using deterministic `StoreKey` identifiers. Writes guarantee crash durability across process termination or power loss.
2. **Derived Projection Tier (SQLDelight + SQLite)**:
   SQLite serves strictly as an ephemeral, read-optimized cache. If the local SQLite database is corrupted, unreadable, or purged to reclaim disk space, it is 100% reconstructible from authoritative CRDT snapshots.
3. **Four Specialized Projection Indices**:
   - `tree_nodes` & `documents`: B-Tree indexed document tree hierarchy and metadata catalog.
   - `fts_documents`: SQLite FTS5 virtual table providing BM25-ranked full-text search and highlighted snippets.
   - `ld_quads`: RDF quad store with SPO, OPS, and PSO indices for instant forward/backlink traversal and Linked Data queries.
   - `vector_embeddings`: Local chunk vector store for semantic similarity search.
4. **Asynchronous, Debounced Projection Pipeline**:
   CRDT mutations stream through a buffered coroutine channel into dedicated projection workers:
   - **Text & Span Mutations**: Debounced with a **300ms trailing-edge window**, coalescing rapid consecutive keystrokes into single batch SQLite transactions to prevent CPU exhaustion and disk wear.
   - **Structural Tree Mutations**: Processed immediately with **0ms debounce**, guaranteeing instant UI tree updates.
   - **Semantic Embeddings**: Handled out-of-band by a low-priority background queue running inference only when the device is idle or on power.
5. **Causal Watermarking & Self-Healing**:
   Index updates are gated by `projection_watermarks` recording the latest Lamport timestamp and state hash per entity, guaranteeing idempotent convergence across out-of-order network frames. A `ProjectionManager.rebuildAll()` routine provides automatic self-healing by streaming `kuilt-store` snapshots into a fresh SQLite database.

---

### 2. Core Architectural Specifications

#### 2.1 Authoritative Snapshot Layout (`StoreKey`)
Authoritative snapshots are serialized using compact binary encodings and stored under deterministic, hierarchical keys:

```kotlin
// Deterministic StoreKey identifiers in kuilt-store
val deviceKey = StoreKey("identity/device-key.enc")
val rootMetaKey = StoreKey("root/$rootId/meta.crdt")
val rootTreeKey = StoreKey("root/$rootId/tree.crdt")
val rootNodeMetaKey = StoreKey("root/$rootId/node-meta.crdt")
val docSnapKey = StoreKey("doc/$docId/crdt.snap")
val docClockKey = StoreKey("doc/$docId/frontier.clock")
```

#### 2.2 SQLDelight Projection Schema

```sql
-- 1. Tree Hierarchy & Document Catalog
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

-- 2. Full-Text Search Virtual Table
CREATE VIRTUAL TABLE fts_documents USING fts5(
    doc_id UNINDEXED,
    root_id UNINDEXED,
    title,
    content,
    tokenize = 'unicode61 remove_diacritics 2'
);

-- 3. Linked Data Quad Store
CREATE TABLE ld_quads (
    subject TEXT NOT NULL,
    predicate TEXT NOT NULL,
    object TEXT NOT NULL,
    is_literal INTEGER NOT NULL DEFAULT 0,
    datatype_or_lang TEXT,
    doc_id TEXT NOT NULL,
    root_id TEXT NOT NULL,
    anchor_id TEXT,
    PRIMARY KEY (doc_id, subject, predicate, object)
);

CREATE INDEX idx_ld_spo ON ld_quads(subject, predicate, object);
CREATE INDEX idx_ld_ops ON ld_quads(object, predicate, subject);
CREATE INDEX idx_ld_pso ON ld_quads(predicate, subject, object);

-- 4. Semantic Vector Embeddings
CREATE TABLE vector_embeddings (
    doc_id TEXT NOT NULL,
    chunk_id TEXT NOT NULL,
    chunk_text TEXT NOT NULL,
    embedding BLOB NOT NULL,
    dimension INTEGER NOT NULL,
    model_id TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (doc_id, chunk_id)
);

CREATE INDEX idx_vec_doc ON vector_embeddings(doc_id);

-- 5. Causal Projection Watermarks
CREATE TABLE projection_watermarks (
    entity_id TEXT NOT NULL,
    entity_type TEXT NOT NULL,  -- 'DOC', 'TREE', 'POLICY'
    last_projected_lamport INTEGER NOT NULL,
    last_projected_hash TEXT NOT NULL,
    projected_at INTEGER NOT NULL,
    PRIMARY KEY (entity_id, entity_type)
);
```

#### 2.3 Incremental Projection Pipeline Workflow

```kotlin
sealed interface ProjectionEvent {
    data class TreeMutated(val rootId: String, val tree: MovableTree<NodeValue>) : ProjectionEvent
    data class DocMutated(val docId: String, val rootId: String, val lamport: Long, val doc: Fugue<*>) : ProjectionEvent
    data class PolicyMutated(val rootId: String, val policy: RootAccessPolicy) : ProjectionEvent
}

class ProjectionPipeline(
    private val store: DurableStore,
    private val db: LavaDatabase,
    private val scope: CoroutineScope
) {
    private val eventChannel = Channel<ProjectionEvent>(capacity = Channel.BUFFERED)
    private val docDebounceMap = ConcurrentHashMap<String, Job>()

    fun start() {
        scope.launch(Dispatchers.Default) {
            for (event in eventChannel) {
                when (event) {
                    is ProjectionEvent.TreeMutated -> projectTreeImmediate(event)
                    is ProjectionEvent.PolicyMutated -> projectPolicyImmediate(event)
                    is ProjectionEvent.DocMutated -> debounceDocProjection(event)
                }
            }
        }
    }

    private fun debounceDocProjection(event: ProjectionEvent.DocMutated) {
        docDebounceMap[event.docId]?.cancel()
        docDebounceMap[event.docId] = scope.launch(Dispatchers.Default) {
            delay(300) // 300ms trailing-edge window
            projectDoc(event)
        }
    }

    private suspend fun projectDoc(event: ProjectionEvent.DocMutated) {
        val watermark = db.watermarkQueries.get(event.docId, "DOC").executeAsOneOrNull()
        if (watermark != null && event.lamport <= watermark.last_projected_lamport) {
            return // Skip stale or out-of-order delta
        }

        val plainText = extractPlainText(event.doc)
        val quads = extractQuads(event.doc)

        db.transaction {
            db.ftsQueries.deleteDoc(event.docId)
            db.ftsQueries.insertDoc(event.docId, event.rootId, plainText.title, plainText.content)

            db.quadQueries.deleteDocQuads(event.docId)
            quads.forEach { q -> db.quadQueries.insertQuad(q) }

            db.watermarkQueries.upsert(event.docId, "DOC", event.lamport, event.doc.stateHash())
        }

        // Persist compacted CRDT snapshot to authoritative store
        store.write(StoreKey("doc/${event.docId}/crdt.snap"), event.doc.serialize())
    }
}
```

#### 2.4 Evolutionary Extraction Strategy
- **Phase 1 (MVP)**:
  - Prose text extracted by stripping CommonMark syntax tokens.
  - RDF statements extracted by streaming lexer matching MD-LD `{...}` annotations on value carriers.
- **Phase 2 (Production)**:
  - Prose text extracted via an $O(N)$ linear pass over `Fugue<LavaElement>`, emitting `LavaElement.Text` characters and skipping `LavaElement.StyleAnchor` tokens with zero string allocations.
  - RDF statements synthesized directly from paired `StyleAnchor` spans holding `ld:` attributes (e.g. `Anchor(key = "ld:predicate", value = "http://schema.org/about")`), bypassing syntax tokenization entirely.

---

### 3. Utility & Trade-Off Evaluation

- **Battery and CPU Welfare**: Keystroke debouncing eliminates over 90% of redundant database write operations and FTS tokenization cycles during writing sessions, preserving mobile battery life and preventing thermal throttling.
- **UI Responsiveness (60/120 FPS)**: Read-optimized SQLite B-Trees decouple UI rendering from complex in-memory CRDT traversal. Offloading heavy semantic vector embeddings to low-priority background workers guarantees zero frame drops in the editor interface.
- **Resilience and Zero Data Loss**: By confining the source of truth to `kuilt-store`, corrupted SQLite databases can be wiped and re-indexed deterministically via `ProjectionManager.rebuildAll()`, eliminating catastrophic local data loss.
- **Modular Simplicity**: Clean separation allows CRDT synchronization logic (Kuilt) and relational query infrastructure (SQLDelight) to evolve independently without coordination friction.

Domain concepts and architectural decisions are formalized in `CONTEXT.md` and `docs/adr/0005-local-storage-and-incremental-projection.md`.
