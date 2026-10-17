# Omnisearch Command Palette, Backlinks Inspector, and Semantic Navigation

Type: grilling
Status: resolved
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

---

## Answer

### 1. Decision Summary

To maximize user utility, minimize cognitive search friction, and accelerate knowledge retrieval across decentralized, local-first document collections, Lava establishes an **Ultra-Responsive, Keyboard-Driven Omnisearch, Backlinks Inspector, and Semantic Navigation Architecture**:

1. **Omnibar & Quick Switcher (`Cmd+P` / `Cmd+K`) Composite Search Engine**:
   - **Multiplatform Circuit Architecture**: Mediated by `SearchRepository` in `core` wrapping SQLDelight reactive queries with a 50ms keystroke debounce, emitting immutable `OmnibarUiState` to a centered modal dialog (`OmnibarScreen`) within the `Workbench Shell`.
   - **Composite Query Modalities**:
     - *Default Mode*: Simultaneous prefix title search over `tree_nodes` and BM25-ranked full-text search over `fts_documents`.
     - *Path Alias Filtering Mode (`@` or `lava:<userId>/<root>/<path>`)*: Dynamically scopes search candidates within specific hierarchical subtrees or Roots.
     - *Action Command Mode (`>`)*: Instant execution of workbench actions (split editors, toggle theme, switch presence density mode, rebuild projection indices).
     - *Empty Query / Recency Mode*: Presents an unprompted, recency-biased MRU list of recently active documents for instantaneous context switching.
   - **Utility-Calibrated Composite Scoring Algorithm**: Combines exact title prefix matches (+1000), word-boundary title matches (+500), path alias matches (+300), normalized BM25 scores (0–300), recency exponential decay ($\tau = 7\text{ days}$, up to +200), and Pinned Node boosts (+150).

2. **Deterministic 3-Tier Fragment Navigation & Visual Focus**:
   - **Deterministic Resolution Hierarchy**: Navigating to deep links of the form `<docid>#<fragment>` resolves unambiguously in strict priority:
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

---

### 2. Omnibar & Quick Switcher (`Cmd+P` / `Cmd+K`) Composite Search Engine

#### 2.1 Multiplatform Circuit Architecture & Reactive State Binding

To maximize retrieval speed and guarantee zero UI jank during rapid typing, the Omnibar decouples search input collection from SQLite disk queries using a dedicated `SearchRepository` in `core` and a unidirectional Slack Circuit presenter.

```
┌────────────────────────────────────────────────────────────────────────┐
│                        OmnibarScreen (Circuit)                         │
│   Keyboard Input: Cmd+P / Cmd+K  ──►  Emits OmnibarUiEvent.QueryChanged │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                   OmnibarPresenter (Circuit Presenter)                 │
│   - Receives events                                                    │
│   - Applies 50ms trailing debounce                                     │
│   - Dispatches to SearchRepository via Dispatchers.IO                  │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                      SearchRepository (core)                           │
│   - SQLite FTS5 Query (fts_documents via SQLDelight)                  │
│   - Relational Metadata Query (tree_nodes, documents)                  │
│   - Composite Utility Ranking & Snippet Generation                     │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                       OmnibarUiState (Immutable)                       │
│   - activeQuery: String, mode: OmnibarMode, results: List<ResultItem>  │
│   - selectedIndex: Int, eventSink: (OmnibarUiEvent) -> Unit            │
└────────────────────────────────────────────────────────────────────────┘
```

```kotlin
sealed interface OmnibarMode {
    data object Default : OmnibarMode
    data class PathScoped(val pathPrefix: String) : OmnibarMode
    data object CommandAction : OmnibarMode
    data object RecentHistory : OmnibarMode
}

data class OmnibarUiState(
    val query: String,
    val mode: OmnibarMode,
    val results: ImmutableList<OmnibarResultItem>,
    val selectedIndex: Int,
    val isSearching: Boolean,
    val eventSink: (OmnibarUiEvent) -> Unit
) : CircuitUiState

sealed interface OmnibarUiEvent : CircuitUiEvent {
    data class QueryChanged(val newQuery: String) : OmnibarUiEvent
    data class SelectIndex(val index: Int) : OmnibarUiEvent
    data object NavigateUp : OmnibarUiEvent
    data object NavigateDown : OmnibarUiEvent
    data class Submit(val target: OmnibarResultItem, val disposition: OpenDisposition) : OmnibarUiEvent
    data object Dismiss : OmnibarUiEvent
}

enum class OpenDisposition {
    CURRENT_TAB,
    SPLIT_RIGHT,
    SPLIT_DOWN,
    NEW_WINDOW
}

sealed interface OmnibarResultItem {
    val id: String
    val score: Double

    data class DocumentResult(
        override val id: String,
        val docId: String,
        val title: String,
        val rootId: String,
        val rootName: String,
        val pathAlias: String,
        val docTypeId: String,
        val matchedSnippet: String?, // Formatted with <mark> tags
        val isPinned: Boolean,
        val lastAccessedMs: Long,
        override val score: Double
    ) : OmnibarResultItem

    data class HeadingResult(
        override val id: String,
        val docId: String,
        val documentTitle: String,
        val headingText: String,
        val headingSlug: String,
        val headingLevel: Int,
        val pathAlias: String,
        override val score: Double
    ) : OmnibarResultItem

    data class CommandResult(
        override val id: String,
        val label: String,
        val category: String,
        val icon: String,
        val accelerator: String?,
        val action: () -> Unit,
        override val score: Double
    ) : OmnibarResultItem
}
```

#### 2.2 Composite Query Parsing & Search Modalities

The Omnibar dynamically parses raw user input to determine the active modality and target scope:

1. **Command Action Mode (`>` prefix)**:
   - Triggered when the query begins with `>` (e.g., `>Split Editor Right`, `>Toggle Dark Theme`, `>Rebuild Search Projections`).
   - Filters the workbench command registry using fuzzy substring scoring over command titles and categories.
2. **Path Scoped Mode (`@` prefix or `lava:<userId>/<root>/<path>` pattern)**:
   - Triggered when typing `@` or an explicit path prefix (e.g., `@Personal/Notes/`, `@Research/`).
   - Resolves the prefix against the `tree_nodes` hierarchy in SQLite, restricting candidate document results to descendants of the matched folder or Root.
3. **Empty Query Mode (`""`)**:
   - When the search query is blank, the Omnibar displays the **Recent Document Buffer**: the top 10 most recently accessed or modified documents across all active Roots, ordered by last access timestamp with Pinned Nodes elevated to the top.
4. **Default Mode (Composite Search)**:
   - Parses the search string into query tokens.
   - Executes parallel multi-criteria lookups:
     - Exact title prefix matching in `documents` and `tree_nodes`.
     - FTS5 full-text matching in `fts_documents` using SQLite FTS5 prefix matching (`token*`).
     - Heading slug matching across extracted document outlines.

#### 2.3 Utility-Optimized Scoring and Multi-Tier Ranking Algorithm

To present the user with the highest-utility document candidate at index 0 on every keystroke, results are sorted by a composite ranking metric that balances lexical precision, semantic relevance, structural importance, and recency:

$$\text{Score}(d) = S_{\text{title}}(d) + S_{\text{path}}(d) + S_{\text{fts}}(d) + S_{\text{recency}}(d) + S_{\text{pinned}}(d)$$

1. **Title Matching Utility ($S_{\text{title}}$)**:
   - Exact case-insensitive title match: $+1000$ points.
   - Exact prefix match on title: $+800$ points.
   - Word-boundary prefix match (e.g., query `"crdt"` matching `"Collaborative CRDT Engine"`): $+500$ points.
   - Substring match: $+250$ points.
2. **Path Alias Matching Utility ($S_{\text{path}}$)**:
   - Query matches folder names in the document's path hierarchy: $+300$ points.
3. **Full-Text BM25 Relevance ($S_{\text{fts}}$)**:
   - Derived from SQLite FTS5 `bm25(fts_documents)` function.
   - Normalized logarithmically to a bounded scale: $S_{\text{fts}} = \min(300.0, \; \max(0.0, \; -1.0 \times \text{bm25\_score} \times 50.0))$.
4. **Temporal Recency Decay ($S_{\text{recency}}$)**:
   - Implements exponential half-life decay based on the time elapsed since last access ($\Delta t = t_{\text{now}} - t_{\text{access}}$) with a half-life of $\tau = 7\text{ days}$ ($604,800,000\text{ ms}$):
     $$S_{\text{recency}} = 200.0 \times \exp\left(-\frac{\Delta t}{\tau}\right)$$
   - Documents accessed within the last 5 minutes receive the full $+200$ boost; documents unread for a month decay to near zero.
5. **Structural Pinning Boost ($S_{\text{pinned}}$)**:
   - If the document resides inside a Pinned Node (explicitly marked for offline availability): $+150$ points.
   - Ensures critical reference material is preferentially surfaced over ephemeral notes.

#### 2.4 SQLDelight Query Pipeline & FTS5 Snippets

The search query executes directly against the local SQLite projection database on a background IO worker:

```sql
-- FTS5 Full-Text and Metadata Search Query
SELECT
    d.doc_id,
    d.title,
    d.root_id,
    r.root_name,
    d.path_alias,
    d.doc_type_id,
    d.is_pinned,
    d.last_accessed_ms,
    snippet(fts_documents, 1, '<mark>', '</mark>', '...', 16) AS matched_snippet,
    bm25(fts_documents) AS bm25_score
FROM fts_documents fts
JOIN documents d ON d.doc_id = fts.doc_id
JOIN roots r ON r.root_id = d.root_id
WHERE fts_documents MATCH :ftsQuery
ORDER BY bm25_score ASC
LIMIT 30;
```

#### 2.5 Omnibar Visual Anatomy, Result Row Layout, and Keyboard Ergonomics

```
┌────────────────────────────────────────────────────────────────────────┐
│ 🔍 search documents, headings, or type > for actions...       [Esc]    │
├────────────────────────────────────────────────────────────────────────┤
│ 📄 Collaborative CRDT Engine                          Personal/Arch   │
│    ...specification for paired <mark>crdt</mark> span anchors and...   │
├────────────────────────────────────────────────────────────────────────┤
│ 📄 CRDT Architecture and Span Model (Selected)         Research/Core   │
│    ...implements fugue sequence <mark>crdt</mark> with anchors...      │
├────────────────────────────────────────────────────────────────────────┤
│ 🏷️  # CRDT Convergence Guarantees                      (Heading)       │
│    in: Decentralized Storage Architecture              Research/Storage│
├────────────────────────────────────────────────────────────────────────┤
│ 📌 Local Storage and Projections                      Personal/Notes  │
├────────────────────────────────────────────────────────────────────────┤
│ ↵ Open   ⇥ Autocomplete   ⌘↵ Split Right   ⌥↵ Split Down   Esc Dismiss │
└────────────────────────────────────────────────────────────────────────┘
```

- **Geometry & Elevation**: Centered floating modal window positioned 15% from the top of the `Workbench Shell`. Width: 640dp; maximum height: 480dp. Elevation: 24dp shadow with a 1dp subtle border (`LavaTheme.colors.popupBorder`).
- **Input Field**: High-contrast, borderless text input with autocompletion hint ghosting. Cursor focus is locked immediately upon launch (`Cmd+P` / `Cmd+K`).
- **Result Row Anatomy**:
  - *Leading Glyph*: Icon indicating node type (`📄` for Markdown-LD DocRef, `🎨` for Canvas, `🏷️` for Headings, `⚡` for Command actions).
  - *Title & Path Alias*: High-contrast bold document title, accompanied on the right by a muted breadcrumb trail representing the Path Alias.
  - *Highlighted Snippet*: Formatted snippet extracted from `snippet(fts_documents)`, rendering matched terms wrapped in `<mark>` tags styled with `LavaTheme.colors.highlightBackground` (translucent amber) and `LavaTheme.colors.highlightText`.
- **Keyboard Ergonomics**:
  - `Up` / `Down` (or `Ctrl+P` / `Ctrl+N`): Moves selected row index with automatic viewport scroll lock.
  - `Enter`: Opens the selected document in the current active editor tab.
  - `Cmd+Enter` (`Ctrl+Enter`): Opens the selected document in a vertical split to the right (`SplitDisposition.RIGHT`).
  - `Option+Enter` (`Alt+Enter`): Opens in a horizontal split below (`SplitDisposition.DOWN`).
  - `Cmd+Shift+Enter`: Opens the document in a detached desktop window.
  - `Tab`: Autocompletes the search query with the selected document's title or path alias.
  - `Esc`: Instantly dismisses the palette and restores editor focus without latency.

---

### 3. Deterministic Fragment Navigation & Visual Focus

#### 3.1 3-Tier Deterministic Fragment Resolution Hierarchy

URLs in Lava frequently incorporate sub-document targets: `<docid>#<fragment>` (or via Path Alias: `lava:<userId>/<root>/<path>#<fragment>`). Because documents interleave prose headings, zero-length CRDT span anchors, and Linked Data semantic value carriers, fragment resolution must be strictly deterministic to avoid broken navigation:

```
                  ┌─────────────────────────────────────┐
                  │    Target: <docId>#<fragment>       │
                  └──────────────────┬──────────────────┘
                                     │
                                     ▼
                ┌─────────────────────────────────────────┐
                │ 1. Linked Data Entity IRI / Anchor?     │
                │    Matches Quad Store subject/entity?   │
                └────────────┬────────────────────────────┘
                             │
                    YES ─────┴───── NO
                    │               │
                    ▼               ▼
          ┌──────────────────┐  ┌─────────────────────────────────────────┐
          │ Scroll to Entity │  │ 2. CommonMark Heading Slug?             │
          │ Anchor in Block  │  │    Matches normalized heading text?     │
          └──────────────────┘  └────────────┬────────────────────────────┘
                                             │
                                    YES ─────┴───── NO
                                    │               │
                                    ▼               ▼
                          ┌──────────────────┐  ┌─────────────────────────┐
                          │ Scroll to Header │  │ 3. CRDT Span Anchor ID? │
                          │ Block Container  │  │    Matches Fugue NodeId?│
                          └──────────────────┘  └────────────┬────────────┘
                                                             │
                                                    YES ─────┴───── NO
                                                    │               │
                                                    ▼               ▼
                                          ┌──────────────────┐  ┌─────────┐
                                          │ Scroll to Offset │  │ Fallback│
                                          │ within Fugue Seq │  │ Top Doc │
                                          └──────────────────┘  └─────────┘
```

1. **Priority 1: Linked Data Entity IRIs & Anchors (`#=IRI` or `#=entity-id`)**:
   - Evaluated first to prioritize explicit knowledge-graph semantic targets.
   - Matches against entity declarations defined in MD-LD value carriers (`{=IRI}` or `{=local-id}`).
   - Resolves via `QuadStore.findEntityAnchor(docId, fragment)`.
2. **Priority 2: CommonMark Heading Slugs (`#heading-slug`)**:
   - Matches normalized document heading titles.
   - *Slug Normalization Rules*: Lowercase, replace whitespace with hyphens (`-`), strip punctuation characters (except alphanumeric, hyphen, and underscore).
   - *Disambiguation*: If identical headings exist within the same document (e.g., multiple `## Overview` sections), headings receive sequential zero-based numerical suffixes: `#overview`, `#overview-1`, `#overview-2`.
3. **Priority 3: CRDT Span / Fugue Anchor Identifiers (`#a:peerId-seq` or `#op:123`)**:
   - Matches precise zero-length `Anchor` tokens or Fugue element IDs in `kuilt-ext-rich-text`.
   - Used for fine-grained collaborative comment threads, remote presence jump targets, or programmatic deep-linking.
4. **Fallback Handling**:
   - If no fragment target matches (e.g., target was deleted in a recent collaborative edit), the document opens at the top (offset 0), and an unobtrusive notification appears in the status bar: `"Fragment '#...' not found in document"`.

#### 3.2 Smooth Viewport Scrolling & Anchor Highlighting Pulse

When a deep link or fragment navigation executes:
1. **Target Identification**: The `NavigationManager` queries the active `DocumentSession` to obtain the target `BlockId` and character offset.
2. **Smooth Viewport Alignment**: The editor `LazyColumn` animates to scroll the target block into view using a custom easing curve:
   ```kotlin
   editorScrollState.animateScrollToItem(
       index = targetBlockIndex,
       scrollOffset = -64 // 64dp top margin padding for breathing room
   )
   ```
3. **Attention Pulse Animation**:
   - The targeted block or inline span activates a transient visual highlight:
     - *Phase 1 (Fade In, 300ms)*: Background animates from transparent to 25% opacity accent color (`LavaTheme.colors.selectionHighlight`).
     - *Phase 2 (Sustain, 1200ms)*: Highlight remains steadily visible while the user reads.
     - *Phase 3 (Fade Out, 500ms)*: Linearly fades back to transparent.
   - This pulse prevents orientation disorientation without leaving permanent visual artifacts on the rendered text.

---

### 4. Backlinks & Linked Data Inspector (Secondary Inspector Panel)

#### 4.1 Quad Store Inspection Architecture & Secondary Sidebar Layout

To maximize associative discovery, Lava provides a dedicated **Secondary Inspector** panel docked on the right side of the `Workbench Shell` (width: 280–360dp, toggled via `Cmd+Option+B`).

```
┌────────────────────────────────────────────────────────┐
│ 🔍 Document Inspector                         [⇥] [✕] │
├────────────────────────────────────────────────────────┤
│ ▼ INCOMING REFERENCES (Backlinks)                  (3) │
│   ▼ 📄 Decentralized Storage Architecture              │
│     "...in accordance with [Lava Addressing Model]..." │
│   ▼ 📄 UI Architecture & Circuit Presenters            │
│     "...references [Lava Addressing Model] for URLs..."│
├────────────────────────────────────────────────────────┤
│ ▼ OUTGOING REFERENCES                              (2) │
│   • 📄 MovableTree CRDT Hierarchy                      │
│   • 🌐 https://w3.org/TR/rdf11-concepts/               │
├────────────────────────────────────────────────────────┤
│ ▼ LINKED DATA ASSERTIONS (Quad Store)              (4) │
│   • ?rdf:type ──► :SpecificationDocument               │
│   • ?skos:related ──► :TreeCRDTArchitecture            │
│   • ?dc:creator ──► user:did:key:z6Mku...              │
├────────────────────────────────────────────────────────┤
│ ▼ UNLINKED MENTIONS                                (2) │
│   ▼ 📄 Weekly Engineering Sync Notes                   │
│     "...we reviewed Lava Addressing Model yesterday..."│
│     [+ Link Document]   [+ Annotate as Entity]         │
└────────────────────────────────────────────────────────┘
```

#### 4.2 Four-Section Inspector Decomposition

1. **Incoming References (Backlinks)**:
   - Queries the SQLite `Quad Store` (`ld_quads`) for all statements where `object = "lava:doc:<currentDocId>"` or `object = "<currentDocEntityIRI>"`:
     ```sql
     SELECT
         q.subject_doc_id,
         d.title AS source_title,
         d.path_alias AS source_path,
         q.block_id,
         q.context_snippet
     FROM ld_quads q
     JOIN documents d ON d.doc_id = q.subject_doc_id
     WHERE q.object = :currentDocIri OR q.object = :canonicalDocUrl
     ORDER BY d.last_accessed_ms DESC;
     ```
   - Displays results clustered by source document. Clicking a backlink snippet instantly navigates to that source document and scrolls directly to the linking block.
2. **Outgoing References**:
   - Enumerates all forward document links (`lava:doc:<targetDocId>`), path aliases, and external HTTPS URLs contained in the active document's rich-text AST.
   - Enables rapid auditing of document dependencies and citations.
3. **Linked Data Assertions by Predicate (`?pred`)**:
   - Groups all RDF quads extracted from MD-LD value carriers (`{=IRI}`, `{+IRI ?predicate}`) within the current document.
   - Categorized by predicate (`rdf:type`, `skos:broader`, `dc:creator`, custom ontology properties).
   - Rendered as compact `Semantic Pill` elements that allow clicking to inspect ontology definitions or navigate to linked entities.
4. **Unlinked Mentions (Fuzzy Mentions)**:
   - Automatically executes a background FTS5 query scanning for occurrences of the document's title or path aliases in other documents where an explicit link anchor does not exist:
     ```sql
     SELECT
         d.doc_id,
         d.title,
         snippet(fts_documents, 1, '<mark>', '</mark>', '...', 12) AS context_snippet,
         fts.rowid
     FROM fts_documents fts
     JOIN documents d ON d.doc_id = fts.doc_id
     WHERE fts_documents MATCH :exactTitleQuery
       AND d.doc_id != :currentDocId
       AND d.doc_id NOT IN (
           SELECT subject_doc_id FROM ld_quads WHERE object = :canonicalDocUrl
       )
     LIMIT 20;
     ```

#### 4.3 One-Click Bi-directional Linking & Entity Conversion

When reviewing unlinked mentions in the inspector sidebar, users are provided with frictionless conversion actions:

1. **`[+ Link Document]` Action**:
   - Replaces the plain text match in the target document with a canonical Markdown link: `[<Matched Title>](lava:doc:<currentDocId>)`.
   - Dispatches a transactional edit via `DocumentRepository` targeting the remote document without requiring the user to switch tabs.
   - Wrapped inside a dedicated `UndoGroup` in the local undo stack.
2. **`[+ Annotate as Entity]` Action**:
   - Wraps the matched plain text with paired Linked Data semantic anchors: `{=<currentDocIri> <Matched Text>}` or `{+<currentDocIri> ?relatedTo <Matched Text>}`.
   - Immediately schedules a debounced update in the `Projection Pipeline`, refreshing the `Quad Store` with the newly synthesized RDF triple.

---

### 5. Navigation History & Breadcrumb Trails

#### 5.1 Bi-directional Navigation History Stack & Spatial Coalescing

To eliminate navigation fatigue and support seamless context switching across multi-document investigations, Lava implements an in-memory browser-grade navigation history stack:

```kotlin
data class NavEntry(
    val docId: String,
    val rootId: String,
    val blockId: BlockId?,
    val entityOffset: Int?,
    val scrollOffset: Int,
    val timestampMs: Long
)

class NavigationHistoryManager {
    private val backStack = ArrayDeque<NavEntry>()
    private val forwardStack = ArrayDeque<NavEntry>()
    private var currentEntry: NavEntry? = null

    fun navigateTo(newEntry: NavEntry) {
        val current = currentEntry
        if (current != null) {
            // Coalescing Rule: Same document navigation within 10s or 3 blocks coalesces
            val isSameDoc = current.docId == newEntry.docId
            val isRecent = (newEntry.timestampMs - current.timestampMs) < 10_000L
            val isMinorScroll = Math.abs(current.scrollOffset - newEntry.scrollOffset) < 300

            if (!(isSameDoc && (isRecent || isMinorScroll))) {
                backStack.addLast(current)
                if (backStack.size > MAX_HISTORY_ENTRIES) backStack.removeFirst()
                forwardStack.clear()
            }
        }
        currentEntry = newEntry
    }

    fun goBack(): NavEntry? {
        if (backStack.isEmpty()) return null
        val target = backStack.removeLast()
        currentEntry?.let { forwardStack.addLast(it) }
        currentEntry = target
        return target
    }

    fun goForward(): NavEntry? {
        if (forwardStack.isEmpty()) return null
        val target = forwardStack.removeLast()
        currentEntry?.let { backStack.addLast(it) }
        currentEntry = target
        return target
    }

    companion object {
        private const val MAX_HISTORY_ENTRIES = 100
    }
}
```

- **Keyboard Accelerators**:
  - `Cmd+[` / `Ctrl+[`: Navigates backward in history (`goBack()`).
  - `Cmd+]` / `Ctrl+]`: Navigates forward in history (`goForward()`).
  - Mouse Navigation: Full support for thumb side buttons (`XButton1` / `XButton2`) on desktop mice.

#### 5.2 Dynamic Viewport-Spied Breadcrumb Header

The header toolbar of the active editor pane displays an interactive, dynamic breadcrumb trail reflecting both hierarchical location and current viewport reading position:

```
[Personal Root] ▾  /  [Research] ▾  /  [CRDT Architecture] ▾  #  [Span Anchors]
```

1. **Hierarchical Segments**:
   - Displays the Root name and ancestor Folders leading to the document.
   - Clicking any ancestor breadcrumb segment opens a Jewel context popover listing sibling Tree Nodes in that folder, allowing instantaneous lateral navigation without opening the sidebar navigator.
2. **Document Title Segment**:
   - Clicking the title segment displays document metadata (DocId, DocTypeId, Pinned Node status, Canonical URL, Path Alias, last modified timestamp) and an option to trigger inline renaming.
3. **Viewport Heading Spy (# Segment)**:
   - A trailing `# [Heading]` fragment automatically tracks the topmost visible heading block in the editor viewport as the user scrolls.
   - Clicking the heading fragment opens a floating table of contents popover showing the entire document outline for fast intra-document jumping.

#### 5.3 Recent Document Quick-Pick Buffer (`Ctrl+Tab` / `Cmd+E`)

For ultra-rapid switching between two or three active working documents (e.g., comparing specifications with implementation notes):
- Pressing `Ctrl+Tab` or `Cmd+E` displays a lightweight, centered MRU switcher overlay.
- Holding `Ctrl` (or `Cmd`) and repeatedly tapping `Tab` cycles through the most recently active documents in reverse chronological order.
- Releasing the modifier key immediately switches to the selected document, maintaining full tab and cursor restoration.
