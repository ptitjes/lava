# 03: Preceding-Newline FugueId Block Segmentation and Surgical CRDT Mutations

Type: grilling
Status: open
Blocked by: 01, 02

## Question

How should the Tier 2 B-Tree line/block index project virtualized `EditorBlock` instances keyed by preceding-newline `FugueId`s, and how should block-level editing intents translate into surgical CRDT delta operations?

Specifically:
1. How does the block segmenter group newline-delimited lines from the Tier 2 B-Tree into single-line blocks (`Paragraph`, `Heading`, `ListItem`) and multi-line blocks (`CodeBlock` fences, `Blockquote` runs, `Callout` blocks, and Markdown `Table` rows) while assigning each block a stable identity from the `FugueId` of its leading `\n` delimiter (or a root sentinel ID for the first block)?
2. When a block is split (`Enter`), merged (`Backspace` at block start or `Delete` at block end), or has its structural type changed (via Markdown prefix auto-transform, keyboard shortcut, or Slash Command), what exact sequence of `RichTextCrdt` character/anchor insertions and deletions is emitted so that unaffected blocks keep their `FugueId` keys and cached layouts?
3. How are hidden or stripped Markdown block prefixes (`# `, `- [ ] `, `> [!NOTE]`, `| cell |`) represented in the underlying `RichTextCrdt` sequence versus the visible block text slice presented to the user, and how are character offsets mapped between block-local coordinates and document `Unicode Caret Index`?
