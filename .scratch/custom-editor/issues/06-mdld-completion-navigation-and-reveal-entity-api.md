# 06: Stage 3b — MD-LD Text Editor: Entity Completion, Semantic Link Navigation, and Reveal Entity API

Type: grilling
Status: open
Blocked by: 04, 05

## Question

How should the MD-LD text editor support interactive entity/ontology completion, semantic link navigation across Edit and View modes, and the API to reveal linked entities?

Specifically:
1. **Enriched Editing & Entity/Predicate Completion**: How are semantic annotations authored and edited in the MD-LD editor (e.g., inline `{...}` / `@` triggers, slash commands, or toolbar actions), and how does the completion provider query local entities/predicates/classes from `QuadStoreProjection` as well as external known entities/vocabularies?
2. **Interactive Quad Inspector & Live Mutation**: How does clicking or invoking the inspector on a `Semantic Pill` or block LD badge open the anchored `QuadInspectorPopover`, preview emitted RDF quads in real time, and apply updates via `RichTextEditor.updateSpan` / `updateBlock`?
3. **Semantic Link Navigation (`Ctrl+Click` in Edit Mode, Click in View Mode)**: How should pointer hit-testing and modifier key handling implement `Ctrl+Click` (or `Cmd+Click` on macOS) navigation on semantic pills and Markdown links in Edit mode versus single-click navigation in View mode, and how are internal workspace entities vs external URLs routed?
4. **API to Reveal a Linked Entity**: What is the exact API contract on the MD-LD editor/session to reveal a linked entity (`revealEntity(iri)` / fragment resolution to the defining `BlockId` or `SpanId`, scrolling the virtualized `LazyColumn` to bring the entity into view, and triggering the focus highlight pulse)?
