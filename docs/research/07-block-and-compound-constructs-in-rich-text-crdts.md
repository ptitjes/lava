# Research: Block-Level and Compound Constructs in Rich-Text CRDTs

**Date:** 2026-10-23  
**Context:** Lava Headless Core & Editor Architecture — Primary-Source Investigation on Block Hierarchy, Block Splitting/Merging, and Compound Constructs (Tables, Multi-Column Layouts, and Embedded Blocks)  
**Authors/Investigators:** Lava Core Architecture Team  

---

## 1. Executive Summary

While the first generation of rich-text CRDT research—most notably **Peritext** (Litt et al., CSCW 2022)—solved **inline intent preservation** (overlapping bold/italic spans, hyperlink boundary expansion, and concurrent text insertion inside formatted ranges), real-world documents are not single paragraphs. Production editors must represent:

1. **Block-Level Constructs**: Headings (`H1`–`H6`), paragraphs, blockquotes, ordered and unordered lists, nested lists/outlines, code blocks, callouts/admonitions, indentation, and structural editing operations (**block splitting on `Enter`**, **block merging on `Backspace`/`Delete`**, **block type conversion**, and **structural lifting/wrapping**).
2. **Compound Constructs**: Most critically **tables** (rows, columns, cells, row/column insertion, deletion, reordering, cell merging/`colspan`/`rowspan`, and cell-level rich text), as well as multi-column layouts and void/embedded blocks (images, horizontal rules, math blocks, diagrams).

This report investigates how modern CRDT systems and editor bindings—**Peritext**, **Automerge 2.x (`automerge-prosemirror`)**, **Loro (`LoroText`, `LoroTree`, `LoroMovableList`, `loro-prosemirror`)**, **Yjs (`Y.Text`, `Y.XmlFragment`/`y-prosemirror`, BlockSuite/AFFiNE)**, **ProseMirror (`prosemirror-collab` & `prosemirror-tables`)**, and **Collabs / academic spreadsheet CRDTs (Yanakieva et al., PaPoC 2023)**—model these constructs from primary sources.

### Key Findings

1. **The Fundamental Tension: Flat Sequence vs. Hierarchical Tree**:
   - **Hierarchical Container Trees (`Y.XmlFragment` in `y-prosemirror`, `LoroMap`/`LoroList` in `loro-prosemirror`)** mirror DOM/ProseMirror trees (`<doc><paragraph>text</paragraph></doc>`). However, because each block owns an isolated child `Y.XmlText` or `LoroText` container, **splitting a block (`Enter`), merging two blocks (`Backspace`), or even changing a block's tag (`paragraph` $\to$ `heading`) has no native CRDT operation**. Both `y-prosemirror` and `loro-prosemirror` implement a block split at offset $n$ by **(1) deleting all characters after $n$ from the original block's text CRDT** and **(2) inserting a brand-new block container populated with freshly inserted characters**. Under concurrency, this causes **Split/Merge Identity Loss**: concurrent edits in the split-off half are orphaned or duplicated, inline semantic/comment anchors are severed, and relative cursors diverge.
   - **Flat Sequence with Inline Block Markers (`Y.Text`/Quill Delta, Automerge 2.2 Block Markers)** keeps the entire prose stream in a single continuous sequence CRDT (`Fugue` / `RGA` / `YATA`), separated by inline **Block Delimiter Tokens** (trailing `\n` in Quill/`Y.Text`, or leading `ObjType::Map` block markers in Automerge 2.2). In this model, **splitting a block (`Enter`) is a single token insertion (`splitBlock`)**, and **merging two blocks (`Backspace`) is a single token deletion (`joinBlock`)**. Every character in both halves retains its immutable CRDT ID (`FugueId`), preserving concurrent keystrokes, inline spans, MD-LD annotations, and undo history without data loss.

2. **Representing Block Hierarchy (Nested Lists & Blockquotes) in a Flat Stream**:
   - Traditional flat models (Quill Delta) struggled with deep nesting (e.g., a list inside a blockquote inside an aside), resorting to a scalar `{ indent: number }` attribute that loses structural container hierarchy.
   - **Automerge 2.2** (designed by Martin Kleppmann and Alex Good as the block-level extension to Peritext) resolves this by storing an explicit **`parents: string[]` path array** alongside `type: string`, `attrs: Record<string, any>`, and `isEmbed: boolean` on each inline block marker. A paragraph inside an ordered list inside a blockquote carries `{ type: "paragraph", parents: ["blockquote", "ordered-list-item"] }`. Adjacent blocks sharing a prefix of `parents` implicitly project into a common parent container in the editor AST without fragile open/close tag pairing.

3. **The 2D Table Anomaly: Why Row-Major Trees Fail Under Concurrency**:
   - Representing a table as a hierarchical list of rows containing lists of cells (`Table -> Row -> Cell`, as in HTML DOM, ProseMirror's `prosemirror-tables`, and `y-prosemirror` / `loro-prosemirror`) fails when **Peer A inserts a new row** (containing $C$ cells) while **Peer B concurrently inserts a new column** (inserting 1 cell into each of the $R$ existing rows). Upon merge, the table has $R+1$ rows of $C+1$ cells *except* for Peer A's new row, which has only $C$ cells—missing the cell at the intersection $(r_{\text{new}}, c_{\text{new}})$ and producing a **corrupted, ragged table**. Worse, editor repair plugins like `prosemirror-tables`' `fixTables` fire on remote sync transactions and independently write conflicting repair steps across peers.
   - **2D Coordinate Grid / Relational Matrix CRDTs** (Yanakieva, Bird, & Bieniusa, PaPoC 2023; Weidner, 2023; BlockSuite `affine:database`) solve this completely by decoupling the axes from the cells:
     - `rows`: Ordered sequence CRDT (`Fugue<RowId>` or `MovableList<RowId>`) of stable row IDs.
     - `cols`: Ordered sequence CRDT (`Fugue<ColId>` or `MovableList<ColId>`) of stable column IDs.
     - `cells`: Map keyed by the 2D coordinate tuple `(RowId, ColId)` to cell content (`RichTextCrdt<T>`).
     - Concurrent row insertion and column insertion commute cleanly in $O(1)$ without ragged geometry, and row/column reordering moves only axis IDs without touching cell data.

4. **Architectural Synthesis for Lava**:
   - For **prose and block-level constructs** (`headings`, `paragraphs`, `blockquotes`, `lists`, `code_block`, `callout`), Lava should adopt a **Single-Sequence Leading/Trailing Block-Marker Model** directly inside `kuilt-ext-rich-text` (`RichTextCrdt<T>`) where block delimiters are anchored tokens carrying lattice-merged `BlockAttributes` (`type`, `parents`, `attrs`, `mdldSubject`), ensuring $100\%$ preservation of `FugueId` character identities and MD-LD `{...}` value-carrier spans across arbitrary block splits, merges, and type conversions.
   - For **tables**, Lava should model each table as an **Embedded 2D Relational Grid CRDT (`TableCrdt`)** with orthogonal row/column `Fugue` (or `MovableList`) axis sequences and a deterministic `(RowId, ColId) -> RichTextCrdt<T>` cell map, referenced in the document sequence via an inline `isEmbed: true` block marker (or `ORMap` sub-document container).

---

## 2. Taxonomy of Architectural Models for Block-Level Constructs

Across the CRDT literature and production collaborative editors, four distinct architectural paradigms have emerged for representing block-level document structure:

```
+---------------------------------------------------------------------------------------------------+
| MODEL A: Flat Sequence + Inline Delimiter Tokens (Quill Delta / Y.Text / Automerge Block Markers) |
|                                                                                                   |
|  [Block(H1)] "Project" " " "Alpha" [Block(P, parents=[blockquote])] "Hello" " " "World"           |
|  \_____________________________________________________________________________________________/  |
|                            Single Continuous Sequence CRDT (Fugue / RGA / YATA)                   |
+---------------------------------------------------------------------------------------------------+

+---------------------------------------------------------------------------------------------------+
| MODEL B: Flat Sequence + Block-Level Paired Anchors (Extended Peritext / XML Depth Markers)       |
|                                                                                                   |
|  [StartBlock(blockquote)] [StartBlock(p)] "Hello" [EndBlock(p)] [EndBlock(blockquote)]            |
|  \_____________________________________________________________________________________________/  |
|                            Single Continuous Sequence CRDT with Open/Close Anchors                |
+---------------------------------------------------------------------------------------------------+

+---------------------------------------------------------------------------------------------------+
| MODEL C: Hierarchical Container Tree (Y.XmlFragment / y-prosemirror / loro-prosemirror)           |
|                                                                                                   |
|                        [Doc: Y.XmlFragment / LoroMap]                                             |
|                               /              \                                                    |
|         [Heading: Y.XmlElement]              [Blockquote: Y.XmlElement]                           |
|                   |                                      |                                        |
|          [Y.XmlText / LoroText]               [Paragraph: Y.XmlElement]                           |
|             "Project Alpha"                              |                                        |
|                                                [Y.XmlText / LoroText]                             |
|                                                   "Hello World"                                   |
+---------------------------------------------------------------------------------------------------+

+---------------------------------------------------------------------------------------------------+
| MODEL D: Block-Graph / MovableTree of Block Containers (BlockSuite / AFFiNE / Notion / LoroTree)  |
|                                                                                                   |
|  Blocks Map (Y.Map / LoroMap):                         Hierarchy (Y.Array<BlockId> / MovableTree) |
|    "b1" -> { flavour: "page", children: ["b2", "b3"] }           b1 (page)                        |
|    "b2" -> { flavour: "h1",   text: Y.Text("Alpha") }           /  \                              |
|    "b3" -> { flavour: "quote",children: ["b4"] }              b2    b3 (quote)                    |
|    "b4" -> { flavour: "p",    text: Y.Text("Hello") }                |                            |
|                                                                     b4 (p)                        |
+---------------------------------------------------------------------------------------------------+
```

### 2.1 Model A: Flat Sequence with Newline / Inline Block Markers
- **Representative Systems**: Quill Delta (`Y.Text`, `LoroText.toDelta()`), **Automerge 2.2 Block Markers** (`Automerge.splitBlock`, `Automerge.updateBlock`, `Automerge.spans`).
- **Core Mechanism**: All text in the document resides in a **single sequence CRDT**. Block boundaries are represented by special 1-unit items embedded directly in the sequence alongside characters:
  - **Trailing Marker Convention (Quill / `Y.Text`)**: Every block ends with a `\n` character; block-level attributes (`{ header: 1 }`, `{ list: "bullet", indent: 2 }`, `{ blockquote: true }`) are attached to that trailing `\n`.
  - **Leading Marker Convention (Automerge 2.2)**: Every block starts with an inline block-marker object (`ObjType::Map` containing `{ type, parents, attrs, isEmbed }`). All characters after a block marker up to the next non-embed block marker belong to that block.
- **Structural Invariant**: Because block markers cannot overlap—each character belongs to the single nearest preceding (leading) or succeeding (trailing) block marker—it is **structurally impossible** for a character to simultaneously be both a `Heading 1` and a `Code Block`, even under arbitrary concurrent edits.
- **Split & Merge**: Splitting a block inserts one block marker (`O(log N)`). Merging two blocks deletes one block marker (`O(log N)`). **Zero characters are deleted or re-inserted.**

### 2.2 Model B: Flat Sequence with Block-Level Paired Anchors (Open/Close Tags)
- **Representative Systems**: Naive extensions of Peritext range marks to blocks; XML-token sequence CRDTs.
- **Core Mechanism**: Represents blocks using paired `[StartBlock(id, type)] ... [EndBlock(id, type)]` anchors inside the character sequence, similar to inline bold/italic spans.
- **Why Model B is Rejected in Practice (The Overlapping & Unbalanced Block Anomaly)**:
  - As both the **Peritext paper** (Litt et al., 2022, Section 6) and the **Automerge 2.2 Rich Text design notes** (Good & Kleppmann, 2024) demonstrate, paired start/end range anchors work for inline marks because a character *can* be simultaneously bold and italic (`<b><i>text</i></b>`), and overlapping bold ranges can simply unify.
  - Conversely, **block membership is mutually exclusive and laminar (tree-structured)**: a character cannot simultaneously belong to two sibling paragraphs, nor can a `Heading 1` span partially overlap a `Blockquote` (`<h1>Hello <blockquote>World</h1></blockquote>`).
  - If Peer A wraps characters $0..10$ in `[Start(H1)]...[End(H1)]` while Peer B concurrently wraps characters $5..15$ in `[Start(CodeBlock)]...[End(CodeBlock)]`, paired anchors cross (`[Start(H1)] ... [Start(CodeBlock)] ... [End(H1)] ... [End(CodeBlock)]`), violating tree well-formedness. Furthermore, deleting only a `Start` anchor without its `End` anchor corrupts the document tree. For this reason, Kleppmann and Good abandoned paired start/end anchors for blocks in favor of single-point **Inline Block Markers** (Model A).

### 2.3 Model C: Hierarchical Container Tree (DOM / XML CRDT Tree)
- **Representative Systems**: `Y.XmlFragment` / `Y.XmlElement` / `Y.XmlText` (`y-prosemirror`, TipTap, Lexical), `loro-prosemirror` (`LoroMap` + `LoroList` + `LoroText`).
- **Core Mechanism**: Directly mirrors the editor's recursive AST. Each container block (`doc`, `blockquote`, `bullet_list`, `list_item`, `table`, `table_row`, `table_cell`) is a CRDT container (`Y.XmlElement` or `LoroMap`) holding a sequence of child containers (`Y.XmlFragment` or `LoroList`). Leaf textblocks (`paragraph`, `heading`) hold an isolated `Y.XmlText` or `LoroText` instance.
- **Strengths**: 1:1 structural correspondence with ProseMirror/DOM schemas; easy to inspect as JSON/XML; subtree deletions naturally cascade.
- **Fatal Weakness for Prose**: Text characters are trapped inside per-paragraph `Y.XmlText` / `LoroText` silos. Splitting, merging, lifting, or re-tagging a block requires moving characters *between distinct sequence CRDT instances*, which CRDTs can only express as **delete-from-container-A + insert-fresh-into-container-B**, destroying character identity.

### 2.4 Model D: Block-Graph / MovableTree of Block Containers
- **Representative Systems**: **BlockSuite / AFFiNE** (`@blocksuite/store`), **Notion**, **Roam / Logseq**, **Loro `LoroTree`**.
- **Core Mechanism**: The document is a flat dictionary (`Y.Map` or `LoroMap`) mapping immutable `blockId -> BlockContainer`, paired with a tree hierarchy (`sys:children: Y.Array<blockId>` per block in BlockSuite, or a dedicated `MovableTree` / `LoroTree` in Kleppmann 2021 / Loro). Each block has its own independent inline rich-text sequence (`prop:text: Y.Text` or `LoroText`).
- **Strengths**: First-class block identity (`blockId`) for block-level transclusion/aliases, drag-and-drop block reordering, outline folding/zooming, and isolated per-block UI mounting.
- **Weakness**: Like Model C, each block owns a separate `Y.Text`/`LoroText` instance, so pressing `Enter` or `Backspace` across two blocks still splits or merges across separate text CRDT instances, and cross-block text selections require custom multi-editor selection orchestration (`@blocksuite/block-std`).

---

## 3. Deep-Dive by System (Primary Sources)

### 3.1 Peritext (Litt, Lim, Kleppmann, van Hardenberg — ACM CSCW 2022)

- **Primary Sources**:
  - Geoffrey Litt, Sarah Lim, Martin Kleppmann, and Peter van Hardenberg. *Peritext: A CRDT for Collaborative Rich Text Editing*. Proceedings of the ACM on Human-Computer Interaction (PACMHCI), Vol. 6, Issue CSCW2, Article 531, November 2022 (`doi:10.1145/3555644`). [PDF](https://www.inkandswitch.com/peritext/static/cscw-publication.pdf)
  - Ink & Switch Essay: [*Peritext: A CRDT for Rich-Text Collaboration*](https://www.inkandswitch.com/peritext)
  - Prototype Repository: [`inkandswitch/peritext`](https://github.com/inkandswitch/peritext) (`src/micromerge.ts`, `src/prosemirror.ts`)

#### 3.1.1 Scope and Inline Span Mechanics
Peritext operates over an RGA-like sequence CRDT of characters where every character has a unique operation ID `(counter, actorId)` and tombstones are retained. Inline formatting is represented by `addMark` and `removeMark` operations stored in a log/set of mark operations:
- Each mark operation specifies a `start` anchor and `end` anchor, where an anchor attaches either `before` or `after` a specific character ID (including tombstones).
- **Boundary Expansion**: To control whether newly typed characters at the boundary of a span inherit the mark, Peritext chooses the anchor attachment side (`before` vs. `after`):
  - For **expanding marks** (`bold`, `italic`): `start` is anchored `before` the first character of the span, and `end` is anchored `after` the last character of the span. Any new character inserted immediately after the last character lands *before* the `after` anchor and thus inside the span.
  - For **non-expanding marks** (`link`, `comment`): `start` is anchored `after` the character preceding the span (or `before` the first character), and `end` is anchored `before` the character following the span (or `before` the end).

#### 3.1.2 How the Peritext Prototype Handled Paragraphs vs. Paper Limitations
In the `inkandswitch/peritext` TypeScript prototype (`src/micromerge.ts`), basic paragraph breaks were modeled in the simplest possible flat-sequence manner: inserting a special newline/paragraph delimiter token (`"\n"`) into the RGA character sequence, which `src/prosemirror.ts` splits on when projecting into ProseMirror `<p>` nodes.

However, in **Section 1 (Introduction)** and **Section 6 (Limitations and Future Work)** of the CSCW 2022 paper, the authors explicitly state why the core Peritext algorithm did not solve general block-level and hierarchical constructs:

> *"Moreover, in this paper we focus only on inline formatting such as bold, italic, font, text color, links, and comments, which can occur within a single paragraph of text. In a future paper we will extend our algorithm to support block elements such as headings, bullet points, block quotes, and tables."* (Section 1, p. 531:3)
>
> *"Inline formatting is sufficient for short blocks of text, but longer documents often rely on more sophisticated block elements or hierarchical formats, such as nested bullet points, which Peritext currently does not model. Further work is required to ensure edits to block structures like bulleted lists can be merged while preserving author intent. Hierarchical formatting constructs raise new questions around intent preservation — for example, what should happen when users concurrently split, join, and move block elements?"* (Section 6, p. 531:26)

This exact question—how to extend Peritext to support block splitting, joining, and nested block hierarchies (bulleted lists, blockquotes) without losing Peritext's inline guarantees—led directly to Martin Kleppmann's block-marker extension implemented in **Automerge 2.2**.

---

### 3.2 Automerge 2.x Block Markers (`automerge/automerge` & `automerge-prosemirror`)

- **Primary Sources**:
  - Automerge Official Documentation: [*Rich Text*](https://automerge.org/docs/reference/documents/rich-text) and [*Rich Text Schema*](https://automerge.org/docs/reference/under-the-hood/rich-text-schema) (`automerge/automerge.github.io`)
  - Automerge 2.2 Release Blog (Alex Good): [*Automerge 2.2: Rich Text*](https://automerge.org/blog/rich-text)
  - Ink & Switch Dispatch 004: [*Universal version control and rich text on Automerge*](https://www.inkandswitch.com/newsletter/dispatch-004)
  - Source Repositories: [`automerge/automerge`](https://github.com/automerge/automerge) (Rust `Transactable::{split_block, join_block, update_block, update_spans}`, `ReadDoc::{spans, spans_at, block}` introduced in `0.5.10`) and [`automerge/automerge-prosemirror`](https://github.com/automerge/automerge-prosemirror) (`src/basicSchema.ts`, `src/pmToAm.ts`, `src/amToPm.ts`, `src/traversal.ts`)

#### 3.2.1 Why Automerge Chose Inline Block Markers over Trees or Span Marks
In the Automerge 2.2 design notes (*Automerge 2.2: Rich Text*), Alex Good and Martin Kleppmann articulate the foundational invariant separating **Marks** from **Blocks**:

> *"The difference between the two is that text may appear in many spans, but should only ever be in a single block. A sentence may be bold and italic, but it cannot be simultaneously part of two paragraphs. Formatting spans, originally described in Peritext, are conceptually stored outside the text... Block markers have a type — such as 'ordered list item' — and parents — such as 'blockquote'. The parents represent the hierarchical structure of the document. Block markers are inserted into the sequence of text characters."*

Crucially, because inline Marks and Block Markers live on the **same flat character sequence**, a user can highlight a range of text that starts in a paragraph and ends halfway through a bullet list item and bold the entire selection with a single `Automerge.mark(doc, ["text"], { start, end, expand: "both" }, "bold", true)` call—something that requires fragmenting marks across multiple containers in tree-based CRDTs.

#### 3.2.2 Internal Representation & Rust/JS APIs
In Automerge's Rust core (`automerge/rust/automerge`), a `Text` object (`ObjType::Text`) is an RGA sequence whose elements can be either UTF-8/UTF-16 scalar characters or inline **`ObjType::Map` block markers** (having sequence width `1`). Block markers are regular Automerge CRDT maps embedded inline in the sequence, meaning concurrent updates to a block marker's attributes merge via Automerge's map CRDT rules!

The core APIs exposed in Rust (`Transactable` / `ReadDoc`) and JavaScript (`@automerge/automerge`) are:
1. **`Automerge.splitBlock(doc, path, index, block)` / `tx.split_block(obj, index, block)`**:
   Inserts a new inline `ObjType::Map` block marker at `index` in the text sequence and populates its map keys (`type`, `parents`, `attrs`, `isEmbed`).
2. **`Automerge.joinBlock(doc, path, index)` / `tx.join_block(obj, index)`**:
   Deletes the block marker at `index` in the text sequence, merging the text following `index` into the preceding block marker's scope.
3. **`Automerge.updateBlock(doc, path, index, block)` / `tx.update_block(obj, index, block)`**:
   Mutates the inline `ObjType::Map` at `index` in-place (updating `type`, `parents`, or `attrs` without deleting the block marker or touching any text characters).
4. **`Automerge.spans(doc, path)` / `doc.spans(obj)`**:
   Streams the sequence as an array of `Automerge.Span`:
   ```typescript
   type Span =
     | {
         type: "block";
         value: {
           type: string;          // e.g. "paragraph", "heading", "ordered-list-item", "code-block", "image"
           parents: string[];     // e.g. ["blockquote", "ordered-list-item"]
           attrs: Record<string, any>; // e.g. { level: 2 } or { language: "kotlin" }
           isEmbed?: boolean;     // true for void blocks (e.g. "image", "horizontal_rule")
         };
       }
     | {
         type: "text";
         value: string;
         marks?: Record<string, boolean | string | number>;
       };
   ```
5. **`Automerge.updateSpans(doc, path, newSpans, config)` / `tx.update_spans(...)`**:
   Diffs the current sequence of block markers and text against `newSpans` and emits minimal `split_block`, `join_block`, `update_block`, and `splice` operations.

#### 3.2.3 Hierarchical Block Structure via `parents: string[]`
How does Automerge represent arbitrary nesting (e.g., nested bullet lists inside blockquotes) without a tree of CRDT containers?
- Each block marker carries `parents: string[]` representing its ancestor container chain from outermost to innermost, and `type: string` representing the leaf textblock type.
- The **path** of a block marker is `[...parents, type]`.
- In `automerge-prosemirror/src/traversal.ts` (`traverseSpans`), a stack machine walks the sequence of block markers and emits `openTag` and `closeTag` events whenever the `parents` prefix changes between consecutive block markers:
  ```typescript
  // Sequence of flat block markers in Automerge Text:
  { parents: ["blockquote"], type: "paragraph", attrs: {} }
  "The requirements we have are:"
  { parents: ["blockquote", "ordered-list-item"], type: "paragraph", attrs: {} }
  "First item"
  { parents: ["blockquote", "ordered-list-item"], type: "paragraph", attrs: {} }
  "Second item"
  { parents: [], type: "paragraph", attrs: {} }
  "Normal paragraph outside blockquote"
  ```
- **Why this is resilient under concurrency**: As documented in Automerge's *Rich Text Schema*:
  > *"Sometimes a block will reference a parent that doesn't exist in the list. When that happens — that parent is implicitly created with the defaults expected for its block type. This ensures you can't accidentally remove a block's container by deleting the containing block or one of the block's siblings, since each block contains a minimal copy of the hierarchy needed to properly place it."*
- Furthermore, indenting a list item in the toolbar simply mutates that block marker's `parents` array (appending `"ordered-list-item"` or `"unordered-list-item"` via `updateBlock`), generating a tiny $O(1)$ patch rather than moving a subtree across container lists.

#### 3.2.4 Void / Embedded Blocks (`isEmbed: true`)
Some blocks (e.g., `image`, `horizontal_rule`) are leaf void nodes that do not contain editable text and must not change the block type of text following them. Automerge handles this with `isEmbed: true`:
- When `traverseSpans` (`automerge-prosemirror/src/traversal.ts`) encounters a block marker with `isEmbed: true`, it emits a `leafNode` event (e.g., `<img src="..." />`) without closing the surrounding block or pushing onto the tag stack. Text following an `isEmbed: true` marker continues to belong to the preceding non-embed block marker.

---

### 3.3 Loro (`loro-dev/loro`, `LoroText`, `LoroTree`, `LoroMovableList`, `loro-prosemirror`)

- **Primary Sources**:
  - Zixuan Chen (Sepine), [*Introduction to Loro's Rich Text CRDT*](https://loro.dev/blog/loro-richtext) (2024)
  - Loro Documentation: [*Text Tutorial*](https://loro.dev/docs/tutorial/text), [*How to Choose the Right CRDT Types*](https://loro.dev/docs/concepts/choose_crdt_type), and [*Movable tree CRDTs and Loro's implementation*](https://loro.dev/blog/movable-tree)
  - Rust API Docs: [`docs.rs/loro`](https://docs.rs/loro) (`LoroDoc`, `LoroText`, `LoroMap`, `LoroList`, `LoroMovableList`, `LoroTree`)
  - ProseMirror Binding Source: [`loro-dev/loro-prosemirror`](https://github.com/loro-dev/loro-prosemirror) (`src/lib.ts`)

Loro provides both a sequence rich-text primitive (`LoroText`) and composable structural containers (`LoroMap`, `LoroList`, `LoroMovableList`, `LoroTree`), supporting three distinct ways to model block-level editors:

#### 3.3.1 Approach 1: `LoroText` with Flat Quill Delta Line Attributes
Under the hood, `LoroText` combines **Fugue** (for maximal non-interleaving sequence ordering) and **Eg-walker** (Event Graph Walker for fast replay/merge) with **Peritext-style zero-length Style Anchors** maintained in two B+Trees:
1. **`ContentTree`**: A B+Tree whose internal nodes cache four cumulative metrics for $O(\log N)$ coordinate conversion: `Unicode char length`, `UTF-16 length`, `UTF-8 byte length`, and `Entity length` (where each character has length $1$ and each `StartAnchor`/`EndAnchor` has Entity length $1$ and Unicode/UTF-16/UTF-8 length $0$).
2. **`StyleRangeMap`**: A companion B+Tree storing active style intervals and resolving overlapping marks via `(lamport, peerId)` Last-Write-Wins per key (or preserving multiple keys such as `comment:alice` and `comment:bob`).

When used with Quill or flat-stream editors (`text.toDelta()` / `text.applyDelta()`), `LoroText` models block-level constructs using the **Quill Delta trailing-newline convention**:
- Every line/block is terminated by a `"\n"` character in `ContentTree`.
- Block-level formatting (`{ header: 1 }`, `{ blockquote: true }`, `{ list: "ordered", indent: 1 }`) is applied as a style mark spanning the `"\n"` character at the end of the line (typically configured with `expand: "none"` so typing before or after `"\n"` does not bleed block attributes onto regular characters).

#### 3.3.2 Approach 2: `loro-prosemirror` Nested Container Tree (`LoroMap` + `LoroList` + `LoroText`)
Inspection of `loro-dev/loro-prosemirror/src/lib.ts` (lines 21–71, 141–335) reveals how Loro binds to ProseMirror and TipTap:
```typescript
export type LoroChildrenListType = LoroList<
  LoroMap<LoroNodeContainerType> | LoroText
>;
export type LoroNodeContainerType = {
  children: LoroChildrenListType; // LoroList of child LoroMap or LoroText containers
  attributes: LoroMap;            // Node attributes (e.g. { level: 1 } for heading)
  nodeName: string;               // ProseMirror node.type.name (e.g. "paragraph", "blockquote")
};
```
- **Mapping Rules (`src/lib.ts`, lines 42–59)**:
  - Every non-text ProseMirror `Node` (`doc`, `paragraph`, `heading`, `blockquote`, `bullet_list`, `list_item`, `table`, `table_row`, `table_cell`) is represented as a `LoroMap<LoroNodeContainerType>` containing `"nodeName": string`, `"attributes": LoroMap`, and `"children": LoroList`.
  - Contiguous runs of inline ProseMirror text nodes (`node.isText`) inside a block are normalized (`normalizeNodeContent`, lines 27–45) into a single `LoroText` container inside the parent's `children: LoroList`. Inline ProseMirror `Mark`s (`strong`, `em`, `link`) are converted into `LoroText` style deltas via `diffTextStyles` (lines 68–115).
- **How `loro-prosemirror` Syncs Edits (`updateLoroMapChildren`, lines 193–335)**:
  - When a ProseMirror transaction occurs, `updateLoroToPmState` walks the document tree comparing `loroChildren` against `normalizeNodeContent(node)` from the `left` and from the `right` using `WEAK_NODE_TO_LORO_CONTAINER_MAPPING` (`WeakMap<Node, ContainerID>`) and `computeChildEqualityFactor`.
  - **Notable Empty-Paragraph Optimization (lines 322–331)**: When a user deletes all text inside a paragraph (`loroChildLength === 1 && nodeChildLength === 0 && loroChildren.get(0) instanceof LoroText`), `loro-prosemirror` explicitly avoids deleting the child `LoroText` container from `loroChildren`, and instead deletes only the characters *inside* `LoroText`:
    ```typescript
    // Only delete the content of the LoroText to retain remote changes on the same LoroText object
    // Otherwise, the LoroText object will be deleted and all the concurrent edits to the same LoroText object will be lost
    ```
  - **Remaining Tree Limitations in `loro-prosemirror`**: Despite the empty-paragraph optimization, `loro-prosemirror` still enforces `!eqNodeName(obj, node)` (`obj.get("nodeName") === node.type.name`, lines 149 & 227). Consequently:
    1. **Block Type Conversion (`paragraph` $\to$ `heading`)**: Fails `eqNodeName(leftLoro, leftNode)` (line 271), causing lines 309–316 to execute `loroChildren.delete(left, 1); createLoroChild(...)`—**destroying the entire `LoroMap` and its inner `LoroText`** and re-inserting all text with brand-new character IDs!
    2. **Block Splitting (`Enter`) & Merging (`Backspace`)**: Splitting a paragraph matches the left half to the existing `LoroMap` (deleting the second half of the text from its `LoroText` via `simpleDiff`) and calls `createLoroChild` to allocate a new `LoroMap` + `LoroText` for the right half.

#### 3.3.3 Approach 3: `LoroTree` + `LoroMap` + `LoroText` (Outliners & Block Editors)
For block-based outliners and Notion-style editors, Loro provides `LoroTree` ([*Movable tree CRDTs and Loro's implementation*](https://loro.dev/blog/movable-tree)):
- Implements **Kleppmann et al. (2021)** `Move(t, p, m, c)` using an `undo-do-redo` log walker (aligned with Eg-walker) that guarantees cycle-freedom under concurrent ancestor/descendant moves without coordination.
- Sibling ordering among children of the same parent node in `LoroTree` is maintained via **Fractional Indexing** (with jitter/tie-breaking).
- Each `TreeNode` has a unique `TreeID` (`(peerId, counter)`) and a built-in `data: LoroMap` container (`tree.get_meta(tree_id)`), into which an application can attach a `LoroText` container for the block's rich text and primitive/CRDT entries for block properties.

---

### 3.4 Yjs (`yjs/yjs`, `y-quill`, `y-prosemirror` v1 & v2, and BlockSuite / AFFiNE)

- **Primary Sources**:
  - Yjs Core Repository: [`yjs/yjs`](https://github.com/yjs/yjs) (`src/structs/Item.js`, `src/types/YText.js`, `src/types/YXmlFragment.js`, `src/types/YXmlElement.js`, `src/types/YXmlText.js`)
  - Kevin Jahns & Nick Perez, [`yjs/y-prosemirror`](https://github.com/yjs/y-prosemirror):
    - Legacy v1 binding (`v1.2.15/src/plugins/sync-plugin.js`, [Issue #113](https://github.com/yjs/y-prosemirror/issues/113))
    - Next-gen `@y/prosemirror` / Yjs v14 delta binding: [`PROJECT_GOALS.md`](https://github.com/yjs/y-prosemirror/blob/master/PROJECT_GOALS.md) and [`CAVEATS.md`](https://github.com/yjs/y-prosemirror/blob/master/CAVEATS.md)
  - BlockSuite / AFFiNE Architecture Docs: [*Building Document-Centric, CRDT-Native Editors*](https://blocksuite.io/blog/document-centric), [*BlockSuite Store Guide*](https://docs.affine.pro/blocksuite-wip/store), [*Block Reactive Guide*](https://docs.affine.pro/blocksuite-wip/store/block-reactive), and [BlockSuite Issue #3019](https://github.com/toeverything/blocksuite/issues/3019)

#### 3.4.1 Yjs Internal `Item` Representation (YATA)
In Yjs, every shared type (`Y.Text`, `Y.Array`, `Y.Map`, `Y.XmlFragment`, `Y.XmlElement`, `Y.XmlText`) is a view over a doubly-linked list (or `parentSub` map) of `Item` structs ordered by the **YATA** algorithm (`id: ID(client, clock)`, `origin` = left origin, `rightOrigin` = right origin, `parent`, `parentSub`, `content`). The `content` field of an `Item` is polymorphic:
- `ContentString`: A run of UTF-16 characters (automatically split when an insertion or mark boundary lands in the middle of the run).
- `ContentFormat`: A zero-length inline formatting marker `{ key: string, value: any }` inserted in pairs (`{ key: "bold", value: true }` at the start of a span and `{ key: "bold", value: null }` at the end).
- `ContentEmbed`: An inline embedded object (e.g., an image or formula in Quill Delta).
- `ContentType`: A nested shared CRDT type (`Y.XmlElement`, `Y.XmlText`, `Y.Map`, `Y.Array`).

#### 3.4.2 Paradigm 1: `Y.Text` (Quill Delta Flat Stream)
In `y-quill` and `Y.Text`, the entire document is a single `Y.Text` linked list of `ContentString`, `ContentFormat`, and `ContentEmbed` items:
- Block-level constructs are stored by formatting the trailing `"\n"` character of each line:
  ```javascript
  // Heading 1 followed by an indented bullet list item:
  ytext.insert(0, "Project Alpha\n", { bold: true });
  ytext.format(13, 1, { header: 1 }); // Format only the '\n' at index 13!
  ytext.insert(14, "First sub-item\n");
  ytext.format(28, 1, { list: "bullet", indent: 1 });
  ```
- **How `Y.Text` handles `\n` formatting**: In `Y.Text`, formatting a single `"\n"` inserts `ContentFormat(header, 1)` immediately before `"\n"` and `ContentFormat(header, null)` immediately after `"\n"`.
- **Pros & Cons**: Splitting and merging lines simply inserts or deletes `"\n"`, preserving all character `Item` IDs. However, because Quill Delta represents nesting solely as `{ indent: number }` on `\n`, it cannot natively represent arbitrary nested container hierarchies (such as a two-paragraph blockquote inside a list item inside a callout box) without custom compound attribute encoding.

#### 3.4.3 Paradigm 2: `Y.XmlFragment` / `Y.XmlElement` (`y-prosemirror` v1 and v2)
In `y-prosemirror`, a ProseMirror document is bound to a `Y.XmlFragment`:
- In **v1 (`y-prosemirror` 1.x / Yjs 13)**: Every ProseMirror element is a `Y.XmlElement(nodeName)` with attributes stored in its internal map and inline text stored in a child `Y.XmlText`. Additionally, on every remote edit, `_typeChanged` (`v1.2.15/src/plugins/sync-plugin.js`, lines 693–705) rebuilt the top-level fragment array and dispatched a single full-document replacement transaction (`this._tr.replace(0, this.prosemirrorView.state.doc.content.size, ...)`), which infamously broke ProseMirror plugins relying on incremental step position maps ([`y-prosemirror` Issue #113](https://github.com/yjs/y-prosemirror/issues/113); Moment devlog, [*Lies I was Told About Collaborative Editing, Part 2*](https://www.moment.dev/blog/lies-i-was-told-pt-2)).
- In **v2 (`@y/prosemirror` / Yjs 14 rewrite)**: As documented in `PROJECT_GOALS.md` and `CAVEATS.md` (lines 277–307), the new binding uses `lib0/delta` to compute and apply incremental ProseMirror `Transform` steps rather than replacing the whole document, and inlines text directly inside the parent `Y.Type` rather than wrapping it in an anonymous nested `Y.Text`.
- **Fundamental Unsolved Caveat — Node Splitting, Merging, and Lifting**: Even with the Yjs 14 rewrite, `y-prosemirror/CAVEATS.md` (lines 285–307) explicitly documents the tree impedance mismatch:
  > *"ProseMirror's structural operations — splitting a node, merging two siblings, lifting a child out of its parent — have no first-class representation in Yjs. As a result, concurrent edits around these operations can diverge from ProseMirror's intended semantics. Concretely, splitting a paragraph at offset `n` is implemented in the CRDT as:
  > 1. Delete everything after `n` in the original node.
  > 2. Insert a new node containing the deleted content."*
- **Why `y-prosemirror` discussed Depth-Marker Flattening (`CAVEATS.md`, lines 294–306)**:
  The `y-prosemirror` authors explicitly note that flattening the document into a single sequence with depth markers:
  ```
  <doc depth=0><p depth=1>hello<p depth=1>world
  ```
  *"gives a natural representation of splits, merges, and lifts"*, and state their future plan to explore wrapping a flat depth-marker sequence in a tree-shaped API via `lib0/delta/transformers`.

#### 3.4.4 Paradigm 3: BlockSuite / AFFiNE (`@blocksuite/store` Flat Block Map)
BlockSuite (the editor framework powering AFFiNE) rejects `Y.XmlFragment` and instead models every document (`Workspace` / `Page`) as a flat `Y.Map` of blocks inside a `Y.Doc`:
```json
{
  "block1": {
    "sys:id": "block1",
    "sys:flavour": "affine:root",
    "sys:children": ["block2"]
  },
  "block2": {
    "sys:id": "block2",
    "sys:flavour": "affine:note",
    "sys:children": ["block3", "block4"]
  },
  "block3": {
    "sys:id": "block3",
    "sys:flavour": "affine:paragraph",
    "sys:children": [],
    "prop:type": "h1",
    "prop:text": [{ "insert": "This is a heading" }]
  },
  "block4": {
    "sys:id": "block4",
    "sys:flavour": "affine:paragraph",
    "sys:children": [],
    "prop:type": "text",
    "prop:text": [
      { "insert": "This is a " },
      { "insert": "normal", "attributes": { "background": "red" } },
      { "insert": " text" }
    ]
  }
}
```
- **Key Architectural Properties of BlockSuite**:
  1. **Unified `affine:paragraph` Flavour with `prop:type`**: Notice that `"block3"` (an `h1` heading) and `"block4"` (a normal paragraph) share the same `"sys:flavour": "affine:paragraph"`, distinguishing headings (`"h1"`..`"h6"`), blockquotes (`"quote"`), and plain paragraphs (`"text"`) via the mutable LWW property `"prop:type"`! Thus, **converting a paragraph to a heading in BlockSuite is an $O(1)$ map property update (`yBlock.set("prop:type", "h1")`)** that preserves the block's `sys:id` and its entire `"prop:text": Y.Text` CRDT history!
  2. **Per-Block `sys:children: Y.Array<string>`**: Any block can have nested child blocks (indented paragraphs, nested list items) by storing their block IDs in `"sys:children"`.
  3. **Trade-off**: Because each block has a separate `"prop:text": Y.Text`, splitting a block on `Enter` still creates a new block ID (`block5`) and moves the trailing substring into `block5`'s new `Y.Text`.

---

## 4. Critical Operations & Edge Cases on Blocks

To design a mathematically sound rich-text CRDT, we must analyze the exact mechanics of the five core structural block operations under concurrency.

### 4.1 Block Splitting (`Enter` Key)

Suppose a paragraph contains `"Hello World"` and Peer A presses `Enter` between `"Hello "` and `"World"` while Peer B concurrently inserts `"Brave "` before `"World"`.

| Aspect | Tree of Containers (`y-prosemirror`, `loro-prosemirror`, BlockSuite) | Flat Sequence + Block Markers (Automerge 2.2, `Y.Text`, Lava Proposed) |
| :--- | :--- | :--- |
| **CRDT Operation Executed by Peer A** | 1. `P1.text.delete(6, 5)` (deletes `"World"` from `P1`)<br>2. `doc.children.insert(1, P2)`<br>3. `P2.text.insert(0, "World")` (new char IDs!) | 1. `seq.insert(index=6, BlockMarker(type="paragraph", parents=P1.parents))` |
| **Concurrent Edit by Peer B** | `P1.text.insert(leftOrigin=' ', "Brave ")` | `seq.insert(leftOrigin=' ', "Brave ")` |
| **Merged State After Sync** | **ANOMALY / CORRUPTION**:<br>`P1`: `"Hello Brave "` (because `"Brave "` was inserted into `P1` and not deleted by Peer A)<br>`P2`: `"World"`<br>Peer B's `"Brave "` is stranded at the end of `P1` instead of preceding `"World"` in `P2`! Even worse, if Peer B edited `"World"` to `"Worlds"`, `P1` becomes `"Hello s"` and `P2` becomes `"World"`! | **EXACT INTENT PRESERVATION**:<br>`[Block(P)] "Hello " [Block(P)] "Brave World"` (or `"Hello Brave " [Block(P)] "World"` depending on whether `Enter` was anchored before or after `' '`). `"World"` is never deleted or duplicated; `"Worlds"` stays intact as `"Worlds"`! |
| **Effect on Inline Spans & MD-LD Annotations** | Any span/comment/MD-LD anchor inside `"World"` in `P1` is tombstoned or orphaned when `"World"` is deleted from `P1`. | All character `FugueId`s and paired `SpanId` anchors in `"World"` remain completely untouched. |

#### Special Case: Splitting at the End of a Heading
When a user presses `Enter` at the very end of `# Heading 1`, standard editor UX creates a new **Paragraph** (`type = "paragraph"`), not another `Heading 1`. Conversely, pressing `Enter` in the *middle* of `# Heading 1` splits it into two `Heading 1` blocks (or keeps the top half as `Heading 1` and makes the bottom half `Heading 1`).
- **Why Leading Block Markers (Automerge 2.2) Handle This Cleaner Than Trailing `\n` (Quill)**:
  - With **Leading Block Markers**: `[Block(H1)] "My Heading"`.
    - Pressing `Enter` at the end inserts `[Block(P)]` at the end: `[Block(H1)] "My Heading" [Block(P)]`.
    - Pressing `Enter` in the middle inserts `[Block(H1)]` in the middle: `[Block(H1)] "My " [Block(H1)] "Heading"`.
    - In both cases, it is a single insertion of the new block's marker!
  - With **Trailing `\n` Markers (Quill)**: `"My Heading\n{header: 1}"`.
    - Because the `{ header: 1 }` attribute resides on the *trailing* `\n`, pressing `Enter` in the middle (`"My "`) inserts a new `\n` after `"My "`. If the editor simply inserts a plain `\n`, then `"My \n"` loses its heading style and becomes a plain paragraph while `"Heading\n{header: 1}"` stays a heading! To keep `"My "` as a heading, the editor must explicitly insert `\n{header: 1}`. Worse, if the user presses `Enter` at the very end of `"My Heading"` (just *before* `\n{header: 1}`), inserting a plain `\n` before `\n{header: 1}` turns `"My Heading"` into a plain paragraph and leaves an empty `Heading 1` on the next line! Thus, in Quill, pressing `Enter` at the end of a heading requires mutating the existing `\n` or inserting *after* `\n`. **Leading Block Markers completely eliminate this trailing-newline inversion.**

### 4.2 Block Merging (`Backspace` at Start of Block / `Delete` at End of Block)

Suppose `[Block_1(H1)] "Title"` is followed by `[Block_2(P)] "Body"`, and the user places the caret at the start of `"Body"` and presses `Backspace` (joining `Block_2` into `Block_1`).
- **Which Block's Type Wins?**
  - In every major editor (ProseMirror `joinBackward`, Google Docs, Notion, Markdown), merging `Block_2` backward into `Block_1` preserves `Block_1`'s block type (`H1`), producing `[Block_1(H1)] "TitleBody"`.
  - Under **Leading Block Markers**: `[Block_1(H1)] "Title" [Block_2(P)] "Body"`. Pressing `Backspace` before `"Body"` simply **deletes `[Block_2(P)]`** (`joinBlock`)! Because `[Block_1(H1)]` still precedes `"TitleBody"`, the merged block automatically and deterministically inherits `Block_1(H1)`'s type with zero extra mutations!
  - What if `Block_1` was an **empty** paragraph (`[Block_1(P)] "" [Block_2(H1)] "Title"`) and the user presses `Backspace` at the start of `"Title"` (or `Delete` in `Block_1`)? The user intends to delete the empty line above the heading, keeping `"Title"` as `H1`. In Leading Block Markers, the editor deletes `[Block_1(P)]` rather than `[Block_2(H1)]`, preserving `[Block_2(H1)] "Title"`.

### 4.3 Block Type Conversion (e.g., `Paragraph` $\leftrightarrow$ `Heading` $\leftrightarrow$ `Callout`)
- **In `y-prosemirror` (v1) and `loro-prosemirror`**: Because `Y.XmlElement.nodeName` is immutable and `loro-prosemirror` requires `eqNodeName(obj, node)` (`src/lib.ts:227`), converting a `<paragraph>` into a `<heading>` deletes the entire node container and creates a new container, destroying all character IDs inside the block.
- **In Leading Block Markers (Automerge 2.2 / Lava Proposed)**: Changing a block's type updates the `type` and `attrs` fields on the block marker's attribute payload (`updateBlock` / `RichTextCrdt.updateSpan` on the block marker's `SpanId`). All text characters and inline spans in the block remain untouched.

### 4.4 Indentation vs. Nested Block Containers (Lists, Blockquotes, Callouts)
Consider a blockquote containing a bulleted list with two items, where the second item has two paragraphs:
```markdown
> - First bullet item
> - Second bullet item, paragraph 1
>
>   Second bullet item, paragraph 2
```
How do the different models represent this?
1. **Flat `{ indent: number }` (Quill Delta)**: Cannot distinguish whether the second paragraph is a continuation paragraph inside the second bullet item or a new paragraph outside the list, nor can it represent a list inside a blockquote vs. a blockquote inside a list.
2. **Automerge `parents: string[]` on Leading Block Markers**:
   - Marker 1: `{ type: "paragraph", parents: ["blockquote", "unordered-list-item"] }` $\to$ `"First bullet item"`
   - Marker 2: `{ type: "paragraph", parents: ["blockquote", "unordered-list-item"] }` $\to$ `"Second bullet item, paragraph 1"`
   - Marker 3: `{ type: "paragraph", parents: ["blockquote", "unordered-list-item"] }` (Wait: how does Automerge distinguish two separate `unordered-list-item`s from one `unordered-list-item` containing two `paragraph`s?)
   - **Critical Edge Case in Automerge's `parents: string[]` Schema**: Look closely at `automerge-prosemirror` (`basicSchema.ts:398–413` and `rich-text-schema.md:221–239`): in Automerge's schema, `parents` is just `string[]` (e.g., `["blockquote", "ordered-list-item"]`). Because `parents` only stores *type names* without container instance IDs, two consecutive block markers with `{ parents: ["blockquote", "ordered-list-item"], type: "paragraph" }` are always parsed as **two separate list items** (each containing one paragraph), OR if `ordered-list` is in `parents` and `ordered-list-item` is the `type`, a list item cannot contain multiple child paragraphs!
   - **How to Fix This Cleanly in a Block-Marker CRDT**:
     Either:
     - **Option 1 (`isContinuation: boolean` or explicit container `id` in `parents`)**: Each entry in `parents` is a `BlockParent(type: BlockContainerType, groupId: SpanId?)` (or the block marker carries a flag `continuesParentItem: Boolean`). When `continuesParentItem == false` (default on `Enter` in a list), a new `<li>` is opened; when `continuesParentItem == true` (`Shift+Enter` or `Enter` to add a nested paragraph inside the same `<li>`), it stays inside the current `<li>`!
     - **Option 2 (Markdown-faithful line/block markers)**: Each paragraph/line has its ancestor stack `parents: List<BlockWrapper>` (`Blockquote`, `Callout(kind)`, `ListItem(kind, markerId)`), where two paragraphs sharing the same `ListItem.markerId` belong to the same `<li>`! This gives the flat block-marker model **full structural isomorphism with CommonMark and ProseMirror** while keeping 100% of the text in a single `Fugue` sequence.

---

## 5. Compound Constructs: Tables, Multi-Column Layouts, and Embedded Blocks

### 5.1 Why Tables Are the Hardest Construct in Collaborative Rich Text

A rich-text table is fundamentally a **two-dimensional (2D) structure** whose cells each contain rich text (or nested blocks). Unlike prose—which has a 1D reading order—tables support orthogonal structural mutations along **both** the row axis and the column axis simultaneously:
1. Insert / Delete / Move Row $r$.
2. Insert / Delete / Move Column $c$.
3. Edit rich text inside Cell $(r, c)$.
4. Merge / Split rectangular cell regions (`colspan`, `rowspan`).
5. Format row/column/cell attributes (header row, column alignment, column width, cell background).

Let us compare the three architectural models for tables in CRDTs.

---

### 5.2 Model T1: Hierarchical Row-Major Tree (`Table -> Row -> Cell`)

- **Used by**: HTML DOM (`<table><tr><td>`), ProseMirror (`prosemirror-tables`), `y-prosemirror`, `loro-prosemirror`, Lexical.
- **Structure**:
  ```
  Table (Y.XmlElement / LoroMap)
   └── children: List<TableRow>
        ├── Row_0 (Y.XmlElement / LoroMap)
        │    └── children: List<TableCell>
        │         ├── Cell_0_0 -> Paragraph -> Text
        │         └── Cell_0_1 -> Paragraph -> Text
        └── Row_1 (Y.XmlElement / LoroMap)
             └── children: List<TableCell>
                  ├── Cell_1_0 -> Paragraph -> Text
                  └── Cell_1_1 -> Paragraph -> Text
  ```

#### The Four Concurrency Failures of Model T1:

1. **Failure 1: Concurrent Row Insertion + Column Insertion (The Ragged Table Anomaly)**
   - **Initial State**: A $2 \times 2$ table ($R_0, R_1$, each containing $2$ cells).
   - **Peer A (Insert Row $R_2$)**: Sees $2$ columns, so it creates `Row_2` containing $2$ cells (`[Cell_2_0, Cell_2_1]`) and inserts `Row_2` into `Table.children`.
   - **Peer B (Insert Column $C_2$)**: Sees $2$ rows ($R_0, R_1$), so it inserts `Cell_0_2` into `Row_0.children` and `Cell_1_2` into `Row_1.children`.
   - **Merged State**:
     - `Row_0` has **3 cells**: `[Cell_0_0, Cell_0_1, Cell_0_2]`
     - `Row_1` has **3 cells**: `[Cell_1_0, Cell_1_1, Cell_1_2]`
     - `Row_2` has **2 cells**: `[Cell_2_0, Cell_2_1]` — **MISSING `Cell_2_2`!**
   - The table is now **non-rectangular (ragged)**.
   - **What happens in `prosemirror-tables` + `y-prosemirror` (`CAVEATS.md`, lines 458–475 & ProseMirror Discuss #1168)**:
     `prosemirror-tables` registers an `appendTransaction` hook (`fixTables`) that scans for ragged tables and inserts missing cells (or deletes empty tables). When Peer A and Peer B receive the merged ragged table over Yjs, *both* peers' `fixTables` hooks fire simultaneously, and each peer independently inserts its own repair `table_cell` into `Row_2`. When those two repair transactions sync, `Row_2` now has **4 cells** while `Row_0` and `Row_1` have **3 cells**—triggering another round of `fixTables` across all peers! As `y-prosemirror/CAVEATS.md` warns, `fixTables` must be explicitly disabled on incoming CRDT sync transactions, leaving the table permanently ragged in the CRDT state.

2. **Failure 2: Column Operations Are $O(R)$ Non-Atomic Multi-Container Edits**
   - Because columns do not exist as first-class objects in a row-major tree, inserting, deleting, or reordering a column requires mutating `Row_i.children` across every row $i \in \{0 \dots R-1\}$.
   - If Peer A moves Column 1 to Column 3 while Peer B edits text in Cell $(0, 1)$, Peer A must delete `Cell_0_1` from index 1 of `Row_0` and insert a new cell at index 3 of `Row_0`, **destroying Peer B's concurrent text edit in `Cell_0_1`**.

3. **Failure 3: Concurrent `colspan` / `rowspan` Cell Merging**
   - In `prosemirror-tables`, merging cells $(0,0)$ and $(0,1)$ into a `colspan=2` cell sets `attrs.colspan = 2` on `Cell_0_0`, moves `Cell_0_1`'s content into `Cell_0_0`, and **deletes `Cell_0_1` from `Row_0.children`**.
   - If Peer A merges $(0,0)+(0,1)$ while Peer B concurrently deletes Column 1 (or merges $(0,1)+(0,2)$), the sum of `colspan`s in `Row_0` no longer equals the number of columns in the table, corrupting the column alignment of all subsequent cells in `Row_0`.

---

### 5.3 Model T2: 2D Coordinate Grid / Relational Matrix CRDT (`Rows × Cols + CellMap`)

- **Primary Sources**:
  - Elena Yanakieva, Philipp Bird, and Annette Bieniusa. *A Study of Semantics for CRDT-based Collaborative Spreadsheets*. Proceedings of the 10th Workshop on Principles and Practice of Consistency for Distributed Data (**PaPoC 2023**), pp. 37–43, ACM (`doi:10.1145/3578358.3591324`).
  - Matthew Weidner, [*CRDT Survey, Part 2: Semantic Techniques — Spreadsheet Grid*](https://mattweidner.com/2023/09/26/crdt-survey-2.html) (2023) & `composablesys/collabs`.
  - BlockSuite / AFFiNE `affine:database` & `affine:table` ([BlockSuite Issue #3019](https://github.com/toeverything/blocksuite/issues/3019)).
  - Loro Documentation: [*How to Choose the Right CRDT Types*](https://loro.dev/docs/concepts/choose_crdt_type) & [*Rows n' Columns Loro Integration*](https://docs.rowsncolumns.app/collaboration/loro-collaboration).

#### 5.3.1 Core Data Structure
Instead of nesting cells inside rows, a 2D Table CRDT decomposes the table into **three orthogonal components**:

```
               cols: Fugue<ColId> (or MovableList<ColId>)
               [ col_A ("Name") ]   [ col_B ("Role") ]   [ col_C ("Status") ]
                        |                    |                    |
rows:                   v                    v                    v
Fugue<RowId>
[ row_1 ] --->  cells[(row_1, col_A)]  cells[(row_1, col_B)]  cells[(row_1, col_C)]
[ row_2 ] --->  cells[(row_2, col_A)]  cells[(row_2, col_B)]  cells[(row_2, col_C)]
[ row_3 ] --->  cells[(row_3, col_A)]  cells[(row_3, col_B)]  cells[(row_3, col_C)]
```

1. **Row Axis (`rows: UndoableFugue<RowId>` or `MovableList<RowId>`)**:
   An ordered sequence of immutable `RowId`s, paired with a lattice-merged attribute map `rowMeta: Map<RowId, RowAttributes>` (`isHeader`, `height`).
2. **Column Axis (`cols: UndoableFugue<ColId>` or `MovableList<ColId>`)**:
   An ordered sequence of immutable `ColId`s, paired with `colMeta: Map<ColId, ColAttributes>` (`alignment: Left|Center|Right`, `width`, `name`, `mdldPredicate`).
3. **Cell Matrix (`cells: Map<CellKey(RowId, ColId), RichTextCrdt<T>>`)**:
   A CRDT map keyed by the composite identifier `(rowId, colId)`. Each entry is an independent `RichTextCrdt<T>` (or in Loro, a `mergeableMapChildContainer` via `ensureMergeableText` keyed by `"${rowId}:${colId}"`; in Kuilt, a semilattice map where `mapA.piece(mapB)` joins entries with the same `CellKey(rowId, colId)` via `cellA.piece(cellB)`!).

#### 5.3.2 How Model T2 Solves Every Concurrency Anomaly
1. **Concurrent Row Insertion + Column Insertion (`O(1)` Commutativity)**:
   - Peer A inserts `row_3` into `rows` ($1$ operation).
   - Peer B concurrently inserts `col_C` into `cols` ($1$ operation).
   - After merge, `rows = [row_1, row_2, row_3]` and `cols = [col_A, col_B, col_C]`.
   - The rendered grid is defined as the **Cartesian product** `visibleRows × visibleCols` ($3 \times 3 = 9$ cells).
   - For the intersection `(row_3, col_C)`, `cells[(row_3, col_C)]` simply evaluates to `RichTextCrdt.empty()` until someone types in it—and if two peers concurrently type into `(row_3, col_C)` after seeing the row/column, their `RichTextCrdt` states merge deterministically under the shared deterministic key `CellKey(row_3, col_C)`! **A ragged table is mathematically impossible.**
2. **Row and Column Reordering (`O(1)` Identity-Preserving Move)**:
   - Reordering Column B before Column A updates only `cols`. None of the `cells[(rowId, colId)]` entries are moved, deleted, or re-created. Concurrent edits inside `cells[(row_1, col_B)]` are $100\%$ preserved.
3. **Concurrent Column Deletion + Cell Editing (Yanakieva et al., PaPoC 2023)**:
   - Suppose Peer A deletes `col_B` while Peer B concurrently edits `cells[(row_2, col_B)]`.
   - Because `cells[(row_2, col_B)]` is stored in `cells` keyed by `(row_2, col_B)` and `col_B` is tombstoned in `cols` (`ReversibleDeletions<FugueId>`), two clean policies are supported:
     - **Delete-Wins with Undo Preservation**: `col_B` is hidden because it is deleted in `cols`, while Peer B's edit is safely retained inside `cells[(row_2, col_B)]`. If Peer A (or Peer B) undoes the deletion of `col_B`, `col_B` reappears with Peer B's concurrent edit intact!
     - **Keep/Restore-Wins (Yanakieva et al. 2023)**: Editing `cells[(row_2, col_B)]` emits an `undelete`/`restore(col_B)` operation on `cols` so the edited column remains visible.
4. **Cell Merging / Spanning (`colspan` & `rowspan`) without Deleting Underlying Cells**:
   - Instead of deleting covered cells from a row list (as `prosemirror-tables` does), cell spans are represented as **Grid Range Anchors**:
     ```kotlin
     data class CellMergeSpan(
         val startRow: RowId,
         val endRow: RowId,   // inclusive in visibleRows order
         val startCol: ColId,
         val endCol: ColId,   // inclusive in visibleCols order
     )
     ```
   - If a column `col_new` is concurrently inserted between `startCol` and `endCol`, the merged cell naturally expands across `col_new` (just like a Peritext span!), and the grid remains strictly rectangular because underlying `(rowId, colId)` coordinates are never deleted from the axis lists.
   - If two peers concurrently create overlapping `CellMergeSpan`s, deterministic LWW tie-breaking on `(lamport, replicaId)` deactivates the lower-priority overlapping merge without corrupting table geometry.

---

### 5.4 Model T3: Inline Delimiter / Pipe-Table Markers in Sequence CRDT
- **Mechanism**: Encoding tables inside the flat text sequence using `[TableStart]`, `[RowBreak]`, and `[CellBreak]` marker tokens (or raw Markdown pipe `|` and `\n` characters).
- **Why Model T3 Fails for Tables**:
  - Just like Model T1, a 1D stream of `[RowBreak]` and `[CellBreak]` tokens is row-major. Inserting a column requires inserting $R$ separate `[CellBreak]` tokens across the text stream, and concurrent row + column insertions produce rows with mismatched `[CellBreak]` counts.
  - Therefore, while a **1D sequence with block markers (Model A)** is optimal for prose blocks (headings, paragraphs, lists, blockquotes, code blocks), **2D tables require an embedded 2D Coordinate Grid CRDT (Model T2)**.

---

## 6. Comparative Trade-off Matrix & Implications for Lava

### 6.1 Comparative Matrix of Block & Compound CRDT Architectures

| Evaluation Criterion | Model A: Flat Sequence + Leading Block Markers *(Automerge 2.2 / Lava Recommended)* | Model A2: Flat Sequence + Trailing `\n` Attrs *(Quill / `Y.Text` / `LoroText` Delta)* | Model C: Nested Container Tree *(`y-prosemirror` / `loro-prosemirror`)* | Model D: Flat Block Map + Child IDs *(BlockSuite / AFFiNE / `LoroTree`)* |
| :--- | :--- | :--- | :--- | :--- |
| **Block Split (`Enter`) Complexity** | **$O(\log N)$**: Insert 1 `BlockMarker` token | **$O(\log N)$**: Insert 1 `\n` token | **$O(K + \log N)$**: Delete tail text + create new container + re-insert $K$ chars | **$O(K + \log B)$**: Delete tail text + create new block + re-insert $K$ chars |
| **Block Merge (`Backspace`) Complexity** | **$O(\log N)$**: Delete 1 `BlockMarker` token | **$O(\log N)$**: Delete 1 `\n` token | **$O(K + \log N)$**: Delete 2nd container + re-insert $K$ chars into 1st container | **$O(K + \log B)$**: Delete 2nd block + re-insert $K$ chars into 1st block |
| **Character `FugueId` Identity Across Split/Merge** | **100% Preserved** | **100% Preserved** | **Lost** on split-off / merged half | **Lost** on split-off / merged half |
| **Concurrent Edit + Block Split** | **Commutes cleanly** (no lost or duplicated text) | **Commutes cleanly** | **Orphans or duplicates** concurrent edits in split half | **Orphans or duplicates** concurrent edits in split half |
| **Block Type Change (`P` $\to$ `H1`)** | **$O(1)$**: Update `BlockMarker` attribute payload | **$O(1)$**: Format trailing `\n` | **Destructive** in `y-prosemirror` / `loro-prosemirror` (`nodeName` mismatch recreates node) | **$O(1)$** in BlockSuite (`prop:type` update on `affine:paragraph`) |
| **Cross-Block Inline Formatting / Selection** | **Native**: Single `SpanRange` across blocks | **Native**: Single format range across `\n` | **Fragmented**: Requires separate marks per leaf `Y.XmlText` / `LoroText` | **Fragmented**: Requires multi-block selection manager + separate marks |
| **Arbitrary Block Nesting (Lists in Blockquotes)** | **High**: Via `parents: List<BlockWrapper>` path on `BlockMarker` | **Low**: Limited to flat `{ indent: Int }` | **Native**: Recursive container nesting | **High**: Recursive `sys:children` or `MovableTree` |
| **Block-Level Drag-and-Drop Move** | Copy/delete range (until list move op) | Copy/delete range | Copy/delete container | **Native $O(1)$** with `MovableTree` / `LoroMovableList` |
| **MD-LD (`{=IRI}`, `[text] {...}`) Compatibility** | **Maximal**: Value-carrier spans & block subjects live in one `UndoableFugue` | **Moderate**: Trailing `\n` reverses MD-LD `# Heading {=IRI}` attachment order | **Poor**: Block split/merge destroys MD-LD carrier `SpanId`s and `FugueId`s | **Moderate**: Per-block isolation complicates cross-block MD-LD subject scope |

---

### 6.2 Concrete Architectural Recommendations for Lava (`kuilt-ext-rich-text` & `core`)

Lava already possesses an industrial-grade foundation in `kuilt-ext-rich-text`:
- **`RichTextCrdt<T : Quilted<T>>`**: Backed by `UndoableFugue<RichTextItem>` and `SpanAttributeMap<T>`, with multi-peer reversible deletions (`ReversibleDeletions<FugueId>`), Peritext 4-mode boundary resolution (`ExpandBehavior.None`, `Before`, `After`, `Both`), lattice-merged span payloads (`T : Quilted<T>`), and homomorphic causal compaction (`RichTextGcCoordinator`).
- **Single Causal Dot-Space Invariant (`docs/agents/crdt-engineering.md`)**: `causalDots()` and `causalFloor()` delegate to the underlying `Fugue` op-log so `Quilter`'s `CutFrontier` remains unified.

Based on the primary-source findings in this report, we recommend a **Hybrid Two-Tier Architecture** for block and compound constructs in Lava:

#### Recommendation 1: Represent Prose Blocks via Leading Block Delimiters in `RichTextCrdt<T>`
Rather than fragmenting prose into one `RichTextCrdt` per paragraph (which would break `FugueId` continuity on `Enter`/`Backspace`, complicate `Quilter` dot-spaces, and sever MD-LD carrier spans on block splits), keep the document's prose flow in a **single `RichTextCrdt<LavaSpanPayload>`**:
1. **Block Delimiter Representation**:
   - Every block begins with a canonical `\n` character (or dedicated `BlockBreak` character at block boundaries) annotated by a non-expanding (`ExpandBehavior.None`) block-marker span, **or** a point-anchored `BlockMarker` attribute entry in `SpanAttributeMap<T>`.
   - Even simpler—and 100% compatible with the existing `RichTextItem.Text(Char)` + `RichTextItem.Anchor(SpanId)` representation in `RichTextCrdt.kt` without adding a third `RichTextItem` variant:
     - Each block boundary is delimited by a `\n` character wrapped in a 1-character `ExpandBehavior.None` span `[Start(blockSpanId, None)] '\n' [End(blockSpanId, None)]` (or leading block marker at index $0$).
     - Its `SpanAttributeMap` entry carries a lattice-merged `BlockFormat : Quilted<BlockFormat>`:
       ```kotlin
       @Serializable
       public data class BlockFormat(
           val kind: LWWRegister<BlockKind>,               // Paragraph, Heading(1..6), CodeBlock(lang), HorizontalRule, Embed(embedId)
           val wrappers: LWWRegister<List<BlockWrapper>>,  // Outermost-to-innermost: Blockquote, Callout(type), ListItem(ordered, itemId, checked)
           val mdldAnnotation: LWWRegister<MdldBlockMeta?> // e.g., {=ex:alpha .schema:Project label} attached to Heading/List/Quote
       ) : Quilted<BlockFormat>
       ```
2. **Why This Excels for Lava & MD-LD**:
   - **Zero Identity Loss on Split/Merge**: Pressing `Enter` inserts `\n` wrapped in a `BlockFormat` span (`splitBlock`). Pressing `Backspace` at the start of a block deletes that `\n` and its paired anchors (`joinBlock`), Reversible via `UndoableFugue.undeleteById`!
   - **Instant Block Type Conversion & Indentation**: Turning a paragraph into an `H2` or indenting a list item updates the `LWWRegister` inside `SpanAttributeMap[blockSpanId]` in $O(1)$ without touching any text characters.
   - **Full Nesting Fidelity**: Because `BlockWrapper.ListItem` includes an `itemId`, multiple paragraphs inside the same list item share the same `itemId`, overcoming Automerge's string-only `parents: string[]` limitation!
   - **Virtualization Ready**: As designed in `docs/research/06-kotlin-markdown-and-rich-text-editors.md`, the UI projection layer splits the `RichTextCrdt` sequence at block-marker boundaries into an immutable list of `VisualBlock` items rendered in a Compose `LazyColumn`, re-measuring only the edited block on keystrokes.

#### Recommendation 2: Represent Tables via a 2D Coordinate Grid CRDT (`TableCrdt`) Embedded by ID
For **tables**, avoid row-major nested lists (`Table -> Row -> Cell`) and instead use a **2D Coordinate Grid CRDT**:
1. **Structure of `TableCrdt<T : Quilted<T>>`**:
   - `rows: UndoableFugue<RowId>`: Ordered sequence of row IDs.
   - `cols: UndoableFugue<ColId>`: Ordered sequence of column IDs.
   - `rowMeta: SpanAttributeMap<RowMeta>` / `colMeta: SpanAttributeMap<ColMeta>`: Column alignments (`Left`, `Center`, `Right`), column widths, header flags, and optional MD-LD column predicate mappings (`?schema:lead`).
   - `cells: Map<CellCoord(RowId, ColId), RichTextCrdt<T>>`: Joined pointwise via `cellA.piece(cellB)` (semi-lattice join).
   - `merges: SpanAttributeMap<CellMergeSpan>`: Rectangular `(startRow, endRow, startCol, endCol)` spans for `colspan`/`rowspan`.
2. **Attachment to the Enclosing Document**:
   - In the main document's `RichTextCrdt`, a table is placed at a block boundary via `BlockKind.TableEmbed(tableId: TableId)` with `isEmbed = true`.
   - When exported to CommonMark / MD-LD text, `TableCrdt` serializes deterministically into a GitHub Flavored Markdown (GFM) pipe table with inline MD-LD `{...}` annotations inside each cell.

---

## 7. Primary References & Literature Citations

1. **Peritext (ACM CSCW 2022)**:
   - Geoffrey Litt, Sarah Lim, Martin Kleppmann, and Peter van Hardenberg. *Peritext: A CRDT for Collaborative Rich Text Editing*. Proceedings of the ACM on Human-Computer Interaction (PACMHCI), Vol. 6, No. CSCW2, Article 531, November 2022. DOI: [`10.1145/3555644`](https://doi.org/10.1145/3555644).
   - Open-Access PDF: [https://www.inkandswitch.com/peritext/static/cscw-publication.pdf](https://www.inkandswitch.com/peritext/static/cscw-publication.pdf)
   - Ink & Switch Essay: [https://www.inkandswitch.com/peritext](https://www.inkandswitch.com/peritext)
   - Reference Implementation: [https://github.com/inkandswitch/peritext](https://github.com/inkandswitch/peritext)

2. **Automerge 2.x Rich Text & Block Markers**:
   - Automerge Documentation — *Rich Text*: [https://automerge.org/docs/reference/documents/rich-text](https://automerge.org/docs/reference/documents/rich-text)
   - Automerge Documentation — *Rich Text Schema*: [https://automerge.org/docs/reference/under-the-hood/rich-text-schema](https://automerge.org/docs/reference/under-the-hood/rich-text-schema)
   - Alex Good, *Automerge 2.2: Rich Text* (May 2024): [https://automerge.org/blog/rich-text](https://automerge.org/blog/rich-text)
   - Ink & Switch Dispatch 004, *Universal version control and rich text on Automerge*: [https://www.inkandswitch.com/newsletter/dispatch-004](https://www.inkandswitch.com/newsletter/dispatch-004)
   - `automerge-prosemirror` Repository (`src/basicSchema.ts`, `src/pmToAm.ts`, `src/amToPm.ts`, `src/traversal.ts`): [https://github.com/automerge/automerge-prosemirror](https://github.com/automerge/automerge-prosemirror)
   - `automerge` Rust Changelog (`0.5.10` `split_block`, `join_block`, `update_block`, `update_spans`): [https://github.com/automerge/automerge/blob/main/rust/CHANGELOG.md](https://github.com/automerge/automerge/blob/main/rust/CHANGELOG.md)

3. **Loro Rich Text, Movable Trees, and ProseMirror Bindings**:
   - Zixuan Chen (Sepine), *Introduction to Loro's Rich Text CRDT* (2024): [https://loro.dev/blog/loro-richtext](https://loro.dev/blog/loro-richtext)
   - Loro Blog, *Movable tree CRDTs and Loro's implementation* (2024): [https://loro.dev/blog/movable-tree](https://loro.dev/blog/movable-tree)
   - Loro Documentation — *How to Choose the Right CRDT Types*: [https://loro.dev/docs/concepts/choose_crdt_type](https://loro.dev/docs/concepts/choose_crdt_type)
   - `loro-prosemirror` Repository (`src/lib.ts`): [https://github.com/loro-dev/loro-prosemirror](https://github.com/loro-dev/loro-prosemirror)
   - `loro` Rust Crate Documentation: [https://docs.rs/loro](https://docs.rs/loro)

4. **Yjs, `y-prosemirror`, Quill Delta, and BlockSuite / AFFiNE**:
   - Kevin Jahns, `yjs/yjs` Shared Types & Internal `Item` Architecture: [https://github.com/yjs/yjs](https://github.com/yjs/yjs) and [https://docs.yjs.dev/api/shared-types/y.xmltext](https://docs.yjs.dev/api/shared-types/y.xmltext)
   - `yjs/y-prosemirror` Architectural Caveats (`CAVEATS.md` — Node splitting/merging/lifting, depth-marker flattening, schema mismatches under concurrency, `fixTables` hazards): [https://github.com/yjs/y-prosemirror/blob/master/CAVEATS.md](https://github.com/yjs/y-prosemirror/blob/master/CAVEATS.md)
   - `yjs/y-prosemirror` Rewrite Goals (`PROJECT_GOALS.md` — `lib0/delta`): [https://github.com/yjs/y-prosemirror/blob/master/PROJECT_GOALS.md](https://github.com/yjs/y-prosemirror/blob/master/PROJECT_GOALS.md)
   - Quill Delta Specification (*Line Formatting & Newline Attributes*): [https://quilljs.com/docs/delta](https://quilljs.com/docs/delta)
   - BlockSuite / AFFiNE Documentation — *Store & Block Reactive Guide*: [https://docs.affine.pro/blocksuite-wip/store](https://docs.affine.pro/blocksuite-wip/store) and [https://blocksuite.io/blog/document-centric](https://blocksuite.io/blog/document-centric)

5. **Fugue, Movable Trees, ProseMirror Steps, and Collaborative Table CRDTs**:
   - Matthew Weidner, Martin Kleppmann, and Victor B. F. Gomes. *The Art of the Fugue: Minimizing Interleaving in Collaborative Text Editing*. arXiv:2305.00583, May 2023. [https://arxiv.org/abs/2305.00583](https://arxiv.org/abs/2305.00583)
   - Martin Kleppmann, Dominic P. Mulligan, Victor B. F. Gomes, and Alastair R. Beresford. *A highly-available move operation for replicated trees*. IEEE Transactions on Parallel and Distributed Systems, 33(7):1711–1724, October 2021. DOI: [`10.1109/TPDS.2021.3118603`](https://doi.org/10.1109/TPDS.2021.3118603). [https://martin.kleppmann.com/papers/move-op.pdf](https://martin.kleppmann.com/papers/move-op.pdf)
   - Martin Kleppmann and Alastair R. Beresford. *A Conflict-Free Replicated JSON Datatype*. IEEE Transactions on Parallel and Distributed Systems, 28(10):2733–2746, April 2017. DOI: [`10.1109/TPDS.2017.2697382`](https://doi.org/10.1109/TPDS.2017.2697382).
   - Elena Yanakieva, Philipp Bird, and Annette Bieniusa. *A Study of Semantics for CRDT-based Collaborative Spreadsheets*. In 10th Workshop on Principles and Practice of Consistency for Distributed Data (PaPoC 2023), pp. 37–43, ACM, May 2023. DOI: [`10.1145/3578358.3591324`](https://doi.org/10.1145/3578358.3591324).
   - Matthew Weidner, *CRDT Survey, Part 2: Semantic Techniques (Spreadsheet Grid)* (September 2023): [https://mattweidner.com/2023/09/26/crdt-survey-2.html](https://mattweidner.com/2023/09/26/crdt-survey-2.html)
   - Marijn Haverbeke, *Collaborative Editing in ProseMirror* (2015): [https://marijnhaverbeke.nl/blog/collaborative-editing.html](https://marijnhaverbeke.nl/blog/collaborative-editing.html)
