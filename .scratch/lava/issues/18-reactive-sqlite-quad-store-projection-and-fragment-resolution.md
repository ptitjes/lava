# 18: Reactive SQLite Quad Store Projection and Fragment Resolution

**What to build:** Researchers and knowledge workers can query backlink and semantic graph relationships across all documents with sub-millisecond query performance, and navigate to paragraphs using deterministic fragment URLs (`<docId>#<fragment>`), while empty entity spans emit zero phantom graph assertions.

**Blocked by:** 17: Extensible Anchor CRDT Payloads and MD-LD Syntactic Translation

**Status:** ready-for-agent

- [ ] Semantic annotations project into SQLite `ld_quads` table with indexed `(subject, predicate, object)` indices (SPO, OPS, PSO).
- [ ] If the text carrier inside an entity span is deleted, the projection emits zero RDF quads to prevent phantom assertions.
- [ ] Fragment URLs (`<docId>#<fragment>`) resolve deterministically in priority order: first against Linked Data entity IRIs/anchors, second against CommonMark heading slugs, and third against CRDT span identifiers.
- [ ] Graph query methods on `LavaEngine` return forward connections, backlinks, and typed relationships.
- [ ] End-to-end tests verify quad store query performance and fragment resolution accuracy.
