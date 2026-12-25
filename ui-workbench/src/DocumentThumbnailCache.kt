package io.github.ptitjes.lava.ui.workbench

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTypography

private class CachedThumbnailBitmap(
    val bitmap: ImageBitmap,
    val sizeBytes: Long,
)

/**
 * Byte-budgeted LRU store of rasterized thumbnail bitmaps plus the last measured card sizes used
 * for cooperative idle-frame pre-warming.
 */
internal class ThumbnailBitmapCache(
    private val maxBitmapBytes: Long = DEFAULT_THUMBNAIL_BITMAP_CACHE_MAX_BYTES.toLong(),
) {
    private val bitmaps = LinkedHashMap<ThumbnailBitmapKey, CachedThumbnailBitmap>()
    private var bitmapBytesUsed: Long = 0L
    private var lastRegularCardSize: ThumbnailCardSize? = null
    private var lastCompactCardSize: ThumbnailCardSize? = null

    val count: Int
        get() = bitmaps.size

    val bytesUsed: Long
        get() = bitmapBytesUsed

    fun recordCardSize(compact: Boolean, widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val size = ThumbnailCardSize(widthPx = widthPx, heightPx = heightPx)
        if (compact) {
            if (lastCompactCardSize != size) lastCompactCardSize = size
        } else {
            if (lastRegularCardSize != size) lastRegularCardSize = size
        }
    }

    fun getLastCardSize(compact: Boolean): ThumbnailCardSize? =
        if (compact) lastCompactCardSize else lastRegularCardSize

    fun get(key: ThumbnailBitmapKey): ImageBitmap? {
        val existing = bitmaps.remove(key) ?: return null
        bitmaps[key] = existing
        return existing.bitmap
    }

    fun put(key: ThumbnailBitmapKey, bitmap: ImageBitmap) {
        val sizeBytes = bitmap.width.toLong() * bitmap.height.toLong() * 4L
        if (sizeBytes <= 0L || sizeBytes > maxBitmapBytes) return
        bitmaps.remove(key)?.let { removed -> bitmapBytesUsed -= removed.sizeBytes }
        bitmaps[key] = CachedThumbnailBitmap(bitmap = bitmap, sizeBytes = sizeBytes)
        bitmapBytesUsed += sizeBytes
        evictIfNeeded()
    }

    /**
     * Returns the next prepared document lacking a cached bitmap for [cardSize] and [compact],
     * skipping keys in [attempted] and returning `null` if a single bitmap exceeds
     * [maxBitmapBytes].
     */
    fun findNextUnwarmed(
        entries: Map<String, PreparedThumbnailDocument>,
        docIds: Set<String>,
        cardSize: ThumbnailCardSize,
        density: Density,
        layoutDirection: LayoutDirection,
        compact: Boolean,
        attempted: Set<ThumbnailBitmapKey>,
    ): ThumbnailBitmapKey? {
        if (!cardSize.isValid || cardSize.byteSize > maxBitmapBytes) return null
        for (docId in docIds) {
            val prepared = entries[docId] ?: continue
            if (prepared.blocks.isEmpty()) continue
            val key =
                ThumbnailBitmapKey(
                    docId = docId,
                    spec =
                        ThumbnailBitmapSpec(
                            prepared = prepared,
                            widthPx = cardSize.widthPx,
                            heightPx = cardSize.heightPx,
                            density = density.density,
                            fontScale = density.fontScale,
                            layoutDirection = layoutDirection,
                            compact = compact,
                        ),
                )
            if (key !in attempted && !bitmaps.containsKey(key)) {
                return key
            }
        }
        return null
    }

    fun removeForDoc(docId: String) {
        if (bitmaps.isEmpty()) return
        val iterator = bitmaps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.docId == docId) {
                bitmapBytesUsed -= entry.value.sizeBytes
                iterator.remove()
            }
        }
    }

    fun retainOnly(docIds: Set<String>) {
        if (bitmaps.isEmpty()) return
        val iterator = bitmaps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.docId !in docIds) {
                bitmapBytesUsed -= entry.value.sizeBytes
                iterator.remove()
            }
        }
    }

    private fun evictIfNeeded() {
        while (bitmapBytesUsed > maxBitmapBytes && bitmaps.isNotEmpty()) {
            val iterator = bitmaps.entries.iterator()
            if (!iterator.hasNext()) break
            val oldest = iterator.next()
            bitmapBytesUsed -= oldest.value.sizeBytes
            iterator.remove()
        }
    }
}

/**
 * Main-thread bounded LRU cache of parsed/prepared thumbnail documents and rasterized bitmaps.
 *
 * Lives above [OpenedDocumentsOverviewSheet] (in `CompactWorkbenchShell`) so repeated sheet
 * open/close cycles, group expansions, scrolling, and drag overlays reuse prepared blocks, lazy
 * `AnnotatedString`s, and `ImageBitmap`s without reparsing or re-rasterizing Markdown/MD-LD docs.
 */
internal class ThumbnailDocumentCache(
    private val maxEntries: Int = DEFAULT_THUMBNAIL_CACHE_MAX_ENTRIES,
    maxBitmapBytes: Long = DEFAULT_THUMBNAIL_BITMAP_CACHE_MAX_BYTES.toLong(),
) {
    private val entries = LinkedHashMap<String, PreparedThumbnailDocument>()
    val bitmapCache: ThumbnailBitmapCache = ThumbnailBitmapCache(maxBitmapBytes = maxBitmapBytes)
    private var paletteColors: LavaColors? = null
    private var paletteTypography: LavaTypography? = null
    private var compactPalette: ThumbnailStylePalette? = null
    private var regularPalette: ThumbnailStylePalette? = null

    fun getEntry(docId: String): PreparedThumbnailDocument? = entries[docId]

    fun hasParsedDocument(docId: String): Boolean = entries.containsKey(docId)

    fun needsWarm(
        docId: String,
        previewText: String,
        docTypeId: String?,
        colors: LavaColors,
        typography: LavaTypography,
    ): Boolean {
        val existing = entries[docId] ?: return true
        return !existing.parsed.matches(previewText = previewText, docTypeId = docTypeId) ||
            existing.colors != colors ||
            existing.typography != typography
    }

    fun getOrCompute(
        docId: String?,
        previewText: String,
        docTypeId: String?,
        colors: LavaColors,
        typography: LavaTypography,
    ): List<PreparedThumbnailBlock> =
        getOrComputePrepared(
                docId = docId,
                previewText = previewText,
                docTypeId = docTypeId,
                colors = colors,
                typography = typography,
            )
            .blocks

    fun getOrComputePrepared(
        docId: String?,
        previewText: String,
        docTypeId: String?,
        colors: LavaColors,
        typography: LavaTypography,
    ): PreparedThumbnailDocument {
        if (docId == null) {
            return prepareThumbnailDocument(
                previewText = previewText,
                docTypeId = docTypeId,
                colors = colors,
                typography = typography,
            )
        }

        val existing = entries[docId]
        if (
            existing != null &&
                existing.parsed.matches(previewText = previewText, docTypeId = docTypeId) &&
                existing.colors == colors &&
                existing.typography == typography
        ) {
            touch(docId, existing)
            return existing
        }

        val reusableParsed =
            existing?.parsed?.takeIf {
                it.matches(previewText = previewText, docTypeId = docTypeId)
            }
        val prepared =
            prepareThumbnailDocument(
                previewText = previewText,
                docTypeId = docTypeId,
                colors = colors,
                typography = typography,
                existingParsed = reusableParsed,
            )
        putPrepared(docId, prepared)
        return prepared
    }

    fun findNextUnwarmedBitmap(
        docIds: Set<String>,
        cardSize: ThumbnailCardSize,
        density: Density,
        layoutDirection: LayoutDirection,
        compact: Boolean,
        attempted: Set<ThumbnailBitmapKey>,
    ): ThumbnailBitmapKey? =
        bitmapCache.findNextUnwarmed(
            entries = entries,
            docIds = docIds,
            cardSize = cardSize,
            density = density,
            layoutDirection = layoutDirection,
            compact = compact,
            attempted = attempted,
        )

    fun putPrepared(docId: String, prepared: PreparedThumbnailDocument) {
        val previous = entries.remove(docId)
        if (previous != null && previous !== prepared) {
            bitmapCache.removeForDoc(docId)
        }
        entries[docId] = prepared
        while (entries.size > maxEntries) {
            val oldestKey = entries.keys.firstOrNull() ?: break
            entries.remove(oldestKey)
            bitmapCache.removeForDoc(oldestKey)
        }
    }

    fun retainOnly(docIds: Set<String>) {
        if (entries.isNotEmpty()) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().key !in docIds) {
                    iterator.remove()
                }
            }
        }
        bitmapCache.retainOnly(docIds)
    }

    fun getStylePalette(
        colors: LavaColors,
        typography: LavaTypography,
        compact: Boolean,
    ): ThumbnailStylePalette {
        if (paletteColors != colors || paletteTypography != typography) {
            paletteColors = colors
            paletteTypography = typography
            compactPalette = null
            regularPalette = null
        }
        return if (compact) {
            compactPalette
                ?: ThumbnailStylePalette.create(
                        colors = colors,
                        typography = typography,
                        compact = true,
                    )
                    .also { compactPalette = it }
        } else {
            regularPalette
                ?: ThumbnailStylePalette.create(
                        colors = colors,
                        typography = typography,
                        compact = false,
                    )
                    .also { regularPalette = it }
        }
    }

    private fun touch(docId: String, entry: PreparedThumbnailDocument) {
        entries.remove(docId)
        entries[docId] = entry
    }
}
