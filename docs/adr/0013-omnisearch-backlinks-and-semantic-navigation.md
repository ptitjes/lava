# Omnisearch Command Palette, Backlinks Inspector, and Semantic Navigation

Lava establishes a composite, keyboard-driven Quick Switcher and Omnibar powered by Slack Circuit and SQLite FTS5, deterministic 3-tier fragment deep-linking across Linked Data entity anchors, CommonMark heading slugs, and CRDT sequence anchors with animated visual attention pulses, a secondary Quad Store inspector sidebar for bidirectional backlinks, semantic predicates, and unlinked mentions with one-click conversion, and a coalesced bidirectional navigation history stack with dynamic breadcrumb tracking.

## Status

Accepted

## Context

Fast, associative information retrieval and deterministic navigation are critical for personal productivity and collaborative knowledge synthesis. Naive search and navigation implementations introduce severe cognitive friction and technical vulnerabilities:
1. **Search Latency & UI Thread Starvation**: Executing full-text scans or unthrottled disk queries directly on the UI thread causes perceptible input lag, dropped frames, and user frustration during rapid keystrokes.
2. **Relevance Misalignment & Cognitive Load**: Flat keyword search results that fail to account for structural hierarchy, recency, or pinned offline availability force users to hunt through irrelevant results, wasting cognitive bandwidth.
3. **Fragile Fragment Navigation**: Sub-document deep links (`<docid>#<fragment>`) without deterministic resolution rules fail or become ambiguous when document headings, Linked Data entity declarations, and collaborative CRDT spans collide or shift during concurrent editing.
4. **Epistemic Silos & Broken Associative Discovery**: Without automated backlink indexing, predicate grouping, and fuzzy unlinked mention detection, related knowledge remains isolated across disconnected documents.
5. **Navigational Disorientation**: Uncontrolled history stacks that record every minor scroll event flood back/forward buffers, making historical backtracking erratic and disorienting.

## Decisions

1. **Omnibar & Quick Switcher (`Cmd+P` / `Cmd+K`) Composite Search Engine**:
   - **Circuit Architecture**: Mediated by `SearchRepository` in `core` wrapping SQLDelight reactive queries with 50ms keystroke debounce, emitting immutable `OmnibarUiState` to a centered modal dialog (`OmnibarScreen`) within the `Workbench Shell`.
   - **Composite Search Modalities**: Supports default multi-criteria search (title prefix + BM25 full-text), path alias filtering (`@` or `lava:<userId>/<root>/<path>`), action command execution (`>`), and an empty-query recency buffer (MRU quick switcher).
   - **Utility-Calibrated Composite Scoring**: Ranks candidate documents using an aggregate utility function: exact title prefix (+1000), word-boundary title match (+500), path alias match (+300), normalized BM25 score (0–300), exponential recency decay ($\tau = 7\text{ days}$, up to +200), and Pinned Node offline boost (+150).
   - **SQLDelight & FTS5 Snippets**: Matches execute over `fts_documents`, extracting context snippets with `<mark>` tags styled according to `LavaTheme.colors.highlightBackground`.

2. **Deterministic 3-Tier Fragment Navigation & Visual Focus**:
   - **3-Tier Resolution Hierarchy**: Resolves deep-link targets (`<docid>#<fragment>`) in strict deterministic priority:
     1. *Linked Data Entity IRIs & Anchors* (`#=IRI` or local `#=entity-id`): Matches semantic value carriers or entity declarations indexed in the `Quad Store`.
     2. *CommonMark Heading Slugs* (`#heading-slug`): Matches normalized heading text with numeric suffix disambiguation (`-1`, `-2`) for duplicate titles.
     3. *CRDT Span / Fugue Anchor Identifiers* (`#a:peerId-seq`): Resolves directly to precise sequence element positions in `kuilt-ext-rich-text`.
   - **Target Anchor Highlight Pulse**: Smoothly scrolls the target block into the viewport using `FastOutSlowInEasing`, accompanied by a non-intrusive accent highlight pulse (300ms fade-in, 1200ms hold, 500ms fade-out) to establish immediate spatial orientation without interrupting reading flow.
   - **Deep Link Ingestion**: Provides quick copy actions for permanent Canonical URLs (`lava:doc:<docId>#<fragment>`) and human-readable Path Aliases (`lava:<userId>/<root>/<path>#<fragment>`).

3. **Backlinks & Linked Data Inspector (Secondary Inspector Panel)**:
   - **Dedicated Inspector Sidebar (280–360dp)**: Positioned in the right zone of the `Workbench Shell`, querying the derived SQLite `Quad Store` (`ld_quads`) and FTS Index (`fts_documents`).
   - **Four-Section Analytical Decomposition**:
     - *Incoming References (Backlinks)*: Discovers all documents and specific blocks linking to the active `DocId` or its defined entity IRIs, grouped by source document with collapsible block context snippets.
     - *Outgoing References*: Enumerates explicit document links, canonical URLs, and external web URIs referenced within the current document.
     - *Semantic Assertions by Predicate (`?pred`)*: Displays structured RDF quads where the document or internal entity acts as subject or object, categorized by semantic predicate (e.g., `rdf:type`, `skos:related`, custom domain predicates) rendered as interactive `Semantic Pill` elements.
     - *Unlinked Mentions (Fuzzy Mentions)*: Automated background FTS query discovering text occurrences of the current document title or path aliases in other documents lacking an explicit link anchor.
   - **One-Click Bi-directional Linking & Entity Conversion**:
     - *Link Document*: Converts plain text mentions into canonical Markdown links (`[Title](lava:doc:<targetDocId>)`).
     - *Convert to Entity*: Wraps text with paired MD-LD anchors (`{=targetIRI}` or `{+targetIRI ?predicate}`).
     - All conversions execute as an atomic `UndoGroup` via `DocumentRepository`.

4. **Navigation History & Dynamic Breadcrumb Trails**:
   - **Bi-directional Navigation History Stack**: Maintains an in-memory `backStack` and `forwardStack` of navigation snapshots (`NavPosition(docId, rootId, blockId, entityOffset, scrollOffset, timestamp)`), navigable via `Cmd+[` / `Ctrl+[` (Back) and `Cmd+]` / `Ctrl+]` (Forward).
   - **Spatial & Temporal Coalescing**: Consecutive scrolls within the same document inside a 10-second window or within 3 adjacent blocks coalesce into a single history entry, preventing stack flooding while preserving intentional jumps across documents or sections.
   - **Dynamic Viewport-Spied Breadcrumb Header**: Renders an interactive path trail (`[Root Name] > [Parent Folder] > ... > [Doc Title] # [Active Heading]`) in the workbench header. Clicking ancestor segments opens lateral dropdown menus of sibling Tree Nodes; trailing heading fragments update dynamically as the user scrolls past heading blocks.
   - **Recent Document Quick-Pick Buffer (`Ctrl+Tab` / `Cmd+E`)**: Presents an interactive MRU switcher overlay for instantaneous toggling between recently visited documents.
