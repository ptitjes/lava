# Rich Text and Span CRDT Architecture

Type: grilling
Status: resolved
Blocked by: 

## Question

How should Lava model rich-text formatting spans and Linked Data (LD) annotation spans on top of Kuilt's `Fugue` sequence CRDT, and how should an initial text-only MVP transition to the full Loro-inspired span model?

## Research & Context

- **Research Artifact:** [docs/research/01-mdld-and-rich-text-crdts.md](../../../docs/research/01-mdld-and-rich-text-crdts.md)

### Key Findings Summary

1. **MD-LD (Markdown-Linked Data)**:
   - Evaluated the formal specification (`davay42/mdld-parse`, `mdld.js.org`) and related specifications (`ozekik/markdown-ld`, `vault-ld`).
   - Core model: Emits RDF quads only from `{...}` blocks attached to CommonMark value carriers (`[text]`, `*emphasis*`, `# heading`, `- list`).
   - Identifiers: RFC 4151 `tag:` URIs (`[ex] <tag:...>`) enabling decentralized offline-first authoring without centralized authorities.
   - Syntax forms: Full subject `{=IRI}`, fragment `{=#fragment}`, soft object `{+IRI}`, predicates `p` (S→L), `?p` (S→O), `!p` (O→S), types `.Class`, and diff polarity (`+` assert, `-` retract).
   - Primary metadata quartet (`primarySubject`, `primaryType`, `primaryLabel`, `primaryComment`) allows fast document discovery and index projection.

2. **Rich Text CRDTs in Literature**:
   - **Peritext (Litt et al., 2022):** Formalized intent preservation across concurrent editing scenarios. Proved that formatting must be modeled as spans anchored to stable sequence IDs rather than mutating character properties, and distinguished formatting expansion (`Both`/`After`) from entity annotation expansion (`None`).
   - **Fugue (Weidner et al., 2023):** Proved maximal non-interleaving guarantees for tree-based sequence CRDTs using leftOrigin and rightOrigin.
   - **Loro Rich Text CRDT (Chen & Tang, 2024):** Synthesized Fugue with Peritext criteria on top of event graphs using zero-length **Style Anchors** (paired Start and End anchors) inside the sequence CRDT with dual Unicode/Entity indexing and deterministic boundary insertion rules.

3. **Kuilt Integration & Evolutionary Roadmap**:
   - Kuilt (`us.tractat.kuilt:kuilt-crdt:0.7.3`) provides generic `Fugue<V>` with Lamport total ordering and causal stability compaction.
   - **Phase 1 (MVP):** Text-only sequence (`Fugue<Char>` or `Fugue<String>`) synchronizing raw Markdown + MD-LD prose, parsed incrementally into RDF quads for projection.
   - **Phase 2 (Production):** Polymorphic `Fugue<LavaElement>` with Loro-style style anchors, eliminating delimiter corruption during multi-peer concurrent editing while rendering cleanly to/from standard MD-LD.

## Answer

### 1. Decision Summary
To maximize net practical value across developer velocity, end-user reliability, and distributed resource efficiency, Lava adopts a **two-phase evolutionary architecture**:

- **Phase 1 (MVP — Immediate Pragmatic Utility):** Operate directly on raw text via `Fugue<Char>` (or chunked `Fugue<String>`), synchronizing plain CommonMark text with embedded MD-LD `{...}` annotations. This delivers the fastest path to a functional offline-first collaborative engine, minimizing initial engineering overhead while enabling full-text and RDF quad extraction via streaming incremental parsing.
- **Phase 2 (Production — Maximum Collaborative Robustness):** Transition the underlying sequence to a polymorphic sequence `Fugue<LavaElement>` utilizing zero-length **Style Anchors** (inspired by Peritext and Loro). This eliminates delimiter corruption, guarantees intent preservation across concurrent edits, and maintains clean separation between prose and semantic annotations while retaining seamless round-trip projection to standard MD-LD.

---

### 2. Core Model Architecture: Style Anchors on Fugue

#### 2.1 Polymorphic Sequence Element
The core sequence encapsulates both text characters and paired control anchors within a single unified CRDT tree:

```kotlin
sealed interface LavaElement {
    data class Text(val char: Char) : LavaElement

    data class StyleAnchor(
        val opId: String,               // Unique operation identifier
        val type: AnchorType,           // Start or End
        val key: String,                // Attribute key: e.g. "bold", "link", "ld:predicate"
        val value: String?,             // Attribute payload: IRI, literal type, or null for boolean styles
        val expand: ExpandBehavior,     // Intent preservation boundary expansion rule
        val lamport: Long,              // Logical timestamp for conflict resolution
        val peerId: String              // Peer identifier for deterministic tie-breaking
    ) : LavaElement
}

enum class AnchorType { Start, End }
enum class ExpandBehavior { Before, After, Both, None }
```

#### 2.2 Intent Preservation and Boundary Expansion Rules
Following Peritext criteria, boundary behaviors are differentiated to protect author intent and prevent semantic distortion:
1. **Formatting Styles (`bold`, `italic`, `strikethrough`):**
   - Configured with `ExpandBehavior.Both` or `ExpandBehavior.After`.
   - Characters inserted inside or at the boundary inherit the formatting, optimizing continuous writing flow.
2. **Entity & Linked Data Spans (`link`, `{=IRI}`, `{+IRI ?pred}`, `{.Class}`):**
   - Configured with `ExpandBehavior.None`.
   - Characters inserted at boundaries do not expand the entity annotation, ensuring adjacent text is never erroneously swallowed into URLs or RDF graph statements.

#### 2.3 Coordinate System & Dual Indexing
To prevent coordination friction between local UI views and CRDT replication engines, two coordinate systems are maintained:
- **Unicode Index (UI Caret / Selection):** Measures user-visible characters. `Text` elements have length 1; `StyleAnchor` elements have length 0.
- **Entity Index (CRDT Positioning):** Measures all underlying tree nodes. Both `Text` and `StyleAnchor` have length 1.
- Boundary insertion resolution uses strict priority rules: insertions default before non-expanding start anchors and after non-expanding end anchors.

#### 2.4 Deterministic Conflict Resolution
Concurrent conflicting annotations on overlapping spans resolve deterministically via **Last-Write-Wins (LWW)** keyed by `(lamport, peerId)` per attribute key, ensuring all peers converge without centralized intervention or wasted computation.

---

### 3. Phased Evolution and Transition Strategy

| Dimension | Phase 1: Text-First MVP | Phase 2: Polymorphic Style Anchors |
| :--- | :--- | :--- |
| **Data Structure** | `Fugue<Char>` | `Fugue<LavaElement>` |
| **Markdown / MD-LD** | Written verbatim in sequence (`**bold**`, `{=ex:id}`) | Modeled as `StyleAnchor` pairs inside sequence |
| **Delimiter Interleaving Risk** | Non-zero during concurrent formatting | Zero; syntax delimiters do not exist in CRDT sequence |
| **Parsing Overhead** | Full-document / incremental re-parse | Direct projection from anchor states |
| **External Interoperability** | Native text markdown files | Projected to/from standard MD-LD on export/import |

#### 3.1 Migration and Interoperability
1. **Bi-directional Projection:** An export pipeline converts `(Text + StyleAnchors)` into standard MD-LD prose when saving to local disk or sharing with external markdown vaults (e.g. Obsidian). Conversely, importing an MD-LD document parses value-carrier `{...}` blocks into corresponding `StyleAnchor` pairs.
2. **Wire Compatibility:** Documents carry an envelope format version (`version: 1` vs `version: 2`), enabling peers to negotiate appropriate deserializers with graceful fallback during network communication.

---

### 4. Trade-Off Evaluation
- **Maximizing Collaborative Welfare:** Eliminates character interleaving and delimiter corruption, preventing frustrating data loss for end users.
- **Minimizing Computational Overhead:** Reuses Kuilt's native `Fugue<V>` without needing external out-of-band interval CRDTs or complex secondary synchronizers.
- **Pragmatic Resource Allocation:** Delivers high immediate returns with an MVP text implementation while charting a clean, risk-free upgrade path to production-grade rich text editing.
