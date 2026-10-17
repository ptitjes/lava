# Collaborative Rich-Text Editor Component and Interaction Model

Lava establishes a virtualized block-segmented Compose Multiplatform rich-text editor backed by `kuilt-ext-rich-text` (`Fugue<RichTextItem<T>>`), featuring dual Unicode/Entity caret coordinate translation with Peritext boundary expansion rules, local-only IME composition buffering, multi-modal authoring controls (floating format bubble, zero-latency shortcuts, inline Markdown transforms, and slash commands), and seamless Linked Data (MD-LD) semantic pill annotations with interactive quad inspection.

## Status

Accepted

## Context

Lava combines sequence-level CRDT editing (`Fugue`) with paired zero-length `Anchor` tokens and Linked Data semantic graph projections. Building a collaborative rich-text editor in Compose Multiplatform introduces critical architectural and ergonomic challenges:
1. **Rendering Performance & Layout Thrashing**: Naively transforming the entire document CRDT into a monolithic `AnnotatedString` on every keystroke forces full-document re-measurement, re-shaping, and re-layout, causing severe UI jank in documents exceeding thousands of words.
2. **Dual-Index Caret Positioning**: The user interacts with visible characters (Unicode Caret Index), while the CRDT tracks both characters and zero-length formatting and semantic control tokens (Entity Index). Ambiguity at formatting boundaries risks typing inside non-expanding semantic spans or failing to inherit desired text styles.
3. **IME & Internationalization Fragility**: Direct streaming of uncommitted CJK or dead-key composition states into the CRDT floods the network with ephemeral mutations and causes catastrophic interleaving during concurrent remote edits.
4. **Interaction Ergonomics**: Users require seamless transitions between mouse-driven selection bubbles, keyboard shortcuts, Markdown typing velocity, and slash command extensibility without modal confusion.
5. **Linked Data Visibility**: MD-LD annotations (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`) must be effortlessly authorable, inspectable, and editable without exposing raw bracket syntax or polluting the Quad Store with empty phantom assertions.

## Decisions

1. **Virtualized Block-Segmented Compose Layout Pipeline**:
   - **Structural Block Decomposition**: The document sequence is segmented into discrete block composables (Paragraph, Heading, ListItem, CodeBlock, Blockquote, Callout, Table) rendered within a virtualized `LazyColumn`.
   - **Incremental Block Invalidation**: Each block composable maintains an independent `TextLayoutResult` cache. Keystrokes or remote updates invalidate only the affected block, ensuring constant-time layout measurements ($O(1)$) and consistent 60fps responsiveness regardless of total document length.
   - **Span Projection**: A linear projection pipeline transforms local block Fugue sequences into Compose `SpanStyle` ranges by matching open and closed anchor pairs while skipping tombstoned anchors.

2. **Dual-Coordinate System & Peritext Boundary Caret Mapping**:
   - **Bidirectional Index Translation**: The editor maintains synchronous translation between the user-visible Unicode Caret Index ($U$) and the underlying CRDT Entity Index ($E$) via `unicodeToEntity(u, bias)` and `entityToUnicode(e)`.
   - **Boundary Expansion Enforcement**: Formatting spans (`bold`, `italic`) expand according to `ExpandBehavior.Both` or `After`, inheriting styles for contiguous typing. Linked Data semantic spans (`{=IRI}`, `{.Class}`) enforce strict `ExpandBehavior.None`, forcing caret insertions at trailing boundaries outside the `AnchorEnd` to prevent graph statement pollution.
   - **Remote Caret Rendering**: Remote peer carets and selection highlights broadcast stable `EntityId` positions over the ephemeral `PresenceChannel` and project to local Unicode coordinates, eliminating caret drift during concurrent typing.

3. **Local-Only Ephemeral IME Composition Buffering**:
   - **Isolated Composition State**: Active IME composition states (`SetComposingText`, dead keys) are held strictly in a transient local Compose UI buffer with visual composition underlines.
   - **Zero Intermediate CRDT Flooding**: Uncommitted keystrokes emit zero CRDT operations. Upon candidate confirmation (`CommitText`), the finalized string is dispatched atomically to the CRDT sequence as a single insertion batch.
   - **Concurrent Conflict Isolation**: Incoming remote edits outside the composing range merge smoothly without interrupting the IME session.

4. **Multi-Modal Direct Formatting & Navigation Ergonomics**:
   - **Floating Selection Bubble**: Appears 150ms after non-empty text selection, floating 8dp above the selection center, providing one-click toggles for styles, links, and semantic annotations.
   - **Zero-Latency Keyboard Shortcuts**: Full parity for standard accelerator keys (`Cmd+B`, `Cmd+I`, `Cmd+K`, `Cmd+Shift+X`, `Cmd+Option+1..6`).
   - **Markdown Inline Auto-Transforms**: Empty-line prefixes (`# `, `- `, `1. `, `> `, ```` ``` ````) and delimiter pairs (`**bold**`, `` `code` ``) convert instantly to styled blocks or spans. Pressing `Backspace` immediately after an auto-transform reverts to literal syntax.
   - **Interactive Slash Command Palette (`/`)**: Typing `/` at block start or word boundary opens a fuzzy-searchable block insertion and conversion popup.

5. **Linked Data (MD-LD) Annotation UX & Quad Inspection**:
   - **Semantic Pill Rendering**: Semantic spans render as subtle, non-intrusive colored pills (Purple for Subject `{=IRI}`, Blue for Predicate `{+IRI ?pred}`, Green for Class `{.Class}`) with dotted underlines.
   - **Interactive Semantic Inspector**: Clicking an annotated pill opens an anchored popover allowing users to modify IRIs, select ontology predicates from local Quad Store suggestions, and inspect a real-time preview of emitted RDF quads.
   - **Empty Carrier Tombstoning**: Deleting all text inside an annotated entity tombstones the carrier, emitting zero RDF quads to avoid phantom graph assertions.
