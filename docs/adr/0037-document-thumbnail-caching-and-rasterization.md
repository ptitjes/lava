# 0037: Document Thumbnail Caching and Offscreen Rasterization

- **Status:** Accepted
- **Date:** 2026-12-25

## Context

In the compact workbench shell, opening `OpenedDocumentsOverviewSheet` renders a 2-column grid of open document cards (plus compact 2×2 group mini-tiles). Rendering full Markdown/MD-LD previews as live Compose `BasicText`/layout trees caused heavy first-open and repeated-open jank because every sheet open re-parsed document text, rebuilt `AnnotatedString`s for off-screen blocks, and laid out/measured dozens of composables per card.

A follow-up code review of the initial bitmap-rasterization optimization surfaced tradeoffs around truncation vs. complete document parsing, cold-open bitmap pre-warming safety across KMP targets, scaled micro-typography tokens, non-snapshot animation state, and test verification.

## Decision

1. **Offscreen `ImageBitmap` Rasterization with Multi-Tier Caching:**
   - Render Markdown, MD-LD, and plain-text thumbnail blocks into cached `ImageBitmap`s via `renderThumbnailBitmap` (`TextMeasurer` + `CanvasDrawScope`), stopping immediately once `y >= heightPx`.
   - Maintain a two-level cache inside `ThumbnailDocumentCache` (owned by `CompactWorkbenchShell` above the sheet):
     - Bounded LRU prepared document cache (`DEFAULT_THUMBNAIL_CACHE_MAX_ENTRIES = 64`).
     - Byte-budgeted LRU bitmap cache (`DEFAULT_THUMBNAIL_BITMAP_CACHE_MAX_BYTES = 16 MiB`), keyed by `ThumbnailBitmapKey(docId, ThumbnailBitmapSpec)` with reference-identity (`===`) invalidation on `PreparedThumbnailDocument`.
   - Keep a per-card `LocalThumbnailBitmapRef` fast path reusing `ThumbnailBitmapSpec` to avoid cache lookups and allocations during sheet animations.

2. **Bounded Prefix Slicing with Named Constants:**
   - Slice oversized documents before parsing at `MAX_THUMBNAIL_PARSE_CHARS = 8_000`, preferring a paragraph boundary (`\n\n`) within `THUMBNAIL_PARAGRAPH_LOOKAHEAD_CHARS = 500`, otherwise the next newline.
   - This intentionally trades trailing completeness (beyond what a thumbnail card can display) for bounded parse latency and memory on multi-megabyte documents, superseding the unbounded full-text parse established in commit `ebc14378`.

3. **Lazy `AnnotatedString` Materialization:**
   - `PreparedThumbnailBlock` stores parsed block metadata plus theme references and constructs its `AnnotatedString` lazily via `getOrBuildAnnotated()` only when `renderThumbnailBitmap` actually measures a visible block above `heightPx`.
   - Plain unstyled blocks and code blocks never allocate `AnnotatedString`s.

4. **Shared `LocalThumbnailTextMeasurer` and Cooperative Idle-Frame Pre-Warming:**
   - `CompactWorkbenchShell` owns a shared `TextMeasurer` (`DEFAULT_THUMBNAIL_TEXT_MEASURER_CACHE_SIZE = 32`) and provides both `LocalThumbnailCache` and `LocalThumbnailTextMeasurer` to `OpenedDocumentsOverviewSheet`.
   - Background parsing runs on an injectable `CoroutineDispatcher` (default `Dispatchers.Default`), immediately for uncached/theme-only updates and debounced by `250 ms` for active edits.
   - While the sheet is closed, a cooperative `LaunchedEffect` uses `withFrameNanos` to pre-warm at most one uncached `ImageBitmap` per idle frame on the main thread using the last recorded regular/compact card pixel sizes. Main-thread cooperative pre-warming guarantees thread-safety for `TextMeasurer` and `CanvasDrawScope` across Android, Desktop JVM, and WasmJs.

5. **Intentional Scaled Micro-Typography Exception:**
   - `ThumbnailStylePalette` applies compact (`0.42x`) and regular (`0.58x`) `fontSize`/`lineHeight` overrides on top of `typography.labelSmall` and `typography.codeMono` rather than introducing general-purpose micro UI typography tokens. All corner radii (`codeCornerRadius`, `calloutCornerRadius`, `taskCornerRadius`) flow from palette tokens with no raw `dp` literals in the renderer.

6. **Non-Snapshot Drag/Layout State in `OpenedDocumentsOverviewSheet`:**
   - Retain plain `HashMap`s for `cardBounds`/`cardSizes`, `LayoutCoordinatesRef`, and hoisted shapes (`CardShape`, `PinButtonShape`, `RemoveButtonShape`) to prevent snapshot invalidations and extra recompositions during sheet slide-up animations.

7. **Decomposition:**
   - Split thumbnail code into focused sibling files in `ui-workbench/src/`: `DocumentThumbnailModels.kt`, `DocumentThumbnailParser.kt`, `DocumentThumbnailCache.kt`, and `DocumentThumbnailRenderer.kt`.

## Consequences

- Consecutive sheet open/close cycles hit cached `ImageBitmap`s directly with zero re-parsing or re-layout; edits and theme changes pre-warm cooperatively across idle frames once card dimensions are known.
- Blocks beyond `MAX_THUMBNAIL_PARSE_CHARS` (+ paragraph lookahead) are excluded from thumbnail parsing and cannot be inspected via cached thumbnail blocks.
- The very first open in a session still rasterizes visible cards on first draw until real card pixel dimensions are recorded into `ThumbnailDocumentCache`.
- Because thumbnails draw to a canvas `ImageBitmap` without per-block semantics nodes, UI tests verify card dimensions from real layout bounds, assert rendered layout/highlight/wrap output at those dimensions, and explicitly verify bitmap reuse across consecutive open/close cycles.
