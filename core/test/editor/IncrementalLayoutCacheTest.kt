package io.github.ptitjes.lava.core.editor
import io.github.ptitjes.lava.core.text.TextRope

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.editor.layout.IncrementalLayoutCache
import io.github.ptitjes.lava.core.editor.style.PlainTextStyleProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val IncrementalLayoutCacheTest by testSuite {

    testSuite("IncrementalLayoutCache O(1) hit/miss tracking and invalidation") {
        test("tracks hits, misses, put, getOrPut, and per-BlockId invalidation.") {
            val cache = IncrementalLayoutCache<String, String>()
            val b0 = BlockId.HEAD
            val b1 = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val b2 = BlockId(FugueId(2L, ReplicaId("peer-a"), 2L))

            assertEquals(0, cache.size)
            assertEquals(0L, cache.hitCount)
            assertEquals(0L, cache.missCount)
            assertEquals(0L, cache.invalidationCount)

            // Initial get is a miss
            assertNull(cache.get(b0, "key-v1"))
            assertEquals(0L, cache.hitCount)
            assertEquals(1L, cache.missCount)

            // getOrPut computes on miss
            var computeCalls = 0
            val v0 = cache.getOrPut(b0, "key-v1") { k ->
                computeCalls++
                "layout:$k"
            }
            assertEquals("layout:key-v1", v0)
            assertEquals(1, computeCalls)
            assertEquals(0L, cache.hitCount)
            assertEquals(2L, cache.missCount)
            assertEquals(1, cache.size)

            // Subsequent getOrPut with same key is an O(1) hit without invoking compute
            val v0Hit = cache.getOrPut(b0, "key-v1") { k ->
                computeCalls++
                "layout:$k"
            }
            assertEquals("layout:key-v1", v0Hit)
            assertEquals(1, computeCalls)
            assertEquals(1L, cache.hitCount)
            assertEquals(2L, cache.missCount)

            // Direct get with matching key is a hit
            assertEquals("layout:key-v1", cache.get(b0, "key-v1"))
            assertEquals(2L, cache.hitCount)

            // Direct get with different key is a miss
            assertNull(cache.get(b0, "key-v2"))
            assertEquals(3L, cache.missCount)

            // getOrPut with updated key recomputes and replaces entry for b0
            val v0Updated = cache.getOrPut(b0, "key-v2") { k ->
                computeCalls++
                "layout:$k"
            }
            assertEquals("layout:key-v2", v0Updated)
            assertEquals(2, computeCalls)
            assertEquals(4L, cache.missCount)
            assertEquals(1, cache.size)

            // Populate b1 and b2 via put
            cache.put(b1, "b1-k1", "layout:b1")
            cache.put(b2, "b2-k1", "layout:b2")
            assertEquals(3, cache.size)

            // Invalidate b1 only -> b0 and b2 remain cached
            assertTrue(cache.invalidate(b1))
            assertFalse(cache.invalidate(b1))
            assertEquals(1L, cache.invalidationCount)
            assertEquals(2, cache.size)
            assertNotNull(cache.get(b0, "key-v2"))
            assertNull(cache.get(b1, "b1-k1"))
            assertNotNull(cache.get(b2, "b2-k1"))
        }

        test("retainAll prunes stale BlockIds and increments invalidationCount.") {
            val cache = IncrementalLayoutCache<Int, String>()
            val ids = (0..4).map { idx ->
                if (idx == 0) BlockId.HEAD else BlockId(FugueId(idx.toLong(), ReplicaId("p"), idx.toLong()))
            }
            for ((i, id) in ids.withIndex()) {
                cache.put(id, i, "val-$i")
            }
            assertEquals(5, cache.size)

            val active = setOf(ids[0], ids[2], ids[4])
            val evicted = cache.retainAll(active)
            assertEquals(setOf(ids[1], ids[3]), evicted)
            assertEquals(3, cache.size)
            assertEquals(2L, cache.invalidationCount)

            assertEquals("val-0", cache.get(ids[0], 0))
            assertNull(cache.get(ids[1], 1))
            assertEquals("val-2", cache.get(ids[2], 2))
            assertNull(cache.get(ids[3], 3))
            assertEquals("val-4", cache.get(ids[4], 4))

            cache.clear()
            assertEquals(0, cache.size)
            assertEquals(0L, cache.hitCount)
            assertEquals(0L, cache.missCount)
            assertEquals(0L, cache.invalidationCount)
        }

        test("PlainTextStyleProvider produces empty styled runs for TextRope blocks.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "Line 1\nLine 2")
            }
            val rope = doc.currentView
            for (block in rope.blocks) {
                val runs = PlainTextStyleProvider.provideStyledRuns(rope, block)
                assertTrue(runs.inlineRuns.isEmpty())
                assertTrue(runs.syntaxTokens.isEmpty())
                assertTrue(runs.semanticPills.isEmpty())
            }
        }

        test("property test: typing in one block leaves all other blocks hitting cache in O(1).") {
            val rng = Random(42)
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, (0 until 20).joinToString("\n") { "Block line $it" })
            }

            val cache = IncrementalLayoutCache<String, String>()
            var measureCount = 0

            fun layoutVisibleBlocks() {
                val rope = doc.currentView
                cache.retainAll(rope.blocks.map { it.id }.toSet())
                for (block in rope.blocks) {
                    val blockText = rope.text(block.charRange)
                    val runs = PlainTextStyleProvider.provideStyledRuns(rope, block)
                    val key = "$blockText:${runs.hashCode()}"
                    cache.getOrPut(block.id, key) {
                        measureCount++
                        "measured:$blockText"
                    }
                }
            }

            // Initial measure: all 20 blocks miss and measure once
            layoutVisibleBlocks()
            assertEquals(20, measureCount)

            // Perform 30 single-block edits; each edit must only re-measure the 1 touched block!
            for (step in 0 until 30) {
                val blocks = doc.currentView.blocks
                val targetBlock = blocks[rng.nextInt(blocks.size)]
                val prevMeasures = measureCount
                val prevHits = cache.hitCount

                doc.edit(coalesce = true) {
                    insert(targetBlock.charRange.first, "x")
                }

                layoutVisibleBlocks()
                assertEquals(prevMeasures + 1, measureCount, "Only the edited block should be re-measured at step $step")
                assertEquals(prevHits + (blocks.size - 1), cache.hitCount, "All 19 untouched blocks must hit cache at step $step")
            }
        }

        test("concurrent access across threads does not throw ConcurrentModificationException.") {
            val cache = IncrementalLayoutCache<String, String>()
            val allIds = (0 until 100).map { BlockId(FugueId(it.toLong(), ReplicaId("peer-a"), it.toLong())) }

            // Pre-fill cache
            for (id in allIds) {
                cache.put(id, "key", "val")
            }

            coroutineScope {
                val jobs = (0 until 8).map { worker ->
                    async(Dispatchers.Default) {
                        for (i in 0 until 500) {
                            if (worker % 2 == 0) {
                                val active = allIds.filterIndexed { idx, _ -> (idx + i) % 2 == 0 }.toSet()
                                cache.retainAll(active)
                            } else {
                                val id = allIds[i % allIds.size]
                                cache.getOrPut(id, "key-$i") { "computed-$it" }
                            }
                        }
                    }
                }
                jobs.awaitAll()
            }
        }
    }
}
