# 02: Tier 2 Augmented Metric B-Tree Rope and Reactive Span Interval Index

Type: grilling
Status: open
Blocked by: 01

## Question

What is the exact data structure, node summary metrics, and incremental maintenance protocol for the Tier 2 indexed buffer cache in `core` (`io.github.ptitjes.lava.core.editor`)?

Specifically:
1. What branching factor, chunk size, and monoid summary metrics should each B-Tree node maintain (e.g., visible Unicode character length, UTF-16 code units, underlying `UndoableFugue` active entity count, newline `\n` count, and anchor boundary counts) to support $O(\log N)$ text slicing, line lookup, and bidirectional `Unicode Caret Index` $\leftrightarrow$ `Entity Index` translation?
2. How does the Tier 2 B-Tree incrementally ingest local `RichTextEditResult` mutations and remote `Patch<RichTextCrdt<LavaSpanPayload>>` merges without rebuilding the tree or scanning `visibleItems()` in $O(N)$?
3. How is the reactive Span Interval Tree structured and incrementally updated when paired `Start`/`End` anchors are inserted, tombstoned, revived, or shifted by character edits, and how does it expose $O(\log N + K)$ span queries for a given block's `[startUnicode, endUnicode)` range?
