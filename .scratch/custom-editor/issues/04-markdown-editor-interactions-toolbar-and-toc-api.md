# 04: Stage 2b — Rich Text (Markdown) Editor: Enriched Editing, Action Toolbars, and TOC API

Type: grilling
Status: open
Blocked by: 02, 03

## Question

How should the Rich Text (Markdown) editor handle enriched keyboard interactions, formatting toolbars, and the heading Table of Contents (TOC) API?

Specifically:
1. **Enriched Structural Keyboard Editing**: What are the exact state transition rules on `Enter`, `Shift+Enter`, `Backspace`, `Delete`, `Tab`, and `Shift+Tab` across `MdBlock` types and `parents`/`wrappers` stacks (e.g., splitting a heading at the end into a paragraph, pressing `Enter` on an empty list/quote item to unwrap one level, pressing `Shift+Enter` to insert a continuation block sharing the same `ListItem` `WrapperId`, or rebinding trailing contiguous `WrapperId`s when splitting a multi-block list item)?
2. **Markdown Auto-Transforms & Shortcuts**: How should live Markdown prefix transforms (`# `, `- `, `1. `, `- [ ] `, `> `, `> [!NOTE]`, ```` ```lang ````, `---`) and inline delimiter transforms (`**bold**`, `*italic*`, `~~strike~~`, `` `code` ``, `[text](url)`) execute via `RichTextEditor` while supporting single-`Backspace` reversion to literal syntax?
3. **Enriched Action Toolbar, Inline Bar & Slash Commands**: What controls and state queries (`spansAt`, `spansIn`, `blockAt`) drive the enriched top action toolbar, floating inline selection bar, and `/` slash command palette in Edit mode, and how are links, code blocks, task checkboxes, and tables rendered in View mode?
4. **Table of Contents (TOC) & Reveal Heading API**: What is the exact API exposed by the Markdown document/editor to (a) reactively retrieve the hierarchical TOC (`List<TocEntry>` with `BlockId`, heading level, title text, and `charRange`), (b) resolve any character `index: Int` or `Position` to its active TOC heading entry, and (c) programmatically reveal and scroll to a heading (`revealHeading(blockId)`)?
