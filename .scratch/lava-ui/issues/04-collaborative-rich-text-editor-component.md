# Collaborative Rich-Text Editor Component and Interaction Model

Type: grilling
Status: unclaimed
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
