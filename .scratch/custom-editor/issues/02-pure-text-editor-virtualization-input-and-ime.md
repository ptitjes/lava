# 02: Stage 1 — Pure Text Editor: Block Virtualization, Custom Input Node, IME, and Core Editing

Type: grilling
Status: open
Blocked by: 01

## Question

How should Stage 1 of the custom editor—a pure text editor backed by `Document<TextCrdt, TextRope, TextEditor>` (`Text`)—be architected across `core` and `app/shared`?

Specifically:
1. **Rope-Driven Block Virtualization & Layout Cache**: How does the pure text editor virtualize lines/blocks in `LazyColumn` directly from `TextRope.blocks` (`BlockRange` keyed by `BlockId`), measure text via `TextMeasurer` (with optional style spans such as syntax highlighting), and cache `TextLayoutResult` per `BlockId` so keystrokes in one block never re-measure unchanged blocks?
2. **Custom Text Input Node & Multiplatform IME Bridge**: How should the custom Compose modifier node (`PlatformTextInputModifierNode`, pointer hit-testing, custom caret and selection drawing) and local `IME Composition Buffer` work across Desktop (JVM), Android, iOS, and Web (`wasmJs`), ensuring uncommitted IME compositions overlay visually on the active block without mutating `Text` until commit?
3. **Keyboard Editing, Navigation, Selection & Clipboard**: How should standard keyboard editing, intra- and cross-block caret navigation (Left/Right/Up/Down with preferred X-coordinate memory, Home/End, word jumps), cross-block pointer drag & `Shift+Arrow` selection, Copy/Cut/Paste, and Undo/Redo (`Text.edit(coalesce = true)`, `undo()`, `redo()`) operate over `TextEditor`?
4. **Action Toolbar, Inline Action Bar & Edit/View Mode**: What actions and UI contracts belong in the pure text editor's top action toolbar (e.g., Undo, Redo, Edit/View mode toggle) and floating inline selection action bar (e.g., Copy, Cut, Paste, Select All), and how does View mode behave for pure text?
