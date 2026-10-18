package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.BlockCoordinate
import io.github.ptitjes.lava.core.editor.BlockDecomposer
import io.github.ptitjes.lava.core.editor.DualCoordinateTranslator
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.SpanStyleType
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val DualCoordinateTranslationAndPeritextTest by testSuite {

    testSuite("Dual-Coordinate Translation") {
        test("maps bidirectionally between visible Unicode indices and CRDT Entity indices.") {
            val text = "Hello beautiful world"
            // Span "beautiful" from offset 6 to 15 (length 9)
            val spans = listOf(
                EditorSpan(
                    spanId = "span-1",
                    start = 6,
                    end = 15,
                    style = SpanStyleType.Bold,
                    expand = ExpandBehavior.Both,
                )
            )

            val blocks = BlockDecomposer.decompose(text, spans)
            val translator = DualCoordinateTranslator(blocks, spans)

            // Before span (index 0..5): entity index == unicode index (no anchors before it)
            assertEquals(0, translator.unicodeToEntityIndex(0))
            assertEquals(5, translator.unicodeToEntityIndex(5))

            // Inside span (index 8): offset 8 has 1 start anchor preceding it -> entity index = 9
            assertEquals(9, translator.unicodeToEntityIndex(8))

            // After span (index 18): has 1 start anchor and 1 end anchor preceding it -> entity index = 20
            assertEquals(20, translator.unicodeToEntityIndex(18))

            // Inverse: entity to unicode
            assertEquals(0, translator.entityToUnicodeIndex(0))
            assertEquals(5, translator.entityToUnicodeIndex(5))
            assertEquals(8, translator.entityToUnicodeIndex(9))
            assertEquals(18, translator.entityToUnicodeIndex(20))
        }

        test("maps between document Unicode offsets and block coordinates.") {
            val text = "# Heading\nFirst line\nSecond line"
            val blocks = BlockDecomposer.decompose(text)
            val translator = DualCoordinateTranslator(blocks)

            // Offset 0 in doc -> Heading at offset 0
            val coord0 = translator.unicodeToBlockCoordinate(0)
            assertEquals(blocks[0].id, coord0.blockId)
            assertEquals(0, coord0.offsetInBlock)

            // Offset 10 in doc -> "First line" at offset 0 (since "# Heading\n" is 10 chars)
            val coord10 = translator.unicodeToBlockCoordinate(10)
            assertEquals(blocks[1].id, coord10.blockId)
            assertEquals(0, coord10.offsetInBlock)

            // Offset 15 in doc -> "First line" at offset 5 ("First")
            val coord15 = translator.unicodeToBlockCoordinate(15)
            assertEquals(blocks[1].id, coord15.blockId)
            assertEquals(5, coord15.offsetInBlock)

            // Round-trip back to doc offset
            assertEquals(15, translator.blockCoordinateToUnicode(BlockCoordinate(blocks[1].id, 5)))
        }
    }

    testSuite("Peritext Boundary Expansion Rules") {
        test("formatting styles inherit across contiguous typing boundaries.") {
            val text = "Hello Bold world"
            val boldSpan = EditorSpan(
                spanId = "span-bold",
                start = 6,
                end = 10,
                style = SpanStyleType.Bold,
                expand = ExpandBehavior.Both,
            )

            val blocks = BlockDecomposer.decompose(text, listOf(boldSpan))
            val translator = DualCoordinateTranslator(blocks, listOf(boldSpan))

            // Typing inside span (offset 8) -> inherits Bold
            val insertionInside = translator.resolveInsertion(8)
            assertEquals(listOf(SpanStyleType.Bold), insertionInside.inheritedStyles)
            assertTrue(translator.shouldExpandSpanAt(boldSpan, 8))

            // Typing at trailing boundary (offset 10) with ExpandBehavior.Both -> inherits Bold
            val insertionTrailing = translator.resolveInsertion(10)
            assertEquals(listOf(SpanStyleType.Bold), insertionTrailing.inheritedStyles)
            assertTrue(translator.shouldExpandSpanAt(boldSpan, 10))

            // Typing at leading boundary (offset 6) with ExpandBehavior.Both -> inherits Bold
            val insertionLeading = translator.resolveInsertion(6)
            assertEquals(listOf(SpanStyleType.Bold), insertionLeading.inheritedStyles)
            assertTrue(translator.shouldExpandSpanAt(boldSpan, 6))
        }

        test("semantic annotations strictly prevent style expansion outside anchor boundaries.") {
            val text = "Prefix Entity Suffix"
            // Semantic Subject annotation for "Entity" (offset 7..13)
            val semanticSpan = EditorSpan(
                spanId = "span-semantic",
                start = 7,
                end = 13,
                style = SpanStyleType.Subject("https://schema.org/Person"),
                expand = ExpandBehavior.None,
            )

            val blocks = BlockDecomposer.decompose(text, listOf(semanticSpan))
            val translator = DualCoordinateTranslator(blocks, listOf(semanticSpan))

            // Typing inside semantic span (offset 10) -> inherits style
            val inside = translator.resolveInsertion(10)
            assertEquals(listOf(SpanStyleType.Subject("https://schema.org/Person")), inside.inheritedStyles)
            assertTrue(translator.shouldExpandSpanAt(semanticSpan, 10))

            // Typing at trailing boundary (offset 13) with ExpandBehavior.None:
            // MUST NOT inherit style, and must flag nonExpandingSpansAtBoundary
            val trailing = translator.resolveInsertion(13)
            assertTrue(trailing.inheritedStyles.isEmpty(), "Semantic annotation must not leak into trailing typing")
            assertEquals(listOf(semanticSpan), trailing.nonExpandingSpansAtBoundary)
            assertFalse(translator.shouldExpandSpanAt(semanticSpan, 13))

            // Typing at leading boundary (offset 7) with ExpandBehavior.None:
            // MUST NOT inherit style
            val leading = translator.resolveInsertion(7)
            assertTrue(leading.inheritedStyles.isEmpty(), "Semantic annotation must not leak into leading typing")
            assertEquals(listOf(semanticSpan), leading.nonExpandingSpansAtBoundary)
            assertFalse(translator.shouldExpandSpanAt(semanticSpan, 7))

            // Entity index at trailing boundary must place insertion outside the EndAnchor
            val trailingEntity = translator.unicodeToEntityIndex(13)
            // Offset 13 + 1 start anchor + 1 end anchor = 15
            assertEquals(15, trailingEntity)
        }
    }
}
