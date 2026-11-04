package io.github.ptitjes.lava.core.crdt.rope

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.CaretBias
import io.github.ptitjes.lava.core.crdt.Position
import io.github.ptitjes.lava.core.crdt.RichBlockRange
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.RichTextEditor
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.TextEditor
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private data class TestMetric(
    val entityCount: Int,
    val charCount: Int,
    val newlineCount: Int,
    val blockCount: Int,
    val weightSum: Long,
)

private object TestMonoid : Monoid<TestMetric> {
    override val zero: TestMetric = TestMetric(0, 0, 0, 0, 0L)

    override fun combine(a: TestMetric, b: TestMetric): TestMetric = TestMetric(
        entityCount = a.entityCount + b.entityCount,
        charCount = a.charCount + b.charCount,
        newlineCount = a.newlineCount + b.newlineCount,
        blockCount = a.blockCount + b.blockCount,
        weightSum = a.weightSum + b.weightSum,
    )
}

private data class TestEntity(
    val id: Int,
    val ch: Char?,
    val deleted: Boolean = false,
    val isBlockMarker: Boolean = false,
    val weight: Long = 1L,
)

private val TestMeasurer: Measurer<TestEntity, TestMetric> = Measurer { item ->
    if (item.deleted) {
        TestMetric(
            entityCount = 1,
            charCount = 0,
            newlineCount = 0,
            blockCount = 0,
            weightSum = 0L,
        )
    } else if (item.isBlockMarker) {
        TestMetric(
            entityCount = 1,
            charCount = 0,
            newlineCount = 0,
            blockCount = 1,
            weightSum = item.weight,
        )
    } else {
        val c = item.ch
        TestMetric(
            entityCount = 1,
            charCount = if (c != null) 1 else 0,
            newlineCount = if (c == '\n') 1 else 0,
            blockCount = 0,
            weightSum = item.weight,
        )
    }
}

private fun referencePrefixLookup(
    list: List<TestEntity>,
    predicate: (TestMetric) -> Boolean,
): MetricLookup<TestEntity, TestMetric> {
    if (list.isEmpty()) {
        return MetricLookup(0, TestMonoid.zero, null, TestMonoid.zero)
    }
    var acc = TestMonoid.zero
    for (i in list.indices) {
        val m = TestMeasurer.measure(list[i])
        val next = TestMonoid.combine(acc, m)
        if (predicate(next)) {
            return MetricLookup(i, acc, list[i], m)
        }
        acc = next
    }
    return MetricLookup(list.size, acc, null, TestMonoid.zero)
}

@OptIn(ExperimentalSerializationApi::class)
val MetricBTreeTest by testSuite {
    testSuite("MetricBTree construction and basic operations") {
        test("creates empty tree and verifies invariants.") {
            val tree = MetricBTree.empty(TestMonoid, TestMeasurer, minDegree = 2)
            tree.checkInvariants()
            assertTrue(tree.isEmpty())
            assertFalse(tree.isNotEmpty())
            assertEquals(0, tree.size)
            assertEquals(0, tree.height)
            assertEquals(TestMonoid.zero, tree.summary)
            assertEquals(emptyList(), tree.toList())
            assertNull(tree.getOrNull(0))
            assertNull(tree.getOrNull(-1))
            assertFailsWith<IndexOutOfBoundsException> { tree[0] }
        }

        test("builds tree bottom-up across small and large item counts while preserving invariants.") {
            for (minDeg in listOf(2, 3, 8, 16)) {
                for (count in listOf(0, 1, 2, 3, 4, 5, 7, 15, 16, 17, 32, 33, 100, 500)) {
                    val items = (0 until count).map { i ->
                        TestEntity(
                            id = i,
                            ch = if (i % 7 == 0) '\n' else ('a' + (i % 26)),
                            deleted = (i % 5 == 0),
                            isBlockMarker = (i % 11 == 0),
                            weight = (i + 1).toLong(),
                        )
                    }
                    val tree = MetricBTree.fromList(items, TestMonoid, TestMeasurer, minDegree = minDeg)
                    tree.checkInvariants()
                    assertEquals(count, tree.size)
                    assertEquals(items, tree.toList())

                    val expectedSummary = items.fold(TestMonoid.zero) { acc, item ->
                        TestMonoid.combine(acc, TestMeasurer.measure(item))
                    }
                    assertEquals(expectedSummary, tree.summary)

                    for (i in 0 until count) {
                        assertEquals(items[i], tree[i])
                    }
                }
            }
        }

        test("preserves persistence (immutability) when inserting, updating, and removing.") {
            val baseItems = (0 until 20).map { TestEntity(it, ('a' + it), deleted = false, weight = 10L) }
            val t0 = MetricBTree.fromList(baseItems, TestMonoid, TestMeasurer, minDegree = 2)
            val t1 = t0.insert(10, TestEntity(99, 'Z', deleted = false, weight = 50L))
            val t2 = t1.set(10, TestEntity(99, 'Z', deleted = true, weight = 50L))
            val t3 = t2.removeAt(10)

            t0.checkInvariants()
            t1.checkInvariants()
            t2.checkInvariants()
            t3.checkInvariants()

            assertEquals(20, t0.size)
            assertEquals(21, t1.size)
            assertEquals(21, t2.size)
            assertEquals(20, t3.size)

            assertEquals(20, t0.summary.charCount)
            assertEquals(21, t1.summary.charCount)
            assertEquals(20, t2.summary.charCount) // tombstone at index 10 has 0 charCount
            assertEquals(21, t2.summary.entityCount) // but still counts as an entity
            assertEquals(baseItems, t0.toList())
            assertEquals(baseItems, t3.toList())
        }

        test("supports batch insertAll, removeRange, splitAt, and concat.") {
            val items = (0 until 120).map { TestEntity(it, ('a' + (it % 26)), weight = 1L) }
            val tree = MetricBTree.fromList(items, TestMonoid, TestMeasurer, minDegree = 2)
            tree.checkInvariants()

            for (splitIdx in listOf(0, 1, 2, 17, 60, 119, 120)) {
                val (left, right) = tree.splitAt(splitIdx)
                left.checkInvariants()
                right.checkInvariants()
                assertEquals(items.subList(0, splitIdx), left.toList())
                assertEquals(items.subList(splitIdx, items.size), right.toList())

                val rejoined = left.concat(right)
                rejoined.checkInvariants()
                assertEquals(items, rejoined.toList())
                assertEquals(tree.summary, rejoined.summary)
            }

            // Batch insertAll (both small <= maxChildren and large > maxChildren)
            val smallBatch = (1000 until 1003).map { TestEntity(it, 'x', weight = 2L) }
            val afterSmall = tree.insertAll(25, smallBatch)
            afterSmall.checkInvariants()
            val expectedAfterSmall = items.toMutableList().apply { addAll(25, smallBatch) }
            assertEquals(expectedAfterSmall, afterSmall.toList())

            val largeBatch = (2000 until 2050).map { TestEntity(it, 'y', weight = 3L) }
            val afterLarge = afterSmall.insertAll(40, largeBatch)
            afterLarge.checkInvariants()
            val expectedAfterLarge = expectedAfterSmall.toMutableList().apply { addAll(40, largeBatch) }
            assertEquals(expectedAfterLarge, afterLarge.toList())

            // Remove range (small and large)
            val afterRemoveSmall = afterLarge.removeRange(10..12)
            afterRemoveSmall.checkInvariants()
            val expectedAfterRemoveSmall = expectedAfterLarge.toMutableList().apply { subList(10, 13).clear() }
            assertEquals(expectedAfterRemoveSmall, afterRemoveSmall.toList())

            val afterRemoveLarge = afterRemoveSmall.removeRange(20..95)
            afterRemoveLarge.checkInvariants()
            val expectedAfterRemoveLarge = expectedAfterRemoveSmall.toMutableList().apply { subList(20, 96).clear() }
            assertEquals(expectedAfterRemoveLarge, afterRemoveLarge.toList())
        }
    }

    testSuite("Prefix metric search and range queries") {
        test("resolves findByMetric, prefixSummary, and rangeSummary accurately with zero-weight items.") {
            val items = listOf(
                TestEntity(0, 'H', deleted = false),
                TestEntity(1, 'x', deleted = true), // tombstone
                TestEntity(2, 'i', deleted = false),
                TestEntity(3, '\n', deleted = false),
                TestEntity(4, null, deleted = false, isBlockMarker = true), // zero-char block marker
                TestEntity(5, 'y', deleted = true), // tombstone
                TestEntity(6, 'B', deleted = false),
                TestEntity(7, 'y', deleted = false),
                TestEntity(8, 'e', deleted = false),
            )
            val tree = MetricBTree.fromList(items, TestMonoid, TestMeasurer, minDegree = 2)
            tree.checkInvariants()

            // Total visible chars: 'H', 'i', '\n', 'B', 'y', 'e' -> 6
            assertEquals(9, tree.summary.entityCount)
            assertEquals(6, tree.summary.charCount)
            assertEquals(1, tree.summary.newlineCount)
            assertEquals(1, tree.summary.blockCount)

            // Find visible char at charIndex 0..5: predicate is charCount > targetCharIndex
            val expectedEntityIndicesForChar = listOf(0, 2, 3, 6, 7, 8)
            for ((charIdx, expectedEntityIdx) in expectedEntityIndicesForChar.withIndex()) {
                val lookup = tree.findByMetric { it.charCount > charIdx }
                assertEquals(expectedEntityIdx, lookup.index)
                assertEquals(charIdx, lookup.prefixMetric.charCount)
                assertEquals(items[expectedEntityIdx], lookup.element)
            }

            // Out-of-range predicate returns index = size
            val pastEnd = tree.findByMetric { it.charCount > 100 }
            assertEquals(tree.size, pastEnd.index)
            assertEquals(tree.summary, pastEnd.prefixMetric)
            assertNull(pastEnd.element)

            // Verify prefixSummary and rangeSummary for all pairs (i, j)
            for (i in 0..items.size) {
                val expectedPrefix = items.subList(0, i).fold(TestMonoid.zero) { acc, e ->
                    TestMonoid.combine(acc, TestMeasurer.measure(e))
                }
                assertEquals(expectedPrefix, tree.prefixSummary(i))
                for (j in i..items.size) {
                    val expectedRange = items.subList(i, j).fold(TestMonoid.zero) { acc, e ->
                        TestMonoid.combine(acc, TestMeasurer.measure(e))
                    }
                    assertEquals(expectedRange, tree.rangeSummary(i, j))
                    assertEquals(items.subList(i, j), tree.subList(i, j))
                }
            }
        }

        test("prunes subtrees in queryRange using subtree summaries.") {
            val items = (0 until 100).map { i ->
                TestEntity(
                    id = i,
                    ch = 'a',
                    isBlockMarker = (i == 15 || i == 72),
                )
            }
            val tree = MetricBTree.fromList(items, TestMonoid, TestMeasurer, minDegree = 2)
            val foundBlockMarkers = mutableListOf<Int>()
            var visitedNodes = 0

            tree.queryRange(
                startIndex = 0,
                endExclusive = tree.size,
                shouldVisitSubtree = { _, _, summary ->
                    visitedNodes++
                    summary.blockCount > 0
                },
                visitor = { index, element, _ ->
                    if (element.isBlockMarker) {
                        foundBlockMarkers.add(index)
                    }
                },
            )

            assertEquals(listOf(15, 72), foundBlockMarkers)
            assertTrue(visitedNodes < items.size)
        }
    }

    testSuite("Randomized model-based verification") {
        test("maintains B-tree invariants and matches reference list model across thousands of random edits.") {
            val rng = Random(42)
            // Use minDegree = 2 (maxChildren = 4) to maximize node splits, borrows, and merges
            var tree = MetricBTree.empty(TestMonoid, TestMeasurer, minDegree = 2)
            val model = ArrayList<TestEntity>()
            var nextId = 1

            for (step in 0 until 2_500) {
                val opChoice = rng.nextInt(100)
                when {
                    // 40%: single insert
                    opChoice < 40 || model.isEmpty() -> {
                        val idx = rng.nextInt(model.size + 1)
                        val entity = TestEntity(
                            id = nextId++,
                            ch = if (rng.nextInt(8) == 0) '\n' else ('a' + rng.nextInt(26)),
                            deleted = rng.nextInt(5) == 0,
                            isBlockMarker = rng.nextInt(10) == 0,
                            weight = rng.nextLong(0L, 10L),
                        )
                        tree = tree.insert(idx, entity)
                        model.add(idx, entity)
                    }
                    // 25%: single removeAt
                    opChoice < 65 -> {
                        val idx = rng.nextInt(model.size)
                        tree = tree.removeAt(idx)
                        model.removeAt(idx)
                    }
                    // 15%: in-place set / toggle deletion or weight
                    opChoice < 80 -> {
                        val idx = rng.nextInt(model.size)
                        val old = model[idx]
                        val updated = old.copy(
                            deleted = !old.deleted,
                            weight = rng.nextLong(0L, 10L),
                        )
                        tree = tree.set(idx, updated)
                        model[idx] = updated
                    }
                    // 10%: batch insertAll
                    opChoice < 90 -> {
                        val idx = rng.nextInt(model.size + 1)
                        val batchSize = rng.nextInt(1, 15)
                        val batch = (0 until batchSize).map {
                            TestEntity(
                                id = nextId++,
                                ch = if (rng.nextInt(6) == 0) '\n' else ('a' + rng.nextInt(26)),
                                deleted = rng.nextInt(4) == 0,
                                isBlockMarker = rng.nextInt(12) == 0,
                                weight = rng.nextLong(0L, 10L),
                            )
                        }
                        tree = tree.insertAll(idx, batch)
                        model.addAll(idx, batch)
                    }
                    // 10%: removeRange
                    else -> {
                        val start = rng.nextInt(model.size)
                        val len = rng.nextInt(1, minOf(15, model.size - start) + 1)
                        val range = start until (start + len)
                        tree = tree.removeRange(range)
                        model.subList(start, start + len).clear()
                    }
                }

                if (step % 25 == 0 || step == 2_499) {
                    tree.checkInvariants()
                    assertEquals(model.size, tree.size)
                    assertEquals(model, tree.toList())

                    val expectedSummary = model.fold(TestMonoid.zero) { acc, item ->
                        TestMonoid.combine(acc, TestMeasurer.measure(item))
                    }
                    assertEquals(expectedSummary, tree.summary)

                    // Check random prefix metric lookups against reference model
                    val totalChars = expectedSummary.charCount
                    if (totalChars > 0) {
                        val targetChar = rng.nextInt(0, totalChars + 2)
                        val expectedLookup = referencePrefixLookup(model) { it.charCount >= targetChar }
                        val actualLookup = tree.findByMetric { it.charCount >= targetChar }
                        assertEquals(expectedLookup, actualLookup)
                    }

                    val totalWeight = expectedSummary.weightSum
                    if (totalWeight > 0L) {
                        val targetWeight = rng.nextLong(1L, totalWeight + 5L)
                        val expectedLookup = referencePrefixLookup(model) { it.weightSum >= targetWeight }
                        val actualLookup = tree.findByMetric { it.weightSum >= targetWeight }
                        assertEquals(expectedLookup, actualLookup)
                    }

                    // Check random range summary
                    if (model.isNotEmpty()) {
                        val a = rng.nextInt(model.size + 1)
                        val b = rng.nextInt(a, model.size + 1)
                        val expectedRangeSum = model.subList(a, b).fold(TestMonoid.zero) { acc, e ->
                            TestMonoid.combine(acc, TestMeasurer.measure(e))
                        }
                        assertEquals(expectedRangeSum, tree.rangeSummary(a, b))
                    }
                }
            }

            // Drain the tree completely one by one at random positions to test all merge/shrink paths
            while (model.isNotEmpty()) {
                val idx = rng.nextInt(model.size)
                tree = tree.removeAt(idx)
                model.removeAt(idx)
                if (model.size % 20 == 0 || model.size <= 10) {
                    tree.checkInvariants()
                    assertEquals(model, tree.toList())
                }
            }
            assertTrue(tree.isEmpty())
            assertEquals(0, tree.height)
            assertEquals(TestMonoid.zero, tree.summary)
        }
    }

    testSuite("Position, BlockId, BlockRange, and Rope/Editor Contracts") {
        test("orders Position lexicographically by line then column and validates non-negative coordinates.") {
            assertEquals(Position(0, 0), Position.ZERO)
            assertTrue(Position(0, 0) < Position(0, 5))
            assertTrue(Position(0, 99) < Position(1, 0))
            assertTrue(Position(2, 4) > Position(1, 10))
            assertEquals(0, Position(3, 7).compareTo(Position(3, 7)))

            assertFailsWith<IllegalArgumentException> { Position(-1, 0) }
            assertFailsWith<IllegalArgumentException> { Position(0, -1) }

            // CBOR round-trip
            val pos = Position(12, 34)
            val encoded = Cbor.encodeToByteArray(Position.serializer(), pos)
            val decoded = Cbor.decodeFromByteArray(Position.serializer(), encoded)
            assertEquals(pos, decoded)
        }

        test("defines BlockId with HEAD constant and CBOR serialization.") {
            assertEquals(BlockId(FugueId.HEAD), BlockId.HEAD)
            val newlineId = FugueId(5L, ReplicaId("peer-a"), 3L)
            val blockId = BlockId(newlineId)
            assertEquals(newlineId, blockId.id)
            assertTrue(BlockId.HEAD < blockId)

            val encodedHead = Cbor.encodeToByteArray(BlockId.serializer(), BlockId.HEAD)
            assertEquals(BlockId.HEAD, Cbor.decodeFromByteArray(BlockId.serializer(), encodedHead))

            val encodedBlock = Cbor.encodeToByteArray(BlockId.serializer(), blockId)
            assertEquals(blockId, Cbor.decodeFromByteArray(BlockId.serializer(), encodedBlock))
        }

        test("supports non-Quilted Block and Span types in Rope, RichTextRope, TextEditor, and RichTextEditor.") {
            // Plain classes that intentionally do NOT implement Quilted
            data class PlainBlockAttr(val tag: String)
            data class PlainSpanAttr(val style: String)

            val headBlock = RichBlockRange(
                id = BlockId.HEAD,
                blockIndex = 0,
                charRange = 0..4,
                lineRange = 0..0,
                attributes = PlainBlockAttr("p"),
            )
            assertEquals(BlockId.HEAD, headBlock.id)
            assertEquals(0, headBlock.blockIndex)
            assertEquals(0..4, headBlock.charRange)
            assertEquals(0..0, headBlock.lineRange)
            assertEquals(PlainBlockAttr("p"), headBlock.attributes)

            // Verify RichTextEditor and TextEditor contracts compile and operate without Quilted bounds
            val dummyRichEditor = object : RichTextEditor<PlainBlockAttr, PlainSpanAttr> {
                private val content = StringBuilder("Hello")
                override val length: Int get() = content.length
                override val lineCount: Int get() = 1
                override val blockCount: Int get() = 1
                override fun get(index: Int): Char = content[index]
                override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
                    content.subSequence(startIndex, endIndex)
                override fun text(range: IntRange): String = content.substring(range)
                override fun indexToPosition(index: Int): Position = Position(0, index)
                override fun positionToIndex(position: Position): Int = position.column
                override fun lineRange(line: Int): IntRange = 0..<length
                override val blocks: List<RichBlockRange<PlainBlockAttr>> get() = listOf(headBlock)
                override fun blockByIndex(blockIndex: Int): RichBlockRange<PlainBlockAttr> = headBlock
                override fun blockAt(index: Int): RichBlockRange<PlainBlockAttr> = headBlock
                override fun blockAt(position: Position): RichBlockRange<PlainBlockAttr> = headBlock
                override fun blockById(blockId: BlockId): RichBlockRange<PlainBlockAttr>? =
                    headBlock.takeIf { it.id == blockId }
                override val spans: List<RichSpanRange<PlainSpanAttr>> = emptyList()
                override fun spanById(spanId: SpanId): RichSpanRange<PlainSpanAttr>? = null
                override fun spansAt(index: Int): List<RichSpanRange<PlainSpanAttr>> = emptyList()
                override fun spansAt(position: Position): List<RichSpanRange<PlainSpanAttr>> = emptyList()
                override fun spansIn(range: IntRange): List<RichSpanRange<PlainSpanAttr>> = emptyList()
                override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor =
                    CaretAnchor(FugueId.HEAD, bias)
                override fun resolveCaretAnchor(anchor: CaretAnchor): Int = 0

                override fun insert(index: Int, text: CharSequence, bias: CaretBias) {
                    content.insert(index, text)
                }
                override fun insert(position: Position, text: CharSequence, bias: CaretBias) {
                    insert(positionToIndex(position), text, bias)
                }
                override fun delete(range: IntRange) {
                    content.deleteRange(range.first, range.last + 1)
                }
                override fun delete(position: Position, count: Int) {
                    val start = positionToIndex(position)
                    delete(start..<(start + count))
                }
                override fun replace(range: IntRange, text: CharSequence, bias: CaretBias) {
                    delete(range)
                    insert(range.first, text, bias)
                }
                override fun splitBlock(index: Int, newBlockAttributes: PlainBlockAttr): BlockId = BlockId.HEAD
                override fun splitBlock(position: Position, newBlockAttributes: PlainBlockAttr): BlockId = BlockId.HEAD
                override fun joinBlock(blockId: BlockId): Boolean = false
                override fun updateBlock(blockId: BlockId, attributes: PlainBlockAttr): Boolean = true
                override fun addSpan(
                    range: IntRange,
                    attributes: PlainSpanAttr,
                    expand: ExpandBehavior,
                    spanId: SpanId,
                ): SpanId = spanId
                override fun removeSpan(spanId: SpanId): Boolean = false
                override fun updateSpan(spanId: SpanId, attributes: PlainSpanAttr): Boolean = false
            }

            // Variance check: RichTextRope<out Block, out Span> and Rope
            val covariantRope: RichTextRope<Any, Any> = dummyRichEditor
            val baseRope: TextRope = covariantRope
            assertEquals("Hello", baseRope.text())

            dummyRichEditor.insert(Position(0, 5), " World", CaretBias.Left)
            assertEquals("Hello World", dummyRichEditor.text())
            dummyRichEditor.delete(Position(0, 5), count = 6)
            assertEquals("Hello", dummyRichEditor.text())

            // Verify TextEditor : TextRope
            val dummyTextEditor: TextEditor = object : TextEditor {
                private val sb = StringBuilder("abc")
                override val length: Int get() = sb.length
                override val lineCount: Int get() = 1
                override val blockCount: Int get() = 1
                override fun get(index: Int): Char = sb[index]
                override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
                    sb.subSequence(startIndex, endIndex)
                override fun text(range: IntRange): String = sb.substring(range)
                override fun indexToPosition(index: Int): Position = Position(0, index)
                override fun positionToIndex(position: Position): Int = position.column
                override fun lineRange(line: Int): IntRange = 0..<length
                override val blocks: List<BlockRange>
                    get() = listOf(BlockRange(BlockId.HEAD, 0, 0..<length, 0..0))
                override fun blockByIndex(blockIndex: Int): BlockRange = blocks[0]
                override fun blockAt(index: Int): BlockRange = blocks[0]
                override fun blockAt(position: Position): BlockRange = blocks[0]
                override fun blockById(blockId: BlockId): BlockRange? = blocks[0].takeIf { it.id == blockId }
                override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor =
                    CaretAnchor(FugueId.HEAD, bias)
                override fun resolveCaretAnchor(anchor: CaretAnchor): Int = 0
                override fun insert(index: Int, text: CharSequence) {
                    sb.insert(index, text)
                }
                override fun insert(position: Position, text: CharSequence) {
                    insert(positionToIndex(position), text)
                }
                override fun delete(range: IntRange) {
                    sb.deleteRange(range.first, range.last + 1)
                }
                override fun delete(position: Position, count: Int) {
                    val idx = positionToIndex(position)
                    delete(idx..<(idx + count))
                }
                override fun replace(range: IntRange, text: CharSequence) {
                    delete(range)
                    insert(range.first, text)
                }
            }
            val textRopeRef: TextRope = dummyTextEditor
            dummyTextEditor.replace(1..1, "XYZ")
            assertEquals("aXYZc", textRopeRef.text())
        }
    }
}
