# Research: MD-LD (Markdown-Linked Data) and Rich Text CRDTs in the Literature

**Date:** 2026-10-16  
**Context:** Lava Headless Core Architecture — Decision Ticket 01 ([Rich Text and Span CRDT Architecture](../../.scratch/lava/issues/01-rich-text-spans-crdt-model.md))  
**Authors/Investigators:** Lava Core Team  

---

## 1. Executive Summary

Lava's document model is defined in `docs/idea.md` as an offline-first **MD-LD CRDT** (Markdown-Linked Data Conflict-free Replicated Data Type):
- Underlying text sequence collaborating concurrently without central servers.
- Markdown-style rich-text formatting spans (bold, italic, headings, lists, links).
- Linked Data (LD) semantic annotation spans (RDF subjects, objects, properties, types, and fragments).
- Local-first incremental projection into full-text search, semantic vector stores, and RDF knowledge graphs.

This research investigates the two foundational pillars from primary sources:
1. **MD-LD (Markdown-Linked Data)**: Formal grammar, value-carrier attachment, predicate directionality, prefix folding, and round-trip parsing guarantees.
2. **Rich Text CRDTs in the Literature**: Intent preservation models, the interleaving anomaly, the Peritext criteria, and Loro's Fugue-based Style Anchors architecture.
3. **Application to Kuilt (`us.tractat.kuilt:kuilt-crdt`)**: Concrete data structures and a phased evolutionary roadmap transitioning from an initial text-only MVP to a full rich-text and semantic span CRDT.

---

## 2. Markdown-Linked Data (MD-LD)

### 2.1 The Core Concept and Primary Sources

- **Primary Source:** MD-LD Specification & Parser (`davay42/mdld-parse`, [mdld.js.org](https://mdld.js.org/))
- **Secondary References:** `markdown-ld` ([ozekik/markdown-ld](https://github.com/ozekik/markdown-ld)), Vault-LD ([The-Knowledge-Graph-Guys/vault-ld](https://github.com/The-Knowledge-Graph-Guys/vault-ld))

Traditional systems separate human prose from machine knowledge graphs: human prose lives in documents, while semantics live in hidden application databases or APIs. Serialization formats like Turtle are human-writeable but awkward for prose, JSON-LD is machine-oriented, and RDFa couples semantics strictly to HTML markup.

**MD-LD** defines a deterministic, streaming-friendly semantic annotation layer for CommonMark Markdown that emits standard RDF quads **only** from explicit `{...}` annotation blocks attached to natural prose.

```markdown
[ex] <tag:didier@example.com,2026:notes/>

# Project Alpha {=ex:alpha .schema:Project label}

Led by [Didier] {+ex:didier ?schema:lead} with status [active] {ex:status}.
```

### 2.2 Grammar and Syntax Rules

#### 2.2.1 Value Carriers and Attachment Rules
An annotation block `{...}` attaches to exactly one **value carrier**:
- **Inline Carriers:**
  - `[text] {...}` — bracketed text
  - `*text* {...}` or `_text_ {...}` — emphasis
  - `**text** {...}` or `__text__ {...}` — strong
  - `` `text` {...}`` — inline code
- **Block Carriers:**
  - `# Heading {...}` — heading text
  - `- item {...}` — list item
  - `> quote {...}` — blockquote
  - ````lang {...}```` — code block
- **Media/Link Carriers:**
  - `<URL> {...}` — explicit URL
  - `[label](URL) {...}` — CommonMark link
  - `![alt](URL) {...}` — image

**Attachment Rule:** `{...}` must immediately follow the value carrier (or attach to the nearest preceding carrier). If attachment is ambiguous, conformant processors emit no quads.

#### 2.2.2 Context and Prefix Folding
Prefixes map compact identifiers (CURIEs) to IRIs:
```markdown
[ex] <tag:alice@example.com,2026:>
[schema] <https://schema.org/>
```
MD-LD adopts RFC 4151 `tag:` URIs (`tag:<author>,<date>:<path>`) for self-sovereign identity without requiring a centralized DNS or Web registry. This directly matches Lava's P2P offline identity model.

#### 2.2.3 Subject Declarations and Fragments
- **Persistent Subject:** `{=IRI}` sets the current subject for subsequent statements until changed.
- **Fragment Subject:** `{=#fragment}` creates `currentSubjectBase#fragment`.
- **Soft Object IRI (Temporary):** `{+IRI}` declares a temporary object resource for the current carrier without altering the persistent subject.
- **Soft Fragment (Temporary):** `{+#fragment}` creates a temporary fragment relative to the current subject base.

#### 2.2.4 Predicate Forms and Directionality
MD-LD specifies three concise predicate forms:
1. `p` (**S → L**): Subject to Literal. The literal value is extracted directly from the attached value carrier.
   - Example: `[2026-10-16] {schema:date ^^xsd:date}` emits `<Subject> <schema:date> "2026-10-16"^^xsd:date`.
2. `?p` (**S → O**): Subject to Object resource.
   - Example: `[Bob] {+ex:bob ?schema:knows}` emits `<Subject> <schema:knows> <ex:bob>`.
3. `!p` (**O → S**): Object to Subject (reverse relationship).
   - Example: `[Lava] {+ex:org !schema:member}` emits `<ex:org> <schema:member> <Subject>`.

#### 2.2.5 Types and Modifiers
- `.Class` declares an `rdf:type` statement: `S rdf:type prefix:Class`.
- `^^datatype` declares literal datatypes (e.g. `^^xsd:integer`, `^^xsd:dateTime`).
- `@lang` declares language tags (e.g. `@en`, `@fr`).

#### 2.2.6 Diff Polarity and Live-State Routing
MD-LD supports diff authoring using polarity prefixes:
- `+` (default): Asserts a quad into the graph.
- `-`: Retracts a quad (`-p`, `-?p`, `-!p`, `-.Class`).
- Invariant: `quads ∩ remove = ∅`.

#### 2.2.7 Primary Metadata Quartet
Single-pass parsing extracts document identity without scanning the entire graph:
1. `primarySubject`: First non-fragment `{=subject}`.
2. `primaryType`: First `.Class` declaration.
3. `primaryLabel`: First literal annotated with `{label}`.
4. `primaryComment`: First literal annotated with `{comment}`.

### 2.3 Structural Comparison of Markdown + Linked Data Approaches

| Feature | MD-LD (`davay42/mdld-parse`) | Markdown-LD (`ozekik/markdown-ld`) | Vault-LD (`vault-ld`) |
| :--- | :--- | :--- | :--- |
| **Granularity** | Inline value-carrier annotations (`[text] {...}`) | Structural headings (`## Entity`, `### Predicate`) | Document-level YAML frontmatter |
| **Human Prose Flow** | Uninterrupted natural Markdown prose | Literate Turtle code blocks | Frontmatter block followed by markdown |
| **Identity Model** | RFC 4151 `tag:` URIs & `{=IRI}` | `@base` and heading-based URIs | Vault-relative path & `@context` |
| **Fragment Links** | First-class `{=#fragment}` | Markdown anchor headers | Wiki-links `[[note#heading]]` |
| **Suitability for Lava** | **Exact match**: supports inline spans, rich text, and fragment addressing. | Too rigid; formats document as a visual outline. | Useful for file frontmatter, but lacks inline span semantics. |

---

## 3. Rich Text CRDTs in the Literature

### 3.1 The Fundamental Challenge

Collaborative text editing algorithms must handle two concurrent operations:
1. **Inserting / Deleting text characters.**
2. **Applying / Removing formatting attributes** (bold, italic, comments, hyperlinks) over ranges of text.

Early approaches attempted two naive patterns:
- **Direct Markdown string merging:** Peers insert raw characters like `**` or `_`. If peer A bolds `"quick fox"` while peer B concurrently edits `"quick"` to `"fast"`, delimiter characters interleave, resulting in syntax corruption (e.g., `**The **fast fox`).
- **Character-property tagging (RGA / LWW per character):** Attaching format properties directly to character objects. When a user types a new character inside a bold range, determining whether the new character inherits bold depends on non-commutative local context, causing style splitting or dropped marks.

### 3.2 Peritext: Intent Preservation for Rich Text

- **Primary Source:** *Peritext: A CRDT for Collaborative Rich Text Editing* (Geoffrey Litt, Sarah Lim, Martin Kleppmann, Peter van Hardenberg — ACM CSCW/OOPSLA 2022).

Peritext formulated the first rigorous specification of **intent preservation** in collaborative rich text:

1. **Concurrent Formatting and Insertion:**
   - Text: `"Hello World"`
   - Peer A concurrently bolds: `"**Hello World**"`
   - Peer B concurrently inserts: `"Hello New World"`
   - *Expected merged result:* `"**Hello New World**"` (the inserted text inside the formatted range inherits the formatting).
2. **Overlapping Concurrent Formatting:**
   - Text: `"The quick fox jumped"`
   - Peer A bolds: `"The quick"`
   - Peer B bolds: `"quick fox jumped"`
   - *Expected merged result:* `"**The quick fox jumped**"` (a single unified bold range without gaps or duplication).
3. **Concurrent Format and Delete:**
   - Deleting formatted characters leaves the remaining formatted characters intact.
4. **Boundary Behavior (Expansion Rules):**
   - When a user types immediately at the edge of a format span, different mark types require different expansion semantics:
     - **Formatting marks (bold, italic, underline):** Should expand (`Both` or `After`) so continued typing maintains the author's style.
     - **Entity annotations (hyperlinks, comment threads, footnotes):** Must **not** expand (`None`) so continued typing after a link does not swallow subsequent words into the URL.

Peritext achieves this by representing formatting as **inline formatting operations (spans)** anchored to stable character IDs (or tombstones) in the underlying sequence CRDT, rather than storing formatting on characters.

### 3.3 The Interleaving Anomaly and Fugue

- **Primary Source:** *The Art of the Fugue: Minimizing Interleaving in Collaborative Text Editing* (Matthew Weidner, Martin Kleppmann, Victor B. F. Gomes — arXiv:2305.00583, 2023).

Plain sequence CRDTs (such as RGA or Fractional Indexing) suffer from the **interleaving anomaly**: when two users concurrently type words at the same position (e.g., "Hello " and "Hi "), their characters can interleave into gibberish (e.g., "HHeil lo").

Fugue solves this by organizing characters into an explicit tree using:
- **Left Origin (`parent`, `side = Left`):** Children inserted after a descendant of parent.
- **Right Origin (`rightOrigin`, `side = Right`):** Sibling order tie-breaking based on original adjacent neighbours.
- **Maximal Non-Interleaving Guarantee:** Consecutive keystrokes from the same author form an unbroken tree branch that cannot be interleaved by concurrent inserts from other peers.

### 3.4 Loro's Rich Text CRDT: Style Anchors on Fugue

- **Primary Source:** *Introduction to Loro's Rich Text CRDT* (Zixuan Chen / Sepine, 2024; `crdt-richtext` crate, Loro Dev).

Loro adapted Peritext's intent preservation criteria to run seamlessly on top of any List CRDT (specifically Fugue) via **Style Anchors**:

#### 3.4.1 Style Anchors as Sequence Elements
Rather than storing formatting spans in an external lookup table, Loro inserts special zero-length control elements directly into the sequence CRDT:
- A formatting operation creates a **Start Anchor** and an **End Anchor**.
- Both anchors share the operation ID (`opId`), attribute key/value (`bold: true`, `link: "https://..."`), Lamport timestamp, and expansion behavior (`before`, `after`, `both`, `none`).

```
[StartAnchor(op1, bold=true, expand=both)] "Hello" [EndAnchor(op1)]
```

#### 3.4.2 Dual Indexing Abstraction
To reconcile user interactions with invisible control tokens, the data structure maintains two coordinate systems:
1. **Unicode Index:** Measures user-visible text characters. Style anchors have length `0`.
2. **Entity Index:** Measures both characters and style anchors. Characters have length `1`, and style anchors have length `1`.

#### 3.4.3 Boundary Insertion Resolution
When a user inserts text at a Unicode boundary that coincides with one or more style anchors, multiple potential insertion slots exist. Loro resolves the insertion slot deterministically:
- Rule 1: Insertions occur before a start anchor if the style does not expand backward.
- Rule 2: Insertions occur before end anchors of bold-like styles (`expand = after | both`).
- Rule 3: Insertions occur after end anchors of link-like styles (`expand = none | before`).
- *Priority:* Rule 1 takes precedence to prevent accidental creation of spurious spans.

#### 3.4.4 Convergence and Conflict Resolution
Because style anchors are elements in the underlying Fugue tree:
- Fugue guarantees **Strong Eventual Consistency** of both character text and style anchors.
- When multiple peers format the same text concurrently with conflicting values, the style with the highest `(lamport, peerId)` wins deterministically (Last-Write-Wins per attribute key).

---

## 4. Synthesis for Lava on Kuilt

### 4.1 Kuilt's Native Primitives (`us.tractat.kuilt:kuilt-crdt:0.7.3`)

Inspection of `us.tractat.kuilt.crdt.Fugue<V>` confirms:
- Generic value parameter `V`: supports arbitrary Kotlin types (`Char`, `String`, or polymorphic tokens).
- Lamport total ordering with deterministic tie-breaking.
- Causal stability garbage collection (`Fugue.compact` with `causalDots`).
- Incremental sequence maintenance via `FugueSeqState` (O(1) append performance).

### 4.2 Document Modeling Architecture Options

| Strategy | Sequence Type | Formatting / LD Representation | Pros | Cons |
| :--- | :--- | :--- | :--- | :--- |
| **Option A: Pure Raw Text MD-LD** | `Fugue<Char>` | Raw Markdown syntax characters and `{...}` blocks typed directly into the sequence. | Zero schema complexity; trivial text serialization; fast initial MVP. | High risk of delimiter corruption during concurrent edits; UI must parse raw text on every keystroke. |
| **Option B: Style Anchors in Fugue** *(Loro Model)* | `Fugue<LavaElement>` where `LavaElement` is `Text(Char)` or `Anchor(StyleOp)` | Start and End anchors for both Markdown formatting and MD-LD semantic blocks reside directly in Fugue. | Formal intent preservation; zero syntax collision; passes all Peritext criteria; uniform replication. | Slightly higher memory per character; requires dual indexing (Unicode vs Entity index). |
| **Option C: Fugue Text + Layered Span Store** | `Fugue<Char>` | Pure prose in Fugue; formatting and LD spans stored in a companion interval CRDT referencing `(startId, endId: FugueId)`. | Text stays clean; span store can be queried or compressed independently. | Requires custom interval CRDT merge and GC logic for dangling IDs when text is deleted. |

### 4.3 Phased Implementation Roadmap for Lava

#### Phase 1: Headless Text-Only MVP
1. **Core Data Structure:** Use `Fugue<Char>` or `Fugue<String>` to synchronize plain Markdown text containing raw MD-LD annotations.
2. **Parser & Projection:** Integrate a Kotlin Multiplatform CommonMark + MD-LD lexer/parser that scans the text and emits:
   - Primary metadata (`primarySubject`, `primaryType`, `primaryLabel`, `primaryComment`).
   - RDF quads (`Subject, Predicate, Object, Graph`) from `{...}` blocks.
3. **Local Store Projection:** Feed the emitted quads into SQLDelight / sqlite-vec for full-text search and graph queries.

#### Phase 2: Rich Text & Semantic Spans (Loro Model)
1. **Core Data Structure:** Transition to `Fugue<LavaElement>`:
   ```kotlin
   sealed interface LavaElement {
       data class Text(val char: Char) : LavaElement
       data class StyleAnchor(
           val opId: String,
           val type: AnchorType, // Start or End
           val key: String,       // e.g. "bold", "link", "ld:predicate"
           val value: String?,
           val expand: ExpandBehavior,
           val lamport: Long,
           val replicaId: ReplicaId
       ) : LavaElement
   }
   ```
2. **Decoupled Serialization:** The editor UI renders clean rich text and badges for LD entities. When exporting or persisting, a serializer projects `(Text + Anchors)` into standard MD-LD text, preserving round-trip compatibility with external markdown vaults.

---

## 5. Primary References & Literature Citations

1. **Peritext:** Litt, G., Lim, S., Kleppmann, M., & van Hardenberg, P. (2022). *Peritext: A CRDT for Collaborative Rich Text Editing*. Proceedings of the ACM on Human-Computer Interaction, 6(CSCW2), 1-32. [https://www.inkandswitch.com/peritext/](https://www.inkandswitch.com/peritext/)
2. **The Art of the Fugue:** Weidner, M., Gentle, J., & Kleppmann, M. (2023). *The Art of the Fugue: Minimizing Interleaving in Collaborative Text Editing*. arXiv preprint arXiv:2305.00583. [https://arxiv.org/abs/2305.00583](https://arxiv.org/abs/2305.00583)
3. **Loro Rich Text CRDT:** Chen, Z., & Tang, Z. (2024). *Introduction to Loro's Rich Text CRDT*. Loro Dev Blog. [https://www.loro.dev/blog/loro-richtext](https://www.loro.dev/blog/loro-richtext)
4. **MD-LD Specification:** davay42. (2026). *MD-LD — Markdown-Linked Data Specification & Grammar*. [https://mdld.js.org](https://mdld.js.org) / [https://github.com/davay42/mdld-parse](https://github.com/davay42/mdld-parse)
5. **Kuilt CRDT Documentation & Code:** Tractat-us. (2026). `us.tractat.kuilt:kuilt-crdt:0.7.3`, `Fugue.kt`. [https://github.com/tractat-us/kuilt](https://github.com/tractat-us/kuilt)
6. **Markdown-LD:** Ozeki, K. (2021). *Markdown-LD: RDF Linked Data in Markdown*. [https://github.com/ozekik/markdown-ld](https://github.com/ozekik/markdown-ld)
7. **Vault-LD:** The Knowledge Graph Guys. (2026). *Vault-LD: An Open Spec for Markdown Vaults as Linked Data*. [https://github.com/The-Knowledge-Graph-Guys/vault-ld](https://github.com/The-Knowledge-Graph-Guys/vault-ld)
