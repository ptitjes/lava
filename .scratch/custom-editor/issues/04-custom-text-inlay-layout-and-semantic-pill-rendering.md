# 04: Custom TextMeasurer Layout Engine and Zero-Offset Semantic Pill Inlays

Type: grilling
Status: open
Blocked by: 02

## Question

How should the custom Compose text and inlay layout component in `app/shared` measure, cache, and paint rich text blocks and inline `Semantic Pill` inlays without `\uFFFC` character offset distortion?

Specifically:
1. How should the custom block text composable invoke `TextMeasurer` and `MultiParagraph` layout to render styled prose alongside inline `Semantic Pill` decorations (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`), handling horizontal pill padding, capsule borders, entity type icons, and line-wrapping without inserting synthetic replacement characters into the text buffer?
2. How does `IncrementalTextLayoutCache` key and store per-block (and per-table-cell) `TextLayoutResult` plus computed inlay geometry so that keystrokes in Block $K$ perform $O(1)$ layout reuse for all other visible blocks in `LazyColumn` at 120 FPS?
3. How are pointer hit-testing (mapping `(x, y)` pixel coordinates to block-local `Unicode Caret Index` or `Semantic Pill` click/hover targets) and custom caret/selection highlight path drawing implemented over the custom text and inlay layout?
