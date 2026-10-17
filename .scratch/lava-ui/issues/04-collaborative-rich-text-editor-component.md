# Collaborative Rich-Text Editor Component and Interaction Model

Type: grilling
Status: resolved
Blocked by: 01

## Question

How should the core rich-text editor component be built in Compose Multiplatform on top of `kuilt-ext-rich-text` (`Fugue` sequence CRDT with zero-length `Anchor` tokens), and how should dual-index caret mapping, IME text composition, floating format toolbars, and slash commands be handled?

## Context & Objectives

To maximize authoring fluidity, eliminate typing latency, and preserve semantic formatting integrity across distributed sessions:
1. **CRDT-to-Compose Layout Pipeline**: Establish the mapping pipeline transforming `Fugue<LavaElement>` (text characters paired with zero-length `Anchor` boundaries) into Compose text layouts (`AnnotatedString`, custom text layout engines) without full-document re-renders on incremental character insertions.
2. **Dual-Coordinate System & Caret Tracking**: Specify the runtime translation between the Unicode Caret Index (user-visible character offsets) and the Entity Index (internal CRDT tree nodes and anchor boundaries), enforcing deterministic caret behavior around non-expanding style and entity boundaries.
3. **IME Composition & Internationalization**: Design the composition buffer handling for dead keys and Input Method Editors (CJK, accented characters) ensuring uncommitted text remains local until confirmed, avoiding noisy or broken intermediate CRDT broadcast packets.
4. **Direct Formatting & Shortcut Modalities**: Define the authoring interactions:
   - Inline floating formatting menu (bold, italic, strikethrough, inline code, link).
   - Standard keyboard shortcuts (`Cmd+B`, `Cmd+I`, `Cmd+K`).
   - Markdown inline input transforms (auto-converting `# ` to headings, `- ` to bullet lists, `> ` to blockquotes).
   - Interactive `/` slash command popup for inserting block types, tables, and callouts.
5. **Linked Data (MD-LD) Annotation UX**: Design the user experience for attaching, inspecting, and editing semantic value carrier annotations (`{=IRI}`, `{+soft-object ?predicate}`, `{.Class}`) directly within the prose authoring flow.

---

## Answer

### 1. Decision Summary

To maximize authoring productivity, eliminate cognitive and typing latency, and preserve semantic data integrity across distributed collaborative sessions, Lava establishes a **Virtualized Block-Segmented Compose Multiplatform Rich-Text Editor Component**:

1. **Virtualized Block-Segmented Compose Layout Pipeline**:
   - Decomposes the document into discrete structural blocks (Paragraph, Heading, ListItem, CodeBlock, Blockquote, Callout, Table) rendered within a virtualized `LazyColumn`.
   - Each block maintains an independent `TextLayoutResult` cache. Keystrokes or remote peer updates invalidate only the specific affected block ($O(1)$ layout calculation), preventing full-document recomposition and guaranteeing 60fps typing responsiveness even in 50,000-word manuscripts.
   - A linear projection pipeline translates block-level Fugue sequences into Compose `AnnotatedString` instances, matching active `AnchorStart` and `AnchorEnd` tokens into `SpanStyle` segments while cleanly ignoring tombstoned anchors.

2. **Dual-Coordinate System with Peritext Boundary Expansion Caret Mapping**:
   - Maintains strict synchronous translation between the user-visible **Unicode Caret Index** ($U \in [0, N]$) and the underlying **Entity Index** ($E \in [0, M]$) in the `Fugue` sequence via `unicodeToEntity(u, bias)` and `entityToUnicode(e)`.
   - Enforces deterministic Peritext boundary expansion rules: formatting styles (`bold`, `italic`) expand according to `ExpandBehavior.Both` or `After` to sustain typing flow, whereas Linked Data annotations (`{=IRI}`, `{.Class}`) enforce strict `ExpandBehavior.None`, routing caret insertions at trailing boundaries strictly outside the `AnchorEnd` to prevent accidental pollution of semantic graph assertions.
   - Remote peer carets and selections broadcast stable `EntityId` positions over the ephemeral `PresenceChannel` and project to local Unicode coordinates, eliminating caret drift during concurrent typing.

3. **Local Ephemeral IME Composition Buffering & Internationalization**:
   - Isolates uncommitted Input Method Editor (IME) composition states (CJK phonetic candidate selection, dead-key accents) within a local, transient Compose UI buffer with visual composition underlines.
   - Zero intermediate CRDT mutations are broadcast across the network during active composition. Upon candidate confirmation (`CommitText`), the finalized string is dispatched atomically to the CRDT sequence as a single insertion batch, eliminating network sync churn and preventing remote edit interleaving during keystroke composition.

4. **Multi-Modal Direct Formatting, Shortcuts & Input Transforms**:
   - **Floating Selection Bubble**: Appears 150ms after a non-empty text selection is made, floating 8dp above the selection center, providing one-click toggles for formatting styles, links, and semantic annotations.
   - **Zero-Latency Keyboard Shortcuts**: Full parity for standard accelerator keys (`Cmd+B`, `Cmd+I`, `Cmd+K`, `Cmd+Shift+X`, `Cmd+Option+1..6`).
   - **Markdown Inline Auto-Transforms**: Empty-line block prefixes (`# `, `- `, `1. `, `> `, ```` ``` ````) and inline delimiter pairs (`**bold**`, `` `code` ``) convert instantly to styled blocks or spans. Pressing `Backspace` immediately after an auto-transform reverts to literal markdown syntax without data loss.
   - **Interactive Slash Command Palette (`/`)**: Typing `/` at the beginning of a block or word boundary triggers a caret-anchored popup offering fuzzy-searchable block insertion and conversion options.

5. **Linked Data (MD-LD) Semantic Annotation UX & Interactive Quad Inspection**:
   - **Semantic Pill Rendering**: Visualizes Linked Data annotations as subtle, non-intrusive colored pills (Purple for Subject `{=IRI}`, Blue for Predicate `{+IRI ?pred}`, Green for Class `{.Class}`) with dotted semantic underlines.
   - **Interactive Semantic Inspector**: Clicking an annotated pill opens an anchored popover allowing users to modify IRIs, select ontology predicates from local Quad Store suggestions, and inspect a real-time preview of emitted RDF quads.
   - **Empty Carrier Tombstoning**: Deleting all text inside an annotated entity tombstones the carrier, emitting zero RDF quads to avoid phantom graph assertions.

---

### 2. Virtualized Block-Segmented Compose Layout Pipeline

Rendering rich-text in Compose Multiplatform directly from a monolithic CRDT string causes severe layout thrashing. Because `AnnotatedString` is an immutable data structure, modifying a single character in a 100,000-character document forces the layout engine to re-measure all line breaks, re-shape all glyphs, and re-allocate font metric structures across the entire document.

To eliminate this computational overhead, Lava implements a **Block-Segmented Virtualized Layout Architecture**:

```
┌─────────────────────────────────────────────────────────────────────────┐
│               Document CRDT (kuilt-ext-rich-text: Fugue)                │
│  [Block 1: Heading]  ───  [Block 2: Paragraph]  ───  [Block 3: Quote]    │
└───────────────┬─────────────────────────┬──────────────────────┬────────┘
                │                         │                      │
                ▼                         ▼                      ▼
┌───────────────────────┐ ┌───────────────────────┐ ┌────────────────────┐
│ BlockState(1)         │ │ BlockState(2)         │ │ BlockState(3)      │
│ - Local Fugue Subtree │ │ - Local Fugue Subtree │ │ - Local Subtree    │
│ - TextLayoutResult    │ │ - TextLayoutResult    │ │ - TextLayoutResult │
└───────────────┬───────┘ └───────────┬───────────┘ └──────────┬─────────┘
                │                     │                        │
                ▼                     ▼                        ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                 LazyColumn Virtualized Editor Surface                   │
│  (Only visible blocks measured and composed on display refresh: 60fps)  │
└─────────────────────────────────────────────────────────────────────────┘
```

#### 2.1 Block Boundary Detection and Splitting
A document in Lava is structurally partitioned by newline tokens (`\n`) or explicit structural block boundary anchors:
- Each block corresponds to a discrete `BlockId` (derived from the Fugue ID of the block's leading element).
- Blocks carry block metadata: `BlockType` (`Paragraph`, `Heading(level)`, `ListItem(ordered, depth)`, `CodeBlock(language)`, `Blockquote`, `Callout(kind)`, `Table`).
- When a keystroke occurs, only the local block spanning the mutation recalculates its `AnnotatedString` and `TextLayoutResult`. All other blocks remain untouched in memory with cached layout measurements, ensuring constant-time ($O(1)$) latency on keystroke dispatch.

#### 2.2 Incremental Span Projection (`Fugue` to `AnnotatedString`)
Within each block, a linear projection pass transforms the local sequence of text characters and active zero-length paired anchors into Compose `SpanStyle` ranges:

```kotlin
data class EditorBlockState(
    val blockId: BlockId,
    val blockType: BlockType,
    val annotatedString: AnnotatedString,
    val entityIndexMap: EntityIndexMap, // Maps Unicode offsets to Fugue NodeIds
    val textLayoutResult: TextLayoutResult? = null
)

fun projectBlockToAnnotatedString(
    blockElements: List<RichTextItem<LavaPayload>>,
    theme: LavaThemeColors
): Pair<AnnotatedString, EntityIndexMap> {
    val textBuilder = StringBuilder()
    val spanStyles = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    val activeAnchors = mutableMapOf<String, OpenAnchor>() // keyed by opId
    val unicodeToEntity = IntArrayList()
    val entityToUnicode = IntArrayList()

    for (item in blockElements) {
        when (item) {
            is RichTextItem.Text -> {
                val unicodeOffset = textBuilder.length
                textBuilder.append(item.char)
                unicodeToEntity.add(item.nodeId)
                entityToUnicode.add(unicodeOffset)
            }
            is RichTextItem.Anchor -> {
                if (item.isTombstoned) continue
                entityToUnicode.add(textBuilder.length)
                when (item.type) {
                    AnchorType.Start -> {
                        activeAnchors[item.opId] = OpenAnchor(
                            startOffset = textBuilder.length,
                            payload = item.payload
                        )
                    }
                    AnchorType.End -> {
                        val open = activeAnchors.remove(item.opId) ?: continue
                        val endOffset = textBuilder.length
                        if (endOffset > open.startOffset) {
                            val spanStyle = resolvePayloadSpanStyle(open.payload, theme)
                            spanStyles.add(AnnotatedString.Range(spanStyle, open.startOffset, endOffset))
                        }
                    }
                }
            }
        }
    }

    val annotatedString = AnnotatedString(
        text = textBuilder.toString(),
        spanStyles = spanStyles
    )
    return annotatedString to EntityIndexMap(unicodeToEntity, entityToUnicode)
}
```

---

### 3. Dual-Coordinate System & Peritext Boundary Caret Mapping

In a collaborative rich-text editor, the user navigates user-visible characters, but the document engine manipulates both characters and zero-length control tokens. Resolving the ambiguity of cursor position at boundary tokens is essential to preserving authoring flow and preventing semantic corruption.

#### 3.1 Coordinate Spaces
1. **Unicode Caret Index ($U \in [0, N]$)**: The character offset displayed in the UI. For a block containing `"hello world"`, $U$ ranges from $0$ to $11$.
2. **Entity Index ($E \in [0, M]$)**: The index into the underlying Fugue sequence containing both characters and zero-length `Anchor` tokens.

```
Visual text:    b   o   l   d       [ A l i c e ] {=ex:Alice}
Unicode index:  0   1   2   3   4     5 6 7 8 9
Entity tokens:  [S:bold] 'b' 'o' 'l' 'd' [E:bold] ' ' [S:ld] 'A' 'l' 'i' 'c' 'e' [E:ld]
Entity index:     0       1   2   3   4     5      6    7     8   9  10  11  12   13
```

#### 3.2 Caret Bias & Boundary Expansion Behavior
When the cursor is placed at a boundary between text and an anchor token, the editor determines insertion placement using `CaretBias` and the anchor's `ExpandBehavior`:

| Anchor Type | Payload Kind | `ExpandBehavior` | Typing at Leading Boundary | Typing at Trailing Boundary |
| :--- | :--- | :--- | :--- | :--- |
| **Formatting** | `bold`, `italic`, `code` | `Both` or `After` | Outside `AnchorStart` (unless explicitly inside) | **Inside** `AnchorEnd` (inherits style) |
| **Semantic Entity** | `{=IRI}`, `{.Class}` | `None` | **Outside** `AnchorStart` | **Outside** `AnchorEnd` (never expands) |
| **Link** | `href: URL` | `None` | **Outside** `AnchorStart` | **Outside** `AnchorEnd` (never expands) |

- **Intent Preservation Invariant**: Because Linked Data annotations carry strict semantic assertions, characters typed immediately following an annotated span must *never* be swallowed into the entity IRI or RDF statement. The editor automatically sets insertion point `Fugue.insertAfter(anchorEndNodeId)`.
- **Formatting Continuation**: Conversely, an author typing at the end of a bold word expects the bold styling to continue naturally. The editor sets insertion point `Fugue.insertBefore(anchorEndNodeId)`.
- **Escaping Formatting**: If the author explicitly presses the shortcut (e.g. `Cmd+B`) while at the trailing boundary, the editor toggles the local insertion state to unstyled and places the next insertion after `AnchorEnd`.

#### 3.3 Remote Caret and Selection Awareness
Remote peers broadcast their cursor positions over the ephemeral `PresenceChannel` as stable `(BlockId, EntityId, SelectionLength)` tuples rather than fragile Unicode offsets:
- When a remote cursor update arrives, the local editor resolves the `EntityId` to the corresponding local block and Unicode offset using `entityToUnicode(entityId)`.
- The remote cursor and selection are rendered in an independent overlay layer above the text composable. This decouples remote caret motion from text recomposition, ensuring smooth 60fps cursor animation without re-evaluating text layouts.

---

### 4. Local Ephemeral IME Composition Buffering & Internationalization

Input Method Editors (IME) for East Asian languages (Chinese Pinyin, Japanese Kana/Kanji, Korean Hangul) and dead keys (accents such as `´` + `a` $\rightarrow$ `á`) use multi-phase text composition. Streaming uncommitted composition keystrokes directly into a distributed CRDT creates three critical points of friction:
1. **Excessive Network & CRDT Churn**: A single Chinese phrase (e.g. "北京") requires typing `b-e-i-j-i-n-g` followed by candidate selection, generating up to 14 intermediate insert and delete operations.
2. **Concurrent Interleaving Corruption**: If a collaborator's edit arrives while an author's IME buffer is active, concurrent CRDT insertions can interleave with the composing sequence, causing the IME candidate window to crash or select invalid glyphs.
3. **Severe Rollback Overhead**: Canceling an IME composition would require undoing multiple CRDT operations across all connected peers.

#### 4.1 Transient Local Composition Architecture
Lava completely decouples IME composition from the CRDT sequence:

```
[User Keystrokes] ──► [Compose Platform IME] 
                             │
                             ├─► [SetComposingText ("beijing")] ──► Local Compose UI Buffer (Composition Underline)
                             │                                       (Zero CRDT operations emitted!)
                             │
                             └─► [CommitText ("北京")] 
                                       │
                                       ▼ (Atomic Batch Insert)
                             [Lava DocumentRepository]
                                       │
                                       ▼ (1 Single CRDT Op)
                             [Fugue<RichTextItem> InsertBatch]
```

1. **Active Composition State**: While the platform IME emits `SetComposingText` or `SetComposingRegion`, the composing characters are rendered exclusively in the local UI composable with standard platform composition underlines (`TextDecoration.Underline`).
2. **Atomic Finalization on `CommitText`**: When the user selects a candidate word or presses Space/Enter to confirm, the IME dispatches `CommitText`. The editor converts the committed string into a single atomic batch insertion in `kuilt-ext-rich-text`, creating consecutive Fugue nodes in a single transaction.
3. **Graceful Cancellation on `FinishComposingText`**: If the user presses Escape or deletes the composition buffer, the local buffer is cleared with zero residue in the CRDT history.
4. **Concurrent Peer Isolation**: If remote peer edits arrive for the active block while composition is underway:
   - Remote edits occurring *outside* the composing range are applied immediately to the background Fugue sequence without resetting the IME buffer.
   - In the rare event that a remote edit targets the exact index of the active composition, the local editor immediately commits the current composition buffer before integrating the remote edit, preserving local work without crashing the IME session.

---

### 5. Multi-Modal Direct Formatting, Shortcuts & Input Transforms

To accommodate diverse user workflows without imposing cognitive friction, Lava provides four coordinated formatting modalities that work together seamlessly:

#### 5.1 Inline Floating Formatting Bubble (Selection Menu)
When the user selects a range of text using a mouse or keyboard selection:
- **Appearance Delay**: Debounced at 150ms after selection stabilization to avoid flicker during drag-selection.
- **Placement**: Centered horizontally above the selection range with an 8dp vertical offset, equipped with window boundary collision detection (flipping below the selection if near the top window header).
- **Controls**:
  - `B` Bold (`Cmd+B`)
  - `I` Italic (`Cmd+I`)
  - `S` Strikethrough (`Cmd+Shift+X`)
  - `<>` Inline Code (`Cmd+E`)
  - `🔗` Hyperlink (`Cmd+K`)
  - `🏷️` Linked Data Semantic Annotation (`Cmd+Option+E`)
  - Block Type Selector Dropdown (Paragraph, Heading 1–3, Bullet List, Code Block)
- **Dismissal**: Dismisses immediately upon clicking outside, typing any character, or pressing `Esc`.

#### 5.2 Zero-Latency Keyboard Ergonomics
All standard formatting operations execute via instant accelerator keys without requiring mouse interaction:

| Shortcut | Operation | CRDT Mutation |
| :--- | :--- | :--- |
| `Cmd+B` / `Ctrl+B` | Toggle Bold | Insert/Tombstone paired `Anchor(bold)` |
| `Cmd+I` / `Ctrl+I` | Toggle Italic | Insert/Tombstone paired `Anchor(italic)` |
| `Cmd+Shift+X` | Toggle Strikethrough | Insert/Tombstone paired `Anchor(strikethrough)` |
| `Cmd+E` / `Ctrl+E` | Toggle Inline Code | Insert/Tombstone paired `Anchor(code)` |
| `Cmd+K` / `Ctrl+K` | Insert / Edit Hyperlink | Opens Link Popover $\rightarrow$ `Anchor(link, url)` |
| `Cmd+Option+E` | Insert / Edit LD Annotation | Opens Semantic Inspector $\rightarrow$ `Anchor(ld:...)` |
| `Cmd+Option+1..6` | Convert to Heading 1–6 | Mutates block type metadata |
| `Cmd+Option+0` | Convert to Body Paragraph | Mutates block type metadata |
| `Cmd+Shift+7` | Ordered Numbered List | Mutates block type to `ListItem(ordered=true)` |
| `Cmd+Shift+8` | Bullet List | Mutates block type to `ListItem(ordered=false)` |
| `Cmd+Shift+9` | Task / Todo Checkbox List | Mutates block type to `ListItem(task=true)` |

#### 5.3 Markdown Inline Auto-Input Transforms
Writers accustomed to raw Markdown syntax enjoy instantaneous block conversions and inline delimiter expansion:

1. **Block-Level Prefixes** (Triggered when typing prefix followed by `Space` at the start of a block):
   - `# ` $\rightarrow$ Heading 1
   - `## ` $\rightarrow$ Heading 2
   - `### ` $\rightarrow$ Heading 3
   - `- ` or `* ` $\rightarrow$ Bullet List Item
   - `1. ` $\rightarrow$ Ordered List Item
   - `[] ` or `[ ] ` $\rightarrow$ Interactive Task Checkbox
   - `> ` $\rightarrow$ Blockquote
   - ```` ```<lang> ```` + Enter $\rightarrow$ Code Block with syntax highlighting
   - `--- ` $\rightarrow$ Horizontal Divider
2. **Inline Formatting Expansion**:
   - `**text**` + Space $\rightarrow$ Replaces asterisks with styled **text** (`Anchor(bold)`).
   - `*text*` + Space $\rightarrow$ Replaces asterisks with styled *text* (`Anchor(italic)`).
   - `` `text` `` + Space $\rightarrow$ Replaces backticks with inline `code` (`Anchor(code)`).
   - `[text](url)` + Space $\rightarrow$ Replaces syntax with hyperlinked text.
3. **Non-Destructive Reversal on Backspace**:
   - If an author types `# ` and it auto-converts to Heading 1, pressing `Backspace` immediately reverts the block back to a normal paragraph containing the literal `# ` characters. This guarantees that authors who intentionally desire raw Markdown characters are never trapped by automatic expansions.

#### 5.4 Interactive Slash Command Palette (`/`)
Typing `/` on an empty line or after a whitespace delimiter summons the caret-anchored Slash Command Palette:
- **Instant Search**: Filters across all block types, table insertions, callouts, and Linked Data templates with fuzzy keyword matching.
- **Keyboard Navigation**: `Up`/`Down` arrow keys navigate items; `Enter` commits selection; `Esc` dismisses.
- **Available Palette Items**:
  - `Text`: Plain paragraph
  - `Heading 1 / 2 / 3`: Structural headings
  - `Bullet List / Numbered List / Task List`: Lists
  - `Code Block`: Monospace code editor with language selector
  - `Quote`: Indented blockquote
  - `Callout`: Highlighted box (Info, Warning, Tip, Note)
  - `Table`: Interactive 2D data grid
  - `Linked Data Entity`: Semantic entity insertion template
  - `Divider`: Horizontal thematic break

---

### 6. Linked Data (MD-LD) Annotation UX & Interactive Quad Inspection

Lava's hallmark capability is the fusion of fluid prose authoring with decentralized Linked Data semantic graphs. Authors must be able to assert semantic facts without writing tedious RDF statements or managing brittle curly-brace formulas.

#### 6.1 Visual Representation: Inline Semantic Pills
Linked Data annotations embedded in text render as elegant, non-intrusive inline semantic pills:

```
In 1968, [Douglas Engelbart]{=ex:Engelbart .Person} gave the Mother of All Demos.
                         └───────────────────────┘
                                   │
                                   ▼
          ┌────────────────────────────────────────────────────────┐
          │  Douglas Engelbart  [ 🆔 ex:Engelbart ] [ 🏷️ Person ]  │  (Subtle purple/green pill)
          └────────────────────────────────────────────────────────┘
```

- **Subject Spans (`{=IRI}`)**: Rendered with a subtle purple background tint (`LavaTheme.colors.semanticSubject`), a miniature identity glyph (`🆔`), and a fine dotted underline.
- **Predicate / Soft Object Spans (`{+IRI ?pred}`)**: Rendered with a subtle blue tint (`LavaTheme.colors.semanticPredicate`) and relationship arrow glyph (`⇄`).
- **Class Spans (`{.Class}`)**: Rendered with a subtle emerald tint (`LavaTheme.colors.semanticType`) and category tag glyph (`🏷️`).
- **Unobtrusive Writing Mode**: In continuous reading and typing mode, pills integrate gracefully into prose typography without disrupting line heights or baseline alignment. Hovering the pointer over a pill highlights the boundary and reveals a summary tooltip.

#### 6.2 Interactive Semantic Inspector Popover
Clicking any semantic pill or pressing `Cmd+Option+E` while the cursor is inside an annotated span opens the anchored **Semantic Inspector Popover**:

```
┌─────────────────────────────────────────────────────────────────┐
│  Linked Data Semantic Inspector                                 │
├─────────────────────────────────────────────────────────────────┤
│  Label:      Douglas Engelbart                                  │
│  Subject:    tag:lava.local,2026:entity:douglas-engelbart       │
│              [ Autocomplete from Quad Store ▾ ]                 │
│                                                                 │
│  Class:      .Person                                            │
│              [ Select or type custom class ▾ ]                  │
│                                                                 │
│  Predicates:                                                    │
│  + ?invented -> tag:lava.local,2026:concept:computer-mouse     │
│  [ + Add Predicate ]                                            │
├─────────────────────────────────────────────────────────────────┤
│  Live RDF Quad Preview:                                         │
│  <tag:...:douglas-engelbart> <rdf:type> <lava:Person> .         │
│  <tag:...:douglas-engelbart> <lava:invented> <tag:...:mouse> .  │
├─────────────────────────────────────────────────────────────────┤
│  [ Remove Annotation ]                     [ Apply Changes ]    │
└─────────────────────────────────────────────────────────────────┘
```

1. **Entity Label**: Directly edits the text carrier in the Fugue sequence.
2. **Subject IRI**: Supports standard RFC 4151 `tag:` URIs or full HTTP IRIs. Provides instant autocompletion from existing entities indexed in the local SQLite Quad Store.
3. **Class / Type Selector**: Categorizes the entity with standard schema types (`Person`, `Project`, `Concept`, `Organization`).
4. **Predicate Relationships**: Allows attaching outgoing statements (`?p` S$\rightarrow$O) or incoming statements (`!p` O$\rightarrow$S).
5. **Live RDF Quad Preview**: Dynamically computes and displays the exact RDF quads that this span projects into the SQLite Quad Store, giving authors full transparency over their semantic graph structure.

#### 6.3 Empty Carrier Protection & Quad Store Invariants
If an author deletes all text characters within an annotated entity span (e.g. backspacing the text carrier):
- The bounding anchors remain in the CRDT sequence in a zero-length state.
- **Quad Store Invariant**: The projection pipeline guarantees that an empty zero-length entity span emits **zero RDF quads** to the Quad Store. This prevents phantom graph assertions or corrupt search indices from polluting the workspace while allowing the author to type replacement text inside the pill or delete the anchor with a second backspace.

---

### 7. Collaborative Ergonomics & Utilitarian Trade-Off Analysis

Evaluating the rich-text editor design against core practical criteria confirms that it maximizes net collaborative utility:

1. **Elimination of Typing Latency ($O(1)$ Block Invalidation)**:
   - *Alternative Considered*: Global document `AnnotatedString` re-creation on every keystroke.
   - *Utility Trade-Off*: Monolithic re-layout causes unacceptable 50–100ms pauses during typing in long documents. Block segmentation confines re-layout to small paragraph fragments ($<5\text{ms}$), guaranteeing fluid 60fps typing responsiveness regardless of document length.

2. **Network Efficiency & Conflict Elimination (Local IME Buffering)**:
   - *Alternative Considered*: Streaming uncommitted IME composition keystrokes directly to the CRDT sequence.
   - *Utility Trade-Off*: Direct streaming floods peer connections with ephemeral operations and causes high rates of typing collision during concurrent editing. Local buffering confines intermediate composition strictly to the author's device, emitting a single clean batch only upon confirmation.

3. **Protection of Semantic Graph Integrity (`ExpandBehavior.None`)**:
   - *Alternative Considered*: Applying default formatting expansion rules to Linked Data entities.
   - *Utility Trade-Off*: Allowing typing at the trailing edge of an entity to inherit its semantic IRI would unintentionally expand entity boundaries into adjacent prose, corrupting RDF statements and knowledge graph queries. Strict non-expansion preserves graph accuracy without hindering prose authoring.

4. **Multi-Modal Flexibility without Modal Trap**:
   - Providing mouse-driven floating bubbles, instant keyboard shortcuts, Markdown input transforms, and slash commands ensures all user archetypes achieve maximum typing velocity without cognitive friction.
