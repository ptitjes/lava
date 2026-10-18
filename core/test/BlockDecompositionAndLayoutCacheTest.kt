package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.BlockDecomposer
import io.github.ptitjes.lava.core.editor.BlockLayoutEntry
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.CalloutFlavor
import io.github.ptitjes.lava.core.editor.EditorBlock
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.IncrementalTextLayoutCache
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.SpanStyleType
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val BlockDecompositionAndLayoutCacheTest by testSuite {

    testSuite("Block Decomposition & Reconstruction") {
        test("decomposes all 7 block types accurately from raw markdown text.") {
            val markdown = """
                # Main Heading
                This is a regular paragraph with some text.
                - Bullet item A
                1. Ordered item 1
                - [ ] Unchecked task
                - [x] Checked task
                ```kotlin
                fun main() = println("Hello")
                ```
                > This is a blockquote.
                > [!WARNING]
                > Danger ahead!
                | Header A | Header B |
                | --- | --- |
                | Val 1 | Val 2 |
            """.trimIndent()

            val blocks = BlockDecomposer.decompose(markdown)

            // Verify count and block types
            assertTrue(blocks.size >= 10, "Expected at least 10 blocks, got ${blocks.size}")

            val heading = blocks[0]
            assertTrue(heading.type is BlockType.Heading && heading.type.level == 1)
            assertEquals("Main Heading", heading.text)

            val paragraph = blocks[1]
            assertTrue(paragraph.type is BlockType.Paragraph)
            assertEquals("This is a regular paragraph with some text.", paragraph.text)

            val bullet = blocks[2]
            assertTrue(bullet.type is BlockType.ListItem && bullet.type.itemType == ListItemType.Bullet)
            assertEquals("Bullet item A", bullet.text)

            val ordered = blocks[3]
            assertTrue(ordered.type is BlockType.ListItem && ordered.type.itemType == ListItemType.Ordered)
            assertEquals("Ordered item 1", ordered.text)

            val uncheckedTask = blocks[4]
            assertTrue(uncheckedTask.type is BlockType.ListItem && uncheckedTask.type.itemType == ListItemType.Task && uncheckedTask.type.checked == false)
            assertEquals("Unchecked task", uncheckedTask.text)

            val checkedTask = blocks[5]
            assertTrue(checkedTask.type is BlockType.ListItem && checkedTask.type.itemType == ListItemType.Task && checkedTask.type.checked == true)
            assertEquals("Checked task", checkedTask.text)

            val codeBlock = blocks[6]
            assertTrue(codeBlock.type is BlockType.CodeBlock && codeBlock.type.language == "kotlin")
            assertEquals("fun main() = println(\"Hello\")", codeBlock.text)

            val blockquote = blocks[7]
            assertTrue(blockquote.type is BlockType.Blockquote)
            assertEquals("This is a blockquote.", blockquote.text)

            val callout = blocks[8]
            assertTrue(callout.type is BlockType.Callout && callout.type.flavor == CalloutFlavor.Warning)
            assertEquals("Danger ahead!", callout.text)

            val table = blocks[9]
            assertTrue(table.type is BlockType.Table)
            val tableType = table.type
            assertEquals(listOf("Header A", "Header B"), tableType.headers)
            assertEquals(listOf(listOf("Val 1", "Val 2")), tableType.rows)
        }

        test("projects global formatting spans onto local block offsets.") {
            val text = "# Title\nHello world!"
            val spans = listOf(
                EditorSpan(
                    spanId = "span-bold",
                    start = 8, // 'Hello' in paragraph (offset 8 in doc)
                    end = 13,
                    style = SpanStyleType.Bold,
                )
            )

            val blocks = BlockDecomposer.decompose(text, spans)
            assertEquals(2, blocks.size)

            val paraBlock = blocks[1]
            assertEquals("Hello world!", paraBlock.text)
            assertEquals(1, paraBlock.spans.size)
            assertEquals(0, paraBlock.spans[0].start)
            assertEquals(5, paraBlock.spans[0].end)
            assertEquals(SpanStyleType.Bold, paraBlock.spans[0].style)
        }
    }

    testSuite("Incremental Text Layout Cache") {
        test("invalidates strictly the affected block on keystrokes preserving O(1) performance.") {
            val cache = IncrementalTextLayoutCache()

            // Simulate 50 blocks
            val blocks = (0 until 50).map { i ->
                EditorBlock(
                    id = "block-$i",
                    type = BlockType.Paragraph,
                    text = "Paragraph content $i",
                    revision = 1L,
                )
            }

            // Populate layout cache for all 50 blocks
            for (block in blocks) {
                cache.put(
                    BlockLayoutEntry(
                        blockId = block.id,
                        revision = block.revision,
                        measuredWidth = 800f,
                        measuredHeight = 24f,
                        lineCount = 1,
                    )
                )
            }

            assertEquals(50, cache.size)

            // Simulate user typing a character in Block 25 only
            val updatedBlocks = blocks.map { b ->
                if (b.id == "block-25") {
                    b.copy(text = "Paragraph content 25 with edit", revision = 2L)
                } else {
                    b
                }
            }

            // Reconcile and invalidate
            val invalidatedIds = cache.reconcileAndInvalidate(blocks, updatedBlocks)

            // Exactly 1 block invalidated
            assertEquals(setOf("block-25"), invalidatedIds)
            assertEquals(1L, cache.invalidationCount)

            // Block 25 cache entry is null (invalidated)
            assertNull(cache.get("block-25", 2L))

            // All other 49 blocks retain valid cache hits in O(1) time
            for (i in 0 until 50) {
                if (i != 25) {
                    val entry = cache.get("block-$i", 1L)
                    assertNotNull(entry)
                    assertEquals("block-$i", entry.blockId)
                }
            }

            assertTrue(cache.hitCount >= 49L)
        }
    }
}
