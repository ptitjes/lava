# 18: Reactive SQLite Quad Store Projection and Fragment Resolution

**What to build:** Researchers and knowledge workers can query backlink and semantic graph relationships across all documents with sub-millisecond query performance, and navigate to paragraphs using deterministic fragment URLs (`<docId>#<fragment>`), while empty entity spans emit zero phantom graph assertions.

**Blocked by:** 17: Extensible Anchor CRDT Payloads and MD-LD Syntactic Translation

**Status:** resolved

- [x] Semantic annotations project into SQLite `ld_quads` table with indexed `(subject, predicate, object)` indices (SPO, OPS, PSO).
- [x] If the text carrier inside an entity span is deleted, the projection emits zero RDF quads to prevent phantom assertions.
- [x] Fragment URLs (`<docId>#<fragment>`) resolve deterministically in priority order: first against Linked Data entity IRIs/anchors, second against CommonMark heading slugs, and third against CRDT span identifiers.
- [x] Graph query methods on `LavaEngine` return forward connections, backlinks, and typed relationships.
- [x] End-to-end tests verify quad store query performance and fragment resolution accuracy.

## Resolution

### Summary of Changes
- Added `QuadStoreProjection` — SQLite projection for `ld_quads` table with SPO/OPS/PSO indices, debounced updates, and graph query methods (forward connections, backlinks, typed relationships).
- Added `FragmentResolver` — deterministic fragment URL resolution with three-tier priority: entity IRIs, heading slugs, CRDT span IDs.
- Integrated both components into `LavaEngine` with public API methods (`indexDocumentQuads`, `forwardConnections`, `backlinks`, `typedRelationships`, `resolveFragment`, `flushQuadStore`).
- Wired `QuadStoreProjection.createTables` into `TreeProjection.createTables` for automatic table creation.
- Added `@Serializable` to `Quad` data class for serialization support.

### Key Files Touched
- `core/src/QuadStoreProjection.kt`: SQLite quad store projection with debounced updates and graph query methods
- `core/src/FragmentResolver.kt`: Deterministic fragment URL resolution with three-tier priority
- `core/src/LavaEngine.kt`: Integrated quad store and fragment resolver with public API methods
- `core/src/TreeProjection.kt`: Wired quad store table creation
- `core/src/MDLDSerializer.kt`: Added `@Serializable` to `Quad` data class
- `core/test/QuadStoreProjectionTest.kt`: Comprehensive test suite (122 tests) covering quad store projection, phantom assertion prevention, graph queries, fragment resolution, and end-to-end integration

### Verification Evidence
- Command: `./kotlin test -m core`
- Result: 122/122 tests passed, 0 failures
