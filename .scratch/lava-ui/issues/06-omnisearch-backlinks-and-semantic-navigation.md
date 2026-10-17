# Omnisearch Command Palette, Backlinks Inspector, and Semantic Navigation

Type: grilling
Status: unclaimed
Blocked by: 01

## Question

How should the global Quick Switcher / Omnibar and document inspector leverage derived SQLite projections (FTS5 full-text, Linked Data quad store, and vector embeddings) for keyboard-driven document switching, backlink navigation, and fragment resolution?

## Context & Objectives

To maximize information retrieval speed, optimize associative knowledge discovery, and eliminate context-switching waste:
1. **Omnibar & Quick Switcher (`Cmd+P` / `Cmd+K`)**:
   - Design an ultra-responsive keyboard-centric palette providing instantaneous search results over local SQLite FTS5 indices.
   - Support composite search modes: exact title matching, dynamic path alias prefix filtering (`lava:<userId>/<root>/<path>`), full-text snippet matches with highlighted BM25 terms, and action command execution (`>`).
2. **Deterministic Fragment Navigation**:
   - Implement deep-linking navigation targeting `<docid>#<fragment>`, resolving fragment priority deterministically across Linked Data entity IRIs, heading slugs, and CRDT span anchors.
   - Smoothly scroll to and highlight targeted anchors without disorienting the reader.
3. **Backlinks & Linked Data Inspector**:
   - Detail the inspector sidebar view querying the SQLite quad store: incoming references, outgoing references, linked entities by semantic predicate (`?predicate`), and fuzzy unlinked text mentions.
   - Provide one-click bi-directional linking and entity conversion directly from unlinked mentions.
4. **Navigation History & Breadcrumb Trails**:
   - Implement navigational stack history (`Cmd+[` / `Cmd+]`), breadcrumb trails showing hierarchical location within active tree roots, and recent document quick-pick buffers.
