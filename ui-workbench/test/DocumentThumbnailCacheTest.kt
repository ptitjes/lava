package io.github.ptitjes.lava.ui.workbench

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
        val annotated = assertNotNull(lightBlocks.single().annotated)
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
        assertNull(blocks[0].annotated)
        assertFalse(blocks[0].block.hasWrappers)

        val styledBlock = blocks[1]
        assertNotNull(styledBlock.annotated)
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
}
