package io.github.ptitjes.lava.ui.workbench

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTypography
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

val DocumentThumbnailCacheTest by testSuite {
    val darkColors = LavaColors.Dark
    val lightColors = LavaColors.Light
    val typography = LavaTypography()

    test("reuses prepared blocks across repeated lookups.") {
        val cache = ThumbnailDocumentCache()
        val text = "# Heading\n\nPlain paragraph\n\nWith <mark data-color=\"yellow\">highlight</mark>"

        val first =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = text,
                docTypeId = DocTypeIds.MARKDOWN,
                colors = darkColors,
                typography = typography,
            )
        val second =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = text,
                docTypeId = DocTypeIds.MARKDOWN,
                colors = darkColors,
                typography = typography,
            )

        assertSame(first, second)
        assertFalse(
            cache.needsWarm(
                docId = "doc-1",
                previewText = text,
                docTypeId = DocTypeIds.MARKDOWN,
                colors = darkColors,
                typography = typography,
            ),
        )
    }

    test("reuses parsed blocks when only theme changes.") {
        val cache = ThumbnailDocumentCache()
        val text = "Hello <mark data-color=\"green\">world</mark>"

        cache.getOrCompute(
            docId = "doc-1",
            previewText = text,
            docTypeId = DocTypeIds.MARKDOWN,
            colors = darkColors,
            typography = typography,
        )
        val darkEntry = assertNotNull(cache.getEntry("doc-1"))

        val lightBlocks =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = text,
                docTypeId = DocTypeIds.MARKDOWN,
                colors = lightColors,
                typography = typography,
            )
        val lightEntry = assertNotNull(cache.getEntry("doc-1"))

        assertSame(darkEntry.parsed, lightEntry.parsed)
        assertNotSame(darkEntry.blocks, lightBlocks)
        assertFalse(lightBlocks.single().isAnnotatedMaterialized)
        val annotated = assertNotNull(lightBlocks.single().getOrBuildAnnotated())
        assertTrue(lightBlocks.single().isAnnotatedMaterialized)
        assertTrue(annotated.spanStyles.any { it.item.background == lightColors.highlightGreen })
    }

    test("invalidates cached entry when text or doc type changes.") {
        val cache = ThumbnailDocumentCache()

        val original =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = "# Title",
                docTypeId = DocTypeIds.MARKDOWN,
                colors = darkColors,
                typography = typography,
            )
        val updatedText =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = "# Updated",
                docTypeId = DocTypeIds.MARKDOWN,
                colors = darkColors,
                typography = typography,
            )
        val updatedType =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = "# Updated",
                docTypeId = DocTypeIds.TEXT,
                colors = darkColors,
                typography = typography,
            )

        assertNotSame(original, updatedText)
        assertEquals("Updated", updatedText.single().block.plainText)
        assertEquals(MdBlockKind.Paragraph, updatedType.single().block.kind)
        assertEquals("# Updated", updatedType.single().block.plainText)
    }

    test("omits AnnotatedString for plain unstyled blocks and sorts highlights last.") {
        val cache = ThumbnailDocumentCache()
        val text = "Plain line\n\n<mark data-color=\"yellow\">**Bold mark**</mark>"

        val blocks =
            cache.getOrCompute(
                docId = "doc-1",
                previewText = text,
                docTypeId = DocTypeIds.MARKDOWN,
                colors = darkColors,
                typography = typography,
            )

        assertEquals(2, blocks.size)
        assertFalse(blocks[0].hasStyledText)
        assertNull(blocks[0].getOrBuildAnnotated())
        assertFalse(blocks[0].block.hasWrappers)

        val styledBlock = blocks[1]
        assertTrue(styledBlock.hasStyledText)
        assertFalse(styledBlock.isAnnotatedMaterialized)
        assertNotNull(styledBlock.getOrBuildAnnotated())
        assertTrue(styledBlock.isAnnotatedMaterialized)
        assertTrue(styledBlock.block.inlineSpans.last().style is MdSpanStyle.Highlight)
    }

    test("precomputes callout, blockquote, and list wrapper metadata.") {
        val text = "> [!NOTE]\n> Callout body\n\n> Quoted line\n\n- Bullet\n1. Ordered\n- [x] Done"

        val blocks = parseThumbnailBlocks(previewText = text, docTypeId = DocTypeIds.MARKDOWN)

        val calloutBlock = blocks.first()
        assertEquals(MdCalloutKind.Note, calloutBlock.openedCallout)
        assertEquals(MdCalloutKind.Note, calloutBlock.activeCallout)
        assertFalse(calloutBlock.isQuoteOnly)
        assertTrue(calloutBlock.hasWrappers)

        val quoteBlock = blocks.first { it.plainText == "Quoted line" }
        assertTrue(quoteBlock.isQuoteOnly)
        assertEquals(listOf(0), quoteBlock.blockquoteDepths)

        val bulletBlock = blocks.first { it.plainText == "Bullet" }
        assertEquals(listOf(ThumbnailGutter.BulletMarker), bulletBlock.gutters)

        val orderedBlock = blocks.first { it.plainText == "Ordered" }
        assertEquals(listOf(ThumbnailGutter.OrderedMarker(1)), orderedBlock.gutters)

        val taskBlock = blocks.first { it.plainText == "Done" }
        assertEquals(listOf(ThumbnailGutter.TaskMarker(isChecked = true)), taskBlock.gutters)
    }

    test("evicts least recently used entries and retains only open doc IDs.") {
        val cache = ThumbnailDocumentCache(maxEntries = 2)

        cache.getOrCompute("doc-1", "One", DocTypeIds.TEXT, darkColors, typography)
        cache.getOrCompute("doc-2", "Two", DocTypeIds.TEXT, darkColors, typography)
        // Touch doc-1 so doc-2 becomes least recently used
        cache.getOrCompute("doc-1", "One", DocTypeIds.TEXT, darkColors, typography)
        cache.getOrCompute("doc-3", "Three", DocTypeIds.TEXT, darkColors, typography)

        assertNotNull(cache.getEntry("doc-1"))
        assertNull(cache.getEntry("doc-2"))
        assertNotNull(cache.getEntry("doc-3"))

        cache.retainOnly(setOf("doc-3"))
        assertNull(cache.getEntry("doc-1"))
        assertNotNull(cache.getEntry("doc-3"))
    }

    test("caches compact and regular style palettes per theme.") {
        val cache = ThumbnailDocumentCache()

        val regularDark1 = cache.getStylePalette(darkColors, typography, compact = false)
        val regularDark2 = cache.getStylePalette(darkColors, typography, compact = false)
        val compactDark = cache.getStylePalette(darkColors, typography, compact = true)
        val regularLight = cache.getStylePalette(lightColors, typography, compact = false)

        assertSame(regularDark1, regularDark2)
        assertNotSame(regularDark1, compactDark)
        assertNotSame(regularDark1, regularLight)
    }

    test("slices oversized documents at a paragraph boundary when parsing thumbnails.") {
        val shortText = "Short markdown document"
        assertSame(shortText, sliceThumbnailPrefix(shortText))

        val hugeDoc = (1..400).joinToString("\n\n") { "Paragraph $it with enough words for slicing." }
        assertTrue(hugeDoc.length > MAX_THUMBNAIL_PARSE_CHARS)
        val sliced = sliceThumbnailPrefix(hugeDoc)
        assertTrue(sliced.length >= MAX_THUMBNAIL_PARSE_CHARS)
        assertTrue(sliced.length <= MAX_THUMBNAIL_PARSE_CHARS + THUMBNAIL_PARAGRAPH_LOOKAHEAD_CHARS)
        assertTrue(sliced.length < hugeDoc.length)
        assertFalse(sliced.endsWith("\n"))
    }

    test("tracks last card sizes and selects next unwarmed bitmap safely.") {
        val cache = ThumbnailDocumentCache(maxEntries = 10, maxBitmapBytes = 800L)
        val density = Density(density = 1f, fontScale = 1f)
        val p1 = cache.getOrComputePrepared("doc-1", "One", DocTypeIds.TEXT, darkColors, typography)
        val p2 = cache.getOrComputePrepared("doc-2", "Two", DocTypeIds.TEXT, darkColors, typography)

        assertNull(cache.bitmapCache.getLastCardSize(compact = false))
        cache.bitmapCache.recordCardSize(compact = false, widthPx = 10, heightPx = 10)
        assertEquals(ThumbnailCardSize(10, 10), cache.bitmapCache.getLastCardSize(compact = false))

        val docIds = linkedSetOf("doc-1", "doc-2")
        val firstKey =
            assertNotNull(
                cache.findNextUnwarmedBitmap(
                    docIds = docIds,
                    cardSize = ThumbnailCardSize(10, 10),
                    density = density,
                    layoutDirection = LayoutDirection.Ltr,
                    compact = false,
                    attempted = emptySet(),
                ),
            )
        assertEquals("doc-1", firstKey.docId)
        assertSame(p1, firstKey.prepared)

        val secondKey =
            assertNotNull(
                cache.findNextUnwarmedBitmap(
                    docIds = docIds,
                    cardSize = ThumbnailCardSize(10, 10),
                    density = density,
                    layoutDirection = LayoutDirection.Ltr,
                    compact = false,
                    attempted = setOf(firstKey),
                ),
            )
        assertEquals("doc-2", secondKey.docId)
        assertSame(p2, secondKey.prepared)

        // Size exceeding maxBitmapBytes returns null instead of looping forever
        assertNull(
            cache.findNextUnwarmedBitmap(
                docIds = docIds,
                cardSize = ThumbnailCardSize(20, 20),
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                compact = false,
                attempted = emptySet(),
            ),
        )

        // Even when cached bitmaps fill maxBitmapBytes, newly opened docs are still eligible for
        // pre-warming (LRU eviction keeps recent/active docs warm instead of starving them).
        cache.bitmapCache.put(firstKey, FakeImageBitmap(10, 10))
        cache.bitmapCache.put(secondKey, FakeImageBitmap(10, 10))
        val p3 =
            cache.getOrComputePrepared("doc-3", "Three", DocTypeIds.TEXT, darkColors, typography)
        assertNotNull(p3)
        val thirdKey =
            assertNotNull(
                cache.findNextUnwarmedBitmap(
                    docIds = linkedSetOf("doc-1", "doc-2", "doc-3"),
                    cardSize = ThumbnailCardSize(10, 10),
                    density = density,
                    layoutDirection = LayoutDirection.Ltr,
                    compact = false,
                    attempted = emptySet(),
                ),
            )
        assertEquals("doc-3", thirdKey.docId)
        assertSame(p3, thirdKey.prepared)
    }

    test("caches rendered bitmaps with byte-budget LRU eviction and invalidation.") {
        // Each 10x10 bitmap costs 400 bytes; cap at 2 bitmaps (800 bytes)
        val cache = ThumbnailDocumentCache(maxEntries = 10, maxBitmapBytes = 800L)
        val p1 = cache.getOrComputePrepared("doc-1", "One", DocTypeIds.TEXT, darkColors, typography)
        val p2 = cache.getOrComputePrepared("doc-2", "Two", DocTypeIds.TEXT, darkColors, typography)
        val p3 =
            cache.getOrComputePrepared("doc-3", "Three", DocTypeIds.TEXT, darkColors, typography)

        val key1 =
            ThumbnailBitmapKey(
                "doc-1",
                ThumbnailBitmapSpec(p1, 10, 10, 1f, 1f, LayoutDirection.Ltr, false),
            )
        val key2 =
            ThumbnailBitmapKey(
                "doc-2",
                ThumbnailBitmapSpec(p2, 10, 10, 1f, 1f, LayoutDirection.Ltr, false),
            )
        val key3 =
            ThumbnailBitmapKey(
                "doc-3",
                ThumbnailBitmapSpec(p3, 10, 10, 1f, 1f, LayoutDirection.Ltr, false),
            )

        val bmp1 = FakeImageBitmap(10, 10)
        val bmp2 = FakeImageBitmap(10, 10)
        val bmp3 = FakeImageBitmap(10, 10)

        cache.bitmapCache.put(key1, bmp1)
        cache.bitmapCache.put(key2, bmp2)
        // Touch key1 so key2 becomes LRU
        assertSame(bmp1, cache.bitmapCache.get(key1))
        cache.bitmapCache.put(key3, bmp3)

        assertNotNull(cache.bitmapCache.get(key1))
        assertNull(cache.bitmapCache.get(key2))
        assertNotNull(cache.bitmapCache.get(key3))
        assertEquals(800L, cache.bitmapCache.bytesUsed)

        // Replacing doc-1 invalidates its cached bitmap
        cache.getOrComputePrepared("doc-1", "One updated", DocTypeIds.TEXT, darkColors, typography)
        assertNull(cache.bitmapCache.get(key1))

        // retainOnly drops bitmaps for closed documents
        cache.retainOnly(emptySet())
        assertEquals(0, cache.bitmapCache.count)
        assertEquals(0L, cache.bitmapCache.bytesUsed)
    }
}

private class FakeImageBitmap(
    override val width: Int,
    override val height: Int,
) : ImageBitmap {
    override val colorSpace: ColorSpace = ColorSpaces.Srgb
    override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
    override val hasAlpha: Boolean = true

    override fun readPixels(
        buffer: IntArray,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        bufferOffset: Int,
        stride: Int,
    ) = Unit

    override fun prepareToDraw() = Unit
}
