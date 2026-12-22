package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.NoBlock
import io.github.ptitjes.lava.core.text.base.Position
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanAnchorType
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.base.SpanRange
import io.github.ptitjes.lava.core.text.internals.BTreeRichTextRope
import io.github.ptitjes.lava.core.text.internals.RichTextEntity
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private data class TestBlockAttr(
    val kind: String,
    val level: Int = 0,
)

private data class TestSpanAttr(
    val style: String,
)

private fun <B, S> BTreeRichTextRope<B, S>.checkInvariants() {
    tree.checkInvariants()
}

/**
 * Reference oracle that computes expected text, lines, blocks, and spans by scanning the raw
 * entity sequence in $O(N)$.
 */
private class ReferenceRichTextModel<B, S>(
    val entities: List<RichTextEntity>,
    val defaultBlockAttributes: B,
    val blockAttributes: Map<BlockId, B>,
    val spanAttributes: Map<SpanId, S>,
) {
    fun text(): String {
        val sb = StringBuilder()
        for (e in entities) {
            if (!e.deleted) {
                when (e.item) {
                    is RichTextItem.Text -> sb.append(e.item.char)
                    is RichTextItem.BlockBreak -> sb.append('\n')
                    is RichTextItem.SpanAnchor -> Unit
                }
            }
        }
        return sb.toString()
    }

    fun lineRanges(): List<IntRange> {
        val full = text()
        val ranges = ArrayList<IntRange>()
        var start = 0
        for (i in full.indices) {
            if (full[i] == '\n') {
                ranges.add(start..<i)
                start = i + 1
            }
        }
        ranges.add(start..<full.length)
        return ranges
    }

    fun blocks(): List<BlockRange<B>> {
        val result = ArrayList<BlockRange<B>>()
        var currentId = BlockId.HEAD
        var currentBlockIdx = 0
        var currentStartChar = 0
        var currentStartLine = 0
        var charOffset = 0
        var lineOffset = 0

        for (e in entities) {
            if (e.deleted) continue
            when (val item = e.item) {
                is RichTextItem.Text -> {
                    charOffset++
                    if (item.char == '\n') {
                        lineOffset++
                    }
                }
                is RichTextItem.BlockBreak -> {
                    charOffset++
                    lineOffset++
                    val endExclusiveChar = charOffset - 1
                    val endInclusiveLine = lineOffset - 1
                    result.add(
                        BlockRange<B>(
                            id = currentId,
                            blockIndex = currentBlockIdx,
                            charRange = currentStartChar..<endExclusiveChar,
                            lineRange = currentStartLine..endInclusiveLine,
                            attributes = blockAttributes[currentId] ?: defaultBlockAttributes,
                        ),
                    )
                    currentId = BlockId(e.id)
                    currentBlockIdx++
                    currentStartChar = charOffset
                    currentStartLine = lineOffset
                }
                is RichTextItem.SpanAnchor -> Unit
            }
        }
        result.add(
            BlockRange<B>(
                id = currentId,
                blockIndex = currentBlockIdx,
                charRange = currentStartChar..<charOffset,
                lineRange = currentStartLine..lineOffset,
                attributes = blockAttributes[currentId] ?: defaultBlockAttributes,
            ),
        )
        return result
    }

    fun spans(): List<SpanRange<S>> {
        data class AnchorInfo(val entityIdx: Int, val charOffset: Int, val id: FugueId, val expand: ExpandBehavior)

        val starts = LinkedHashMap<SpanId, AnchorInfo>()
        val ends = LinkedHashMap<SpanId, AnchorInfo>()
        var charOffset = 0

        for ((idx, e) in entities.withIndex()) {
            if (e.deleted) continue
            when (val item = e.item) {
                is RichTextItem.Text, is RichTextItem.BlockBreak -> charOffset++
                is RichTextItem.SpanAnchor -> {
                    val info = AnchorInfo(idx, charOffset, e.id, item.expand)
                    when (item.type) {
                        SpanAnchorType.Start -> starts[item.spanId] = info
                        SpanAnchorType.End -> ends[item.spanId] = info
                    }
                }
            }
        }

        val resolved = ArrayList<Pair<Int, SpanRange<S>>>()
        for ((spanId, startInfo) in starts) {
            val endInfo = ends[spanId] ?: continue
            if (startInfo.entityIdx > endInfo.entityIdx) continue
            val payload = spanAttributes[spanId] ?: continue
            if (startInfo.charOffset <= endInfo.charOffset) {
                resolved.add(
                    startInfo.entityIdx to SpanRange(
                        spanId = spanId,
                        start = startInfo.charOffset,
                        end = endInfo.charOffset,
                        payload = payload,
                        expand = startInfo.expand,
                    ),
                )
            }
        }
        resolved.sortBy { it.first }
        return resolved.map { it.second }
    }

    fun spansAt(index: Int): List<SpanRange<S>> {
        val len = text().length
        if (index < 0 || index >= len) return emptyList()
        return spans().filter { s ->
            if (s.start == s.end) index == s.start else index in s.start until s.end
        }
    }

    fun spansIn(range: IntRange): List<SpanRange<S>> {
        if (range.isEmpty()) return emptyList()
        return spans().filter { s ->
            if (s.start == s.end) s.start in range else s.start <= range.last && s.end > range.first
        }
    }
}

val RichTextRopeTest by testSuite {

    testSuite("Empty rope and basic metric summaries") {
        test("empty RichTextRope has 0 length, 1 line, 1 block with BlockId.HEAD, and no spans.") {
            val defaultBlock = TestBlockAttr("paragraph")
            val rope = BTreeRichTextRope.empty<TestBlockAttr, TestSpanAttr>(defaultBlock)
            rope.checkInvariants()

            assertEquals(0, rope.entityCount)
            assertEquals(0, rope.length)
            assertEquals(1, rope.lineCount)
            assertEquals(1, rope.blockCount)
            assertEquals("", rope.text())
            assertEquals(Position.ZERO, rope.indexToPosition(0))
            assertEquals(0, rope.positionToIndex(Position.ZERO))
            assertEquals(0..<0, rope.lineRange(0))

            val expectedHead = BlockRange<TestBlockAttr>(
                id = BlockId.HEAD,
                blockIndex = 0,
                charRange = 0..<0,
                lineRange = 0..0,
                attributes = defaultBlock,
            )
            assertEquals(listOf(expectedHead), rope.blocks)
            assertEquals(expectedHead, rope.blockByIndex(0))
            assertEquals(expectedHead, rope.blockAt(0))
            assertEquals(expectedHead, rope.blockAt(Position.ZERO))
            assertEquals(expectedHead, rope.blockById(BlockId.HEAD))

            assertEquals(emptyList(), rope.spans)
            assertNull(rope.spanById(SpanId("nonexistent")))
            assertEquals(emptyList(), rope.spansAt(0))
            assertEquals(emptyList(), rope.spansAt(Position.ZERO))
            assertEquals(emptyList(), rope.spansIn(0..0))
        }

        test("supports non-Quilted Block and Span types and covariant assignment.") {
            val headAttr = TestBlockAttr("heading", 1)
            val rope: BTreeRichTextRope<TestBlockAttr, TestSpanAttr> = BTreeRichTextRope.empty(
                defaultBlockAttributes = TestBlockAttr("paragraph"),
                blockAttributes = mapOf(BlockId.HEAD to headAttr),
            )
            val covariantRope: RichTextRope<Any, Any> = rope
            assertEquals(headAttr, covariantRope.blockByIndex(0).attributes)
        }
    }

    testSuite("Block boundary tracking: bare newline vs BlockBreak") {
        val peer = ReplicaId("peer-a")

        test("distinguishes block-splitting BlockBreak from intra-block bare newlines.") {
            // Construct document:
            // Block 0 (HEAD, heading): "Title" (chars 0..<5, line 0..0)
            // BlockBreak (id = brk1, char 5) -> splits to Block 1 (id = BlockId(brk1), codeblock)
            // Block 1 (codeblock): "val x = 1\nval y = 2\nreturn x + y"
            //   - Line 1: "val x = 1" (chars 6..<15)
            //   - bare '\n' (char 15) -> intra-block newline!
            //   - Line 2: "val y = 2" (chars 16..<25)
            //   - bare '\n' (char 25) -> intra-block newline!
            //   - Line 3: "return x + y" (chars 26..<38)
            // BlockBreak (id = brk2, char 38) -> splits to Block 2 (id = BlockId(brk2), paragraph)
            // Block 2 (paragraph): "Footer" (chars 39..<45, line 4..4)

            var seq = Fugue.empty<RichTextItem>()
            var entityIdx = 0
            fun appendText(s: String): List<FugueId> {
                val ids = ArrayList<FugueId>(s.length)
                for (ch in s) {
                    val (next, op) = seq.insertAt(peer, entityIdx++, RichTextItem.Text(ch))
                    seq = next
                    ids.add(op.id)
                }
                return ids
            }
            fun appendBlockSplit(): FugueId {
                val (s1, brkOp) = seq.insertAt(peer, entityIdx++, RichTextItem.BlockBreak)
                seq = s1
                return brkOp.id
            }

            appendText("Title")
            val nl1Id = appendBlockSplit()
            appendText("val x = 1\nval y = 2\nreturn x + y")
            val nl2Id = appendBlockSplit()
            appendText("Footer")

            val b0Attr = TestBlockAttr("heading", 1)
            val b1Attr = TestBlockAttr("code", 0)
            val b2Attr = TestBlockAttr("paragraph", 0)

            val rope = BTreeRichTextRope.fromBaseAndDeletions<TestBlockAttr, TestSpanAttr>(
                baseSequence = seq,
                deletions = ReversibleDeletions.empty(),
                defaultBlockAttributes = b2Attr,
                blockAttributes = mapOf(
                    BlockId.HEAD to b0Attr,
                    BlockId(nl1Id) to b1Attr,
                    BlockId(nl2Id) to b2Attr,
                ),
                minDegree = 2,
            )
            rope.checkInvariants()

            val expectedText = "Title\nval x = 1\nval y = 2\nreturn x + y\nFooter"
            assertEquals(expectedText, rope.text())
            assertEquals(45, rope.length)
            assertEquals(5, rope.lineCount) // 5 lines total (4 newlines)
            assertEquals(3, rope.blockCount) // only 3 blocks (2 BlockBreaks)

            val blocks = rope.blocks
            assertEquals(3, blocks.size)

            // Block 0: "Title"
            assertEquals(
                BlockRange<TestBlockAttr>(
                    id = BlockId.HEAD,
                    blockIndex = 0,
                    charRange = 0..<5,
                    lineRange = 0..0,
                    attributes = b0Attr,
                ),
                blocks[0],
            )
            assertEquals("Title", rope.text(blocks[0].charRange))

            // Block 1: multi-line code block covering lines 1..3 and chars 6..<38
            assertEquals(
                BlockRange<TestBlockAttr>(
                    id = BlockId(nl1Id),
                    blockIndex = 1,
                    charRange = 6..<38,
                    lineRange = 1..3,
                    attributes = b1Attr,
                ),
                blocks[1],
            )
            assertEquals("val x = 1\nval y = 2\nreturn x + y", rope.text(blocks[1].charRange))

            // Block 2: "Footer" on line 4 and chars 39..<45
            assertEquals(
                BlockRange<TestBlockAttr>(
                    id = BlockId(nl2Id),
                    blockIndex = 2,
                    charRange = 39..<45,
                    lineRange = 4..4,
                    attributes = b2Attr,
                ),
                blocks[2],
            )
            assertEquals("Footer", rope.text(blocks[2].charRange))

            // Verify line ranges
            assertEquals(0..<5, rope.lineRange(0))
            assertEquals(6..<15, rope.lineRange(1))
            assertEquals(16..<25, rope.lineRange(2))
            assertEquals(26..<38, rope.lineRange(3))
            assertEquals(39..<45, rope.lineRange(4))

            // Verify blockAt, blockById, blockAtIndex, and blockAtPosition for every character and position
            for (b in blocks) {
                assertEquals(b, rope.blockByIndex(b.blockIndex))
                assertEquals(b, rope.blockById(b.id))
            }

            for (charIdx in 0..rope.length) {
                val pos = rope.indexToPosition(charIdx)
                assertEquals(charIdx, rope.positionToIndex(pos))
                val blockByIdx = rope.blockAt(charIdx)
                val blockByPos = rope.blockAt(pos)
                assertEquals(blockByIdx, blockByPos)
                assertTrue(pos.line in blockByIdx.lineRange, "Expected line ${pos.line} in ${blockByIdx.lineRange} at charIdx $charIdx")
            }
        }

        test("tombstoning a BlockBreak merges blocks and reactivates on undelete.") {
            // "First" + BlockBreak + "Second"
            var seq = Fugue.empty<RichTextItem>()
            var idx = 0
            for (ch in "First") {
                seq = seq.insertAt(peer, idx++, RichTextItem.Text(ch)).first
            }
            val (seqAfterBreak, breakOp) = seq.insertAt(peer, idx++, RichTextItem.BlockBreak)
            seq = seqAfterBreak
            for (ch in "Second") {
                seq = seq.insertAt(peer, idx++, RichTextItem.Text(ch)).first
            }

            val bHead = TestBlockAttr("p0")
            val bSplit = TestBlockAttr("p1")
            val blockAttrs = mapOf(
                BlockId.HEAD to bHead,
                BlockId(breakOp.id) to bSplit,
            )

            // 1. BlockBreak is non-deleted -> 2 blocks
            val ropeActive = BTreeRichTextRope.fromBaseAndDeletions<TestBlockAttr, TestSpanAttr>(
                baseSequence = seq,
                deletions = ReversibleDeletions.empty(),
                defaultBlockAttributes = bHead,
                blockAttributes = blockAttrs,
                minDegree = 2,
            )
            ropeActive.checkInvariants()
            assertEquals("First\nSecond", ropeActive.text())
            assertEquals(2, ropeActive.lineCount)
            assertEquals(2, ropeActive.blockCount)
            assertNotNull(ropeActive.blockById(BlockId(breakOp.id)))

            // 2. Tombstone the BlockBreak
            val ropeBreakDeleted = ropeActive.setEntityDeleted(breakOp.id, true)
            ropeBreakDeleted.checkInvariants()
            assertEquals("FirstSecond", ropeBreakDeleted.text())
            assertEquals(1, ropeBreakDeleted.lineCount)
            assertEquals(1, ropeBreakDeleted.blockCount)
            assertNull(ropeBreakDeleted.blockById(BlockId(breakOp.id)))
            assertEquals(
                listOf(
                    BlockRange<TestBlockAttr>(
                        id = BlockId.HEAD,
                        blockIndex = 0,
                        charRange = 0..<11,
                        lineRange = 0..0,
                        attributes = bHead,
                    ),
                ),
                ropeBreakDeleted.blocks,
            )

            // Verify fresh bottom-up rebuild with deleted BlockBreak also produces 1 block
            val delsBreakOnly = ReversibleDeletions.of(breakOp.id, peer, deleted = true, lamport = 1L)
            val ropeRebuiltBreakDeleted = BTreeRichTextRope.fromBaseAndDeletions<TestBlockAttr, TestSpanAttr>(
                baseSequence = seq,
                deletions = delsBreakOnly,
                defaultBlockAttributes = bHead,
                blockAttributes = blockAttrs,
                minDegree = 2,
            )
            ropeRebuiltBreakDeleted.checkInvariants()
            assertEquals(1, ropeRebuiltBreakDeleted.blockCount)
            assertEquals(ropeBreakDeleted.blocks, ropeRebuiltBreakDeleted.blocks)

            // 3. Undelete the BlockBreak -> splits back into 2 blocks
            val ropeRevived = ropeBreakDeleted.setEntityDeleted(breakOp.id, false)
            ropeRevived.checkInvariants()
            assertEquals("First\nSecond", ropeRevived.text())
            assertEquals(2, ropeRevived.lineCount)
            assertEquals(2, ropeRevived.blockCount)
            assertEquals(ropeActive.blocks, ropeRevived.blocks)
        }
    }

    testSuite("Peritext entity-index resolution") {
        val peer = ReplicaId("peer-a")

        test("resolves insertion points for character and span anchor insertions across BlockBreak.") {
            // Sequence: [0: 'A', 1: BlockBreak, 2: 'B']
            var seq = Fugue.empty<RichTextItem>()
            seq = seq.insertAt(peer, 0, RichTextItem.Text('A')).first
            val (seq1, breakOp) = seq.insertAt(peer, 1, RichTextItem.BlockBreak)
            seq = seq1
            seq = seq.insertAt(peer, 2, RichTextItem.Text('B')).first

            val rope = BTreeRichTextRope.fromBaseAndDeletions<NoBlock, TestSpanAttr>(
                baseSequence = seq,
                deletions = ReversibleDeletions.empty(),
                defaultBlockAttributes = NoBlock,
            )
            rope.checkInvariants()

            // Visible text is "A\nB":
            // index 0 is before 'A'
            // index 1 is before '\n' (after 'A', end of block 0)
            // index 2 is after '\n' (start of block 1, before 'B', Position(1, 0))
            assertEquals(Position(0, 1), rope.indexToPosition(1))
            assertEquals(Position(1, 0), rope.indexToPosition(2))

            // Inserting at index 1 (end of block 0, before BlockBreak) resolves to entityIndex 1 (immediately after 'A')
            assertEquals(1, rope.resolveInsertEntityIndex(1, CaretBias.Right))
            assertEquals(1, rope.resolveInsertEntityIndex(1, CaretBias.Left))
            assertEquals(1, rope.resolveInsertEntityIndex(rope.positionToIndex(Position(0, 1)), CaretBias.Right))

            // Inserting at index 2 / Position(1, 0) (start of block 1, after BlockBreak) -> returns 2!
            assertEquals(2, rope.resolveInsertEntityIndex(2, CaretBias.Right))
            assertEquals(2, rope.resolveInsertEntityIndex(2, CaretBias.Left))
            assertEquals(2, rope.resolveInsertEntityIndex(rope.positionToIndex(Position(1, 0)), CaretBias.Right))
            assertEquals(2, rope.resolveInsertEntityIndex(rope.positionToIndex(Position(1, 0)), CaretBias.Left))

            // Span start and end anchors at index 2 / Position(1, 0) -> entityIndex 2!
            assertEquals(2, rope.resolveSpanStartEntityIndex(2))
            assertEquals(2, rope.resolveSpanStartEntityIndex(rope.positionToIndex(Position(1, 0))))
            assertEquals(2, rope.resolveSpanEndEntityIndex(2))
            assertEquals(2, rope.resolveSpanEndEntityIndex(rope.positionToIndex(Position(1, 0))))
            assertEquals(2 to 3, rope.resolveSpanEntityRange(2..2))

            // Verify inserting a character at index 2
            val newCharId = FugueId(10L, peer, 10L)
            val updatedRope = rope.insertEntity(
                entityIndex = rope.resolveInsertEntityIndex(rope.positionToIndex(Position(1, 0))),
                id = newCharId,
                item = RichTextItem.Text('X'),
            )
            updatedRope.checkInvariants()
            assertEquals("A\nXB", updatedRope.text())
            assertEquals(2, updatedRope.blockCount)
            assertEquals(BlockId(breakOp.id), updatedRope.blockByIndex(1).id)
            assertEquals("XB", updatedRope.text(updatedRope.blockByIndex(1).charRange))
        }

        test("resolves Peritext ExpandBehavior (None, Before, After, Both) and CaretBias across Start and End anchors.") {
            val expandModes = listOf(
                ExpandBehavior.None,
                ExpandBehavior.Before,
                ExpandBehavior.After,
                ExpandBehavior.Both,
            )

            for (expand in expandModes) {
                // Build sequence: "A" + Start(span) + "BC" + End(span) + "D"
                // Entities:
                // 0: 'A'
                // 1: Start(span, expand)
                // 2: 'B'
                // 3: 'C'
                // 4: End(span, expand)
                // 5: 'D'
                var seq = Fugue.empty<RichTextItem>()
                val spanId = SpanId("span-${expand.name}")
                seq = seq.insertAt(peer, 0, RichTextItem.Text('A')).first
                seq = seq.insertAt(peer, 1, RichTextItem.SpanAnchor(spanId, SpanAnchorType.Start, expand)).first
                seq = seq.insertAt(peer, 2, RichTextItem.Text('B')).first
                seq = seq.insertAt(peer, 3, RichTextItem.Text('C')).first
                seq = seq.insertAt(peer, 4, RichTextItem.SpanAnchor(spanId, SpanAnchorType.End, expand)).first
                seq = seq.insertAt(peer, 5, RichTextItem.Text('D')).first

                val rope = BTreeRichTextRope.fromBaseAndDeletions(
                    baseSequence = seq,
                    deletions = ReversibleDeletions.empty(),
                    defaultBlockAttributes = NoBlock,
                    spanAttributes = mapOf(spanId to TestSpanAttr(expand.name)),
                )
                rope.checkInvariants()
                assertEquals("ABCD", rope.text())
                assertEquals(1, rope.spans.size)
                assertEquals(1, rope.spans[0].start)
                assertEquals(3, rope.spans[0].end)

                // 1. Start boundary at char index 1 (between 'A' at entity 0 and 'B' at entity 2, where StartAnchor is at entity 1)
                // With CaretBias.Right:
                // - Before / Both -> expands at Start -> steps past StartAnchor -> entityIndex 2 (inside span)
                // - None / After -> does NOT expand at Start -> stays before StartAnchor -> entityIndex 1 (outside span)
                val expectedStartEntityRight = when (expand) {
                    ExpandBehavior.Before, ExpandBehavior.Both -> 2
                    ExpandBehavior.None, ExpandBehavior.After -> 1
                }
                assertEquals(
                    expectedStartEntityRight,
                    rope.resolveInsertEntityIndex(1, CaretBias.Right),
                    "Failed Start boundary for $expand with CaretBias.Right",
                )

                // Simulate inserting 'x' at index 1 and verify resulting span range!
                val afterStartInsert = rope.insertEntity(
                    entityIndex = expectedStartEntityRight,
                    id = FugueId(20L, peer, 20L),
                    item = RichTextItem.Text('x'),
                )
                afterStartInsert.checkInvariants()
                assertEquals("AxBCD", afterStartInsert.text())
                val spanAfterStart = afterStartInsert.spanById(spanId)!!
                when (expand) {
                    ExpandBehavior.Before, ExpandBehavior.Both -> {
                        assertEquals(1, spanAfterStart.start)
                        assertEquals(4, spanAfterStart.end)
                    }
                    ExpandBehavior.None, ExpandBehavior.After -> {
                        assertEquals(2, spanAfterStart.start)
                        assertEquals(4, spanAfterStart.end)
                    }
                }

                // With CaretBias.Left at Start boundary: stays outside StartAnchor (entityIndex 1)
                assertEquals(1, rope.resolveInsertEntityIndex(1, CaretBias.Left))

                // 2. End boundary at char index 3 (between 'C' at entity 3 and 'D' at entity 5, where EndAnchor is at entity 4)
                // - After / Both -> expands at End -> stays before EndAnchor -> entityIndex 4 (inside span)
                // - None / Before -> does NOT expand at End -> steps past EndAnchor -> entityIndex 5 (outside span)
                val expectedEndEntity = when (expand) {
                    ExpandBehavior.After, ExpandBehavior.Both -> 4
                    ExpandBehavior.None, ExpandBehavior.Before -> 5
                }
                assertEquals(
                    expectedEndEntity,
                    rope.resolveInsertEntityIndex(3, CaretBias.Right),
                    "Failed End boundary for $expand",
                )

                // Simulate inserting 'y' at index 3 and verify resulting span range!
                val afterEndInsert = rope.insertEntity(
                    entityIndex = expectedEndEntity,
                    id = FugueId(21L, peer, 21L),
                    item = RichTextItem.Text('y'),
                )
                afterEndInsert.checkInvariants()
                assertEquals("ABCyD", afterEndInsert.text())
                val spanAfterEnd = afterEndInsert.spanById(spanId)!!
                when (expand) {
                    ExpandBehavior.After, ExpandBehavior.Both -> {
                        assertEquals(1, spanAfterEnd.start)
                        assertEquals(4, spanAfterEnd.end)
                    }
                    ExpandBehavior.None, ExpandBehavior.Before -> {
                        assertEquals(1, spanAfterEnd.start)
                        assertEquals(3, spanAfterEnd.end)
                    }
                }
            }
        }

        test("resolves Peritext boundary when BlockBreak is immediately followed by a StartAnchor.") {
            // Sequence: [0: 'A', 1: BlockBreak, 2: Start(span, Both), 3: Start(spanNone, None), 4: 'B', 5: End(spanNone, None), 6: End(span, Both)]
            val spanBoth = SpanId("span-both")
            val spanNone = SpanId("span-none")
            var seq = Fugue.empty<RichTextItem>()
            seq = seq.insertAt(peer, 0, RichTextItem.Text('A')).first
            seq = seq.insertAt(peer, 1, RichTextItem.BlockBreak).first
            seq = seq.insertAt(peer, 2, RichTextItem.SpanAnchor(spanBoth, SpanAnchorType.Start, ExpandBehavior.Both)).first
            seq = seq.insertAt(peer, 3, RichTextItem.SpanAnchor(spanNone, SpanAnchorType.Start, ExpandBehavior.None)).first
            seq = seq.insertAt(peer, 4, RichTextItem.Text('B')).first
            seq = seq.insertAt(peer, 5, RichTextItem.SpanAnchor(spanNone, SpanAnchorType.End, ExpandBehavior.None)).first
            seq = seq.insertAt(peer, 6, RichTextItem.SpanAnchor(spanBoth, SpanAnchorType.End, ExpandBehavior.Both)).first

            val rope = BTreeRichTextRope.fromBaseAndDeletions(
                baseSequence = seq,
                deletions = ReversibleDeletions.empty(),
                defaultBlockAttributes = NoBlock,
                spanAttributes = mapOf(
                    spanBoth to TestSpanAttr("bold"),
                    spanNone to TestSpanAttr("entity"),
                ),
            )
            rope.checkInvariants()

            // Typing at Position(1, 0) (char index 2, start of second block):
            // Must step past BlockBreak (1) AND Start(spanBoth, Both) (2), but stop before Start(spanNone, None) (3) -> entityIndex 3!
            val targetIdx = rope.resolveInsertEntityIndex(rope.positionToIndex(Position(1, 0)), CaretBias.Right)
            assertEquals(3, targetIdx)

            val afterInsert = rope.insertEntity(targetIdx, FugueId(30L, peer, 30L), RichTextItem.Text('X'))
            afterInsert.checkInvariants()
            assertEquals("A\nXB", afterInsert.text())
            // spanBoth expanded to cover "XB" (2..4), while spanNone stayed strictly on "B" (3..4)
            assertEquals(2, afterInsert.spanById(spanBoth)?.start)
            assertEquals(4, afterInsert.spanById(spanBoth)?.end)
            assertEquals(3, afterInsert.spanById(spanNone)?.start)
            assertEquals(4, afterInsert.spanById(spanNone)?.end)
        }
    }

    testSuite("Subtree span-boundary summaries and spansIn / spansAt queries") {
        val peer = ReplicaId("peer-a")

        test("resolves spans, spanById, spansAt(index), spansAt(position), and spansIn(range) accurately.") {
            // Text: "Hello\nWorld\nKotlin" (18 chars, 3 blocks)
            // Span 1 ("s-hello"): 0..5 ("Hello")
            // Span 2 ("s-cross"): 3..9 ("lo\nWor") - crosses block boundary
            // Span 3 ("s-world"): 6..11 ("World")
            // Span 4 ("s-kotlin"): 12..18 ("Kotlin")
            var rope = BTreeRichTextRope.empty<TestBlockAttr, TestSpanAttr>(
                defaultBlockAttributes = TestBlockAttr("p"),
                minDegree = 2,
            )
            var nextSeq = 1L
            fun nextId(): FugueId = FugueId(nextSeq, peer, nextSeq++)

            fun appendPlain(text: String) {
                for (ch in text) {
                    val eIdx = rope.resolveInsertEntityIndex(rope.length)
                    rope = rope.insertEntity(eIdx, nextId(), RichTextItem.Text(ch))
                }
            }
            fun appendBlockSplit() {
                val eIdx = rope.resolveInsertEntityIndex(rope.length)
                val breakId = nextId()
                rope = rope.insertEntity(eIdx, breakId, RichTextItem.BlockBreak)
            }
            fun addSpan(spanId: SpanId, startChar: Int, endChar: Int, style: String, expand: ExpandBehavior = ExpandBehavior.Both) {
                val endEIdx = rope.resolveSpanEndEntityIndex(endChar)
                rope = rope.insertEntity(endEIdx, nextId(), RichTextItem.SpanAnchor(spanId, SpanAnchorType.End, expand))
                val startEIdx = rope.resolveSpanStartEntityIndex(startChar)
                rope = rope.insertEntity(startEIdx, nextId(), RichTextItem.SpanAnchor(spanId, SpanAnchorType.Start, expand))
                rope = rope.withSpanAttributes(spanId, TestSpanAttr(style))
            }

            appendPlain("Hello")
            appendBlockSplit()
            appendPlain("World")
            appendBlockSplit()
            appendPlain("Kotlin")

            val sHello = SpanId("s-hello")
            val sCross = SpanId("s-cross")
            val sWorld = SpanId("s-world")
            val sKotlin = SpanId("s-kotlin")

            addSpan(sHello, 0, 5, "bold")
            addSpan(sCross, 3, 9, "highlight")
            addSpan(sWorld, 6, 11, "italic")
            addSpan(sKotlin, 12, 18, "code", ExpandBehavior.None)

            rope.checkInvariants()
            assertEquals("Hello\nWorld\nKotlin", rope.text())
            assertEquals(3, rope.blockCount)
            assertEquals(3, rope.lineCount)

            // Verify subtree summary at root contains all 4 span IDs
            assertEquals(setOf(sHello, sCross, sWorld, sKotlin), rope.tree.summary.startSpanIds)
            assertEquals(setOf(sHello, sCross, sWorld, sKotlin), rope.tree.summary.endSpanIds)

            // Verify all spans
            val allSpans = rope.spans
            assertEquals(listOf(sHello, sCross, sWorld, sKotlin), allSpans.map { it.spanId })

            // Verify spanById
            assertEquals(0 to 5, rope.spanById(sHello)?.let { it.start to it.end })
            assertEquals(3 to 9, rope.spanById(sCross)?.let { it.start to it.end })
            assertEquals(6 to 11, rope.spanById(sWorld)?.let { it.start to it.end })
            assertEquals(12 to 18, rope.spanById(sKotlin)?.let { it.start to it.end })
            assertNull(rope.spanById(SpanId("unknown")))

            // Verify spansAt(index) and spansAt(position)
            assertEquals(listOf(sHello), rope.spansAt(0).map { it.spanId })
            assertEquals(listOf(sHello, sCross), rope.spansAt(3).map { it.spanId })
            assertEquals(listOf(sCross), rope.spansAt(5).map { it.spanId }) // at '\n'
            assertEquals(listOf(sCross, sWorld), rope.spansAt(Position(1, 0)).map { it.spanId }) // 'W' at index 6
            assertEquals(listOf(sWorld), rope.spansAt(Position(1, 4)).map { it.spanId }) // 'd' at index 10
            assertEquals(emptyList(), rope.spansAt(11)) // second '\n' at index 11
            assertEquals(listOf(sKotlin), rope.spansAt(Position(2, 0)).map { it.spanId }) // 'K' at index 12

            // Verify spansIn(range)
            // Block 0 range (0..<5): overlaps sHello and sCross
            assertEquals(listOf(sHello, sCross), rope.spansIn(0..<5).map { it.spanId })
            // Block 1 range (6..<11): overlaps sCross and sWorld
            assertEquals(listOf(sCross, sWorld), rope.spansIn(6..<11).map { it.spanId })
            // Block 2 range (12..<18): overlaps only sKotlin
            assertEquals(listOf(sKotlin), rope.spansIn(12..<18).map { it.spanId })
            // Narrow range (10..11): overlaps only sWorld (end == 11 >= 10)
            assertEquals(listOf(sWorld), rope.spansIn(10..11).map { it.spanId })
            // Empty range returns emptyList
            assertEquals(emptyList(), rope.spansIn(IntRange.EMPTY))
        }
    }

    testSuite("Randomized model-based RichTextRope verification") {
        test("matches reference model across random multi-line blocks, tombstones, Peritext insertions, and spans.") {
            val rng = Random(12345)
            val peer = ReplicaId("peer-sim")
            val defaultBlock = TestBlockAttr("p", 0)
            var rope = BTreeRichTextRope.empty<TestBlockAttr, TestSpanAttr>(
                defaultBlockAttributes = defaultBlock,
                minDegree = 2, // small minDegree to force deep B-tree splits/merges
            )
            var nextSeq = 1L
            fun nextId(): FugueId = FugueId(nextSeq, peer, nextSeq++)

            val spanIds = ArrayList<SpanId>()

            for (step in 0 until 400) {
                val choice = rng.nextInt(100)
                when {
                    // 35%: insert visible character via Peritext resolver (using index or Position)
                    choice < 35 || rope.entityCount == 0 -> {
                        val charIdx = if (rope.length == 0) 0 else rng.nextInt(rope.length + 1)
                        val bias = if (rng.nextBoolean()) CaretBias.Right else CaretBias.Left
                        val usePos = rng.nextBoolean()
                        val entityIdx = if (usePos) {
                            val pos = rope.indexToPosition(charIdx)
                            rope.resolveInsertEntityIndex(rope.positionToIndex(pos), bias)
                        } else {
                            rope.resolveInsertEntityIndex(charIdx, bias)
                        }
                        val ch = if (rng.nextInt(8) == 0) '\n' else ('a' + rng.nextInt(26))
                        rope = rope.insertEntity(entityIdx, nextId(), RichTextItem.Text(ch))
                    }
                    // 15%: split block (BlockBreak)
                    choice < 50 -> {
                        val charIdx = if (rope.length == 0) 0 else rng.nextInt(rope.length + 1)
                        val entityIdx = rope.resolveInsertEntityIndex(charIdx)
                        val breakId = nextId()
                        rope = rope.insertEntity(entityIdx, breakId, RichTextItem.BlockBreak)
                        rope = rope.withBlockAttributes(
                            BlockId(breakId),
                            TestBlockAttr(kind = "b-$step", level = rng.nextInt(1, 4)),
                        )
                    }
                    // 15%: add paired span anchors via resolveSpanEntityRange
                    choice < 65 -> {
                        val a = if (rope.length == 0) 0 else rng.nextInt(rope.length + 1)
                        val b = if (rope.length == 0) 0 else rng.nextInt(a, rope.length + 1)
                        val expand = ExpandBehavior.entries[rng.nextInt(ExpandBehavior.entries.size)]
                        val spanId = SpanId("sp-$step")
                        spanIds.add(spanId)

                        val endEIdx = rope.resolveSpanEndEntityIndex(b)
                        rope = rope.insertEntity(
                            endEIdx,
                            nextId(),
                            RichTextItem.SpanAnchor(spanId, SpanAnchorType.End, expand),
                        )

                        val startEIdx = rope.resolveSpanStartEntityIndex(a)
                        rope = rope.insertEntity(
                            startEIdx,
                            nextId(),
                            RichTextItem.SpanAnchor(spanId, SpanAnchorType.Start, expand),
                        )
                        rope = rope.withSpanAttributes(spanId, TestSpanAttr("style-$step"))
                    }
                    // 20%: toggle deletion of a random entity (Text, BlockBreak, or Anchor)
                    choice < 85 -> {
                        val targetEntityIdx = rng.nextInt(rope.entityCount)
                        val entity = rope.tree[targetEntityIdx]
                        rope = rope.setEntityDeletedAt(targetEntityIdx, !entity.deleted)
                    }
                    // 15%: update block or span attributes
                    else -> {
                        if (rng.nextBoolean() && rope.blockCount > 0) {
                            val bIdx = rng.nextInt(rope.blockCount)
                            val bRange = rope.blockByIndex(bIdx)
                            rope = rope.withBlockAttributes(
                                bRange.id,
                                TestBlockAttr("updated-$step", rng.nextInt(6)),
                            )
                        } else if (spanIds.isNotEmpty()) {
                            val sId = spanIds[rng.nextInt(spanIds.size)]
                            rope = rope.withSpanAttributes(sId, TestSpanAttr("updated-style-$step"))
                        }
                    }
                }

                if (step % 20 == 0 || step == 399) {
                    rope.checkInvariants()
                    val ref = ReferenceRichTextModel(
                        entities = rope.tree.toList(),
                        defaultBlockAttributes = rope.defaultBlockAttributes,
                        blockAttributes = rope.blockAttributes,
                        spanAttributes = rope.spanAttributes,
                    )

                    assertEquals(ref.text(), rope.text())
                    assertEquals(ref.text().length, rope.length)

                    val expectedLines = ref.lineRanges()
                    assertEquals(expectedLines.size, rope.lineCount)
                    for (line in expectedLines.indices) {
                        assertEquals(expectedLines[line], rope.lineRange(line))
                    }

                    val expectedBlocks = ref.blocks()
                    assertEquals(expectedBlocks.size, rope.blockCount)
                    assertEquals(expectedBlocks, rope.blocks)
                    for (bIdx in expectedBlocks.indices) {
                        val expectedBlock = expectedBlocks[bIdx]
                        assertEquals(expectedBlock, rope.blockByIndex(bIdx))
                        assertEquals(expectedBlock, rope.blockById(expectedBlock.id))
                    }

                    // Position <-> index round-trip for all character offsets
                    for (charIdx in 0..rope.length) {
                        val pos = rope.indexToPosition(charIdx)
                        assertEquals(charIdx, rope.positionToIndex(pos))
                        assertEquals(rope.blockAt(charIdx), rope.blockAt(pos))
                    }

                    val expectedSpans = ref.spans()
                    assertEquals(expectedSpans, rope.spans)
                    for (sp in expectedSpans) {
                        assertEquals(sp, rope.spanById(sp.spanId))
                    }

                    if (rope.length > 0) {
                        for (sample in 0 until 5) {
                            val idx = rng.nextInt(rope.length)
                            assertEquals(ref.spansAt(idx), rope.spansAt(idx))
                            assertEquals(ref.spansAt(idx), rope.spansAt(rope.indexToPosition(idx)))

                            val rStart = rng.nextInt(rope.length)
                            val rEnd = rng.nextInt(rStart, rope.length)
                            assertEquals(ref.spansIn(rStart..rEnd), rope.spansIn(rStart..rEnd))
                        }
                    }
                }
            }
        }
    }

    testSuite("BlockRange caching and blockIds set") {
        test("blocks property caches list instance across accesses on immutable snapshot.") {
            var rope: BTreeRichTextRope<TestBlockAttr, TestSpanAttr> =
                BTreeRichTextRope.empty(TestBlockAttr("default"))
            val rId = ReplicaId("peer-a")
            var nextLamport = 1L
            fun nextId(): FugueId = FugueId(nextLamport, rId, nextLamport++)

            rope = rope.insertEntity(0, nextId(), RichTextItem.Text('A'))
            val brk1 = nextId()
            rope = rope.insertEntity(1, brk1, RichTextItem.BlockBreak)
            rope = rope.insertEntity(2, nextId(), RichTextItem.Text('B'))

            assertEquals(2, rope.blockCount)
            val blocks1 = rope.blocks
            val blocks2 = rope.blocks
            assertSame(blocks1, blocks2)
            assertEquals(setOf(BlockId.HEAD, BlockId(brk1)), rope.blockIds)

            // Mutating rope yields a new snapshot with distinct cached blocks
            val newRope = rope.insertEntity(3, nextId(), RichTextItem.Text('C'))
            assertFalse(rope === newRope)
            val blocks3 = newRope.blocks
            assertSame(blocks3, newRope.blocks)
        }

        testSuite("Strict Missing-ID Policy on Rope Deletions") {
            test("setEntityDeleted throws IllegalArgumentException when id is not present in the rope.") {
                val peer = ReplicaId("peer-a")
                var rope: BTreeRichTextRope<TestBlockAttr, TestSpanAttr> =
                    BTreeRichTextRope.empty(TestBlockAttr("default"))
                val id1 = FugueId(1L, peer, 1L)
                rope = rope.insertEntity(0, id1, RichTextItem.Text('A'))

                val missingId = FugueId(999L, peer, 999L)
                assertFailsWith<IllegalArgumentException> {
                    rope.setEntityDeleted(missingId, true)
                }
                assertFailsWith<IllegalArgumentException> {
                    rope.setEntityDeleted(missingId, false)
                }

                // Valid ID succeeds
                val updatedRope = rope.setEntityDeleted(id1, true)
                assertEquals("", updatedRope.text())
            }

            test("setEntitiesDeleted throws IllegalArgumentException on missing ID alone.") {
                val peer = ReplicaId("peer-a")
                var rope: BTreeRichTextRope<TestBlockAttr, TestSpanAttr> =
                    BTreeRichTextRope.empty(TestBlockAttr("default"))
                val id1 = FugueId(1L, peer, 1L)
                rope = rope.insertEntity(0, id1, RichTextItem.Text('A'))

                val missingId = FugueId(999L, peer, 999L)
                assertFailsWith<IllegalArgumentException> {
                    rope.setEntitiesDeleted(mapOf(missingId to true))
                }
            }

            test("setEntitiesDeleted throws IllegalArgumentException on missing ID mixed with valid IDs without mutating.") {
                val peer = ReplicaId("peer-a")
                var rope: BTreeRichTextRope<TestBlockAttr, TestSpanAttr> =
                    BTreeRichTextRope.empty(TestBlockAttr("default"))
                val id1 = FugueId(1L, peer, 1L)
                val id2 = FugueId(2L, peer, 2L)
                rope = rope.insertEntity(0, id1, RichTextItem.Text('A'))
                rope = rope.insertEntity(1, id2, RichTextItem.Text('B'))

                val missingId = FugueId(999L, peer, 999L)
                assertFailsWith<IllegalArgumentException> {
                    rope.setEntitiesDeleted(mapOf(id1 to true, missingId to true))
                }
                assertFailsWith<IllegalArgumentException> {
                    rope.setEntitiesDeleted(mapOf(missingId to true, id2 to true))
                }

                // State of the original rope snapshot is unaffected
                assertEquals("AB", rope.text())
                assertEquals(2, rope.length)
            }

            test("setEntitiesDeleted with empty map returns identical instance.") {
                var rope: BTreeRichTextRope<TestBlockAttr, TestSpanAttr> =
                    BTreeRichTextRope.empty(TestBlockAttr("default"))
                val id1 = FugueId(1L, ReplicaId("peer-a"), 1L)
                rope = rope.insertEntity(0, id1, RichTextItem.Text('A'))

                val result = rope.setEntitiesDeleted(emptyMap())
                assertSame(rope, result)
            }
        }
    }
}
