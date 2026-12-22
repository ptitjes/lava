package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.NoBlock
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanAnchorType
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.base.SpanRange
import io.github.ptitjes.lava.core.text.internals.BTreeRichTextRope
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A simple anchor payload implementing Quilted for testing formatting styles. */
@Serializable
data class StylePayload(val style: String) : Quilted<StylePayload> {
    override fun piece(other: StylePayload): StylePayload =
        if (style <= other.style) this else other

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()
}

/** A quilted anchor payload for testing CRDT merge semantics. */
@Serializable
data class QuiltedPayload(
    val tags: Set<String> = emptySet(),
    val label: String = "",
) : Quilted<QuiltedPayload> {
    override fun piece(other: QuiltedPayload): QuiltedPayload {
        return QuiltedPayload(
            tags = tags + other.tags,
            label = if (label.isNotEmpty() && other.label.isNotEmpty()) {
                // Deterministic: pick lexicographically smallest non-empty label
                minOf(label, other.label)
            } else {
                label.ifEmpty { other.label }
            },
        )
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()
}

private val <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.length: Int
    get() = currentView.length

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.text(): String =
    currentView.text()

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.text(range: IntRange): String =
    currentView.text(range)

private val <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.blocks: List<BlockRange<B>>
    get() = currentView.blocks

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.blockByIndex(blockIndex: Int): BlockRange<B> =
    currentView.blockByIndex(blockIndex)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.blockById(blockId: BlockId): BlockRange<B>? =
    currentView.blockById(blockId)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.spanById(spanId: SpanId): SpanRange<S>? =
    currentView.spanById(spanId)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.spansAt(index: Int): List<SpanRange<S>> =
    currentView.spansAt(index)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.spansIn(range: IntRange): List<SpanRange<S>> =
    currentView.spansIn(range)

private val <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.baseSequence: Fugue<RichTextItem>
    get() = currentState.baseSequence

private val <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.spanAttributes: AttributeMap<SpanId, S>
    get() = currentState.spanAttributes

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.entityLength(): Int =
    currentState.entityCount

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.allItems(): List<RichTextItem> =
    currentState.allItems()

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.unicodeToEntityIndex(
    index: Int,
): Int = (currentView as BTreeRichTextRope<B, S>).resolveSpanStartEntityIndex(index)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.entityToUnicodeIndex(entityIndex: Int): Int =
    (currentView as BTreeRichTextRope<B, S>).entityIndexToCharIndex(entityIndex)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.beginAtomicGroup() {
    undoManager.beginAtomicGroup()
}

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.endAtomicGroup() {
    undoManager.endAtomicGroup()
}

private fun <B : Quilted<B>, S : Quilted<S>, T> RichText<B, S>.transact(block: () -> T): T =
    undoManager.transact(block)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.insertChar(
    index: Int,
    ch: Char,
    bias: CaretBias = CaretBias.Right,
) {
    edit(coalesce = true) { insert(index, ch.toString(), bias) }
}

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.deleteChar(index: Int) {
    if (index !in 0..<length) return
    edit(coalesce = true) { delete(index..index) }
}

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.deleteRange(start: Int, end: Int) {
    val s = start.coerceIn(0, length)
    val e = end.coerceIn(s, length)
    if (s == e) return
    edit(coalesce = false) { delete(s..<e) }
}

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.insertAnchorPair(
    spanId: SpanId,
    start: Int,
    end: Int,
    payload: S,
    expand: ExpandBehavior = ExpandBehavior.Both,
) {
    val s = start.coerceIn(0, length)
    val e = end.coerceIn(s, length)
    val range = if (s == e) s..<s else s..<e
    edit(coalesce = false) { addSpan(range, payload, expand, spanId) }
}

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.deleteAnchorPair(spanId: SpanId): Boolean =
    edit(coalesce = false) { removeSpan(spanId) }

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.updateSpanPayload(spanId: SpanId, newPayload: S): Boolean =
    edit(coalesce = false) { updateSpan(spanId, newPayload) }

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.getPayload(spanId: SpanId): S? =
    spanById(spanId)?.payload

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.spans(): List<SpanRange<S>> =
    currentView.spans

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.span(spanId: SpanId): SpanRange<S>? =
    spanById(spanId)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.deletingPeers(id: us.tractat.kuilt.crdt.FugueId): Set<ReplicaId> =
    currentState.deletingPeers(id)

private fun <B : Quilted<B>, S : Quilted<S>> RichText<B, S>.apply(op: FugueOp<RichTextItem>): Boolean {
    val res = currentState.apply(op)
    if (!res.value) return false
    return piece(res.state)
}

val RichTextTest by testSuite {

    testSuite("CRDT merge semantics and SpanId") {
        test("SpanId value class equality and deterministic minting.") {
            val id1 = SpanId("span-123")
            val id2 = SpanId("span-123")
            val id3 = SpanId("span-456")

            assertEquals(id1, id2)
            assertTrue(id1 < id3)
            assertEquals("span-123", id1.value)

            val minted = SpanId.mint(ReplicaId("peerA"), 42L)
            assertEquals(SpanId("span-peerA-42"), minted)
        }

        test("LWWRegister satisfies join-semilattice properties.") {
            val r1 = LWWRegister("A", lamport = 1L, replicaId = ReplicaId("peer1"))
            val r2 = LWWRegister("B", lamport = 2L, replicaId = ReplicaId("peer2"))
            val r3 = LWWRegister("C", lamport = 3L, replicaId = ReplicaId("peer3"))

            // Higher Lamport wins
            assertEquals("B", r1.piece(r2).value)
            assertEquals("B", r2.piece(r1).value)

            // Idempotence
            assertEquals(r1, r1.piece(r1))

            // Commutativity
            assertEquals(r1.piece(r2), r2.piece(r1))

            // Associativity
            assertEquals((r1.piece(r2)).piece(r3), r1.piece(r2.piece(r3)))
        }

        test("AttributeMap merges per-key values via T.piece.") {
            val m1 = AttributeMap(mapOf(SpanId("s1") to QuiltedPayload(tags = setOf("bold"))))
            val m2 = AttributeMap(mapOf(SpanId("s1") to QuiltedPayload(tags = setOf("italic"))))
            val m3 = AttributeMap(mapOf(SpanId("s2") to QuiltedPayload(tags = setOf("underline"))))

            val merged = m1.piece(m2).piece(m3)
            assertEquals(setOf("bold", "italic"), merged[SpanId("s1")]?.tags)
            assertEquals(setOf("underline"), merged[SpanId("s2")]?.tags)

            // Commutativity
            assertEquals(m1.piece(m2), m2.piece(m1))
            // Idempotence
            assertEquals(m1, m1.piece(m1))
            // Associativity
            assertEquals((m1.piece(m2)).piece(m3), m1.piece(m2.piece(m3)))
        }

        test("Quilted payloads merge deterministically using union of tags.") {
            val p1 = QuiltedPayload(tags = setOf("bold"), label = "heading")
            val p2 = QuiltedPayload(tags = setOf("italic"), label = "subheading")

            val merged = p1.piece(p2)
            assertEquals(setOf("bold", "italic"), merged.tags)
            assertEquals("heading", merged.label) // lexicographically smallest
        }

        test("Quilted merge is idempotent.") {
            val p1 = QuiltedPayload(tags = setOf("bold"), label = "heading")
            val merged = p1.piece(p1)
            assertEquals(p1.tags, merged.tags)
            assertEquals(p1.label, merged.label)
        }

        test("Quilted merge is commutative.") {
            val p1 = QuiltedPayload(tags = setOf("bold"), label = "heading")
            val p2 = QuiltedPayload(tags = setOf("italic"), label = "subheading")

            val a = p1.piece(p2)
            val b = p2.piece(p1)
            assertEquals(a.tags, b.tags)
            assertEquals(a.label, b.label)
        }

        test("Quilted merge is associative.") {
            val p1 = QuiltedPayload(tags = setOf("bold"), label = "heading")
            val p2 = QuiltedPayload(tags = setOf("italic"), label = "subheading")
            val p3 = QuiltedPayload(tags = setOf("underline"), label = "title")

            val left = (p1.piece(p2)).piece(p3)
            val right = p1.piece(p2.piece(p3))
            assertEquals(left, right)
            assertEquals(setOf("bold", "italic", "underline"), left.tags)
            assertEquals("heading", left.label)
        }

        test("RichTextCrdt satisfies semilattice invariants.") {
            val rt1 = RichText<QuiltedPayload>(replicaId = "peer1")
            rt1.insertChar(0, 'A')
            rt1.insertAnchorPair(SpanId("s1"), 0, 1, QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both)

            val rt2 = RichText<QuiltedPayload>(replicaId = "peer2")
            rt2.insertChar(0, 'B')
            rt2.insertAnchorPair(SpanId("s2"), 0, 1, QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None)

            val rt3 = RichText<QuiltedPayload>(replicaId = "peer3")
            rt3.insertChar(0, 'C')
            rt3.insertAnchorPair(SpanId("s3"), 0, 1, QuiltedPayload(tags = setOf("underline")), ExpandBehavior.Both)

            val state1 = rt1.currentState
            val state2 = rt2.currentState
            val state3 = rt3.currentState

            // Idempotence
            assertEquals(state1, state1.piece(state1))

            // Commutativity
            assertEquals(state1.piece(state2), state2.piece(state1))

            // Associativity
            assertEquals((state1.piece(state2)).piece(state3), state1.piece(state2.piece(state3)))
        }

        test("RichTextCrdt peerDeletions satisfies semilattice invariants under concurrent deletions.") {
            var crdt1 = RichTextCrdt.empty<NoBlock, QuiltedPayload>()
            val insRes = crdt1.insertChar(ReplicaId("peer1"), 0, 'X')
            crdt1 = insRes.state
            val id = insRes.value

            var crdt2 = crdt1
            var crdt3 = crdt1

            // Peer 1 deletes X
            crdt1 = crdt1.deleteById(ReplicaId("peer1"), id).state
            // Peer 2 deletes X
            crdt2 = crdt2.deleteById(ReplicaId("peer2"), id).state
            // Peer 3 deletes and undeletes X
            crdt3 = crdt3.deleteById(ReplicaId("peer3"), id).state
            crdt3 = crdt3.undeleteById(ReplicaId("peer3"), id).state

            val s1 = crdt1
            val s2 = crdt2
            val s3 = crdt3

            // Commutativity of states with peerDeletions
            assertEquals(s1.piece(s2), s2.piece(s1))
            assertEquals(s2.piece(s3), s3.piece(s2))

            // Associativity of states with peerDeletions
            assertEquals((s1.piece(s2)).piece(s3), s1.piece(s2.piece(s3)))

            // Both peer1 and peer2 deleting peers are preserved
            val merged = (s1.piece(s2)).piece(s3)
            assertEquals(setOf(ReplicaId("peer1"), ReplicaId("peer2")), merged.deletingPeers(id))
            assertTrue(merged.isDeleted(id))
        }

        test("updateSpanPayload updates companion SpanAttributeMap without tombstoning or re-inserting anchors in Fugue.") {
            val rt = RichText<QuiltedPayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(
                spanId = SpanId("s1"),
                start = 0,
                end = 2,
                payload = QuiltedPayload(tags = setOf("bold")),
                expand = ExpandBehavior.None,
            )

            val itemsBefore = rt.allItems()
            val sequenceSizeBefore = rt.entityLength()

            // Update formatting attributes
            val success = rt.updateSpanPayload(SpanId("s1"), QuiltedPayload(tags = setOf("italic")))
            assertTrue(success)

            val itemsAfter = rt.allItems()
            val sequenceSizeAfter = rt.entityLength()

            // Sequence topology and Fugue items remain identical — no removals or re-insertions
            assertEquals(sequenceSizeBefore, sequenceSizeAfter)
            assertEquals(itemsBefore, itemsAfter)

            // Companion SpanAttributeMap updated with merged payload
            val updatedPayload = rt.getPayload(SpanId("s1"))
            assertNotNull(updatedPayload)
            assertEquals(setOf("bold", "italic"), updatedPayload.tags)
        }

        test("updateSpanPayload returns false for unknown span.") {
            val rt = RichText<QuiltedPayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            val result = rt.updateSpanPayload(SpanId("nonexistent"), QuiltedPayload())
            assertFalse(result)
        }

        test("concurrent anchor payload updates converge via Quilted.piece without duplicate span markers.") {
            val peerA = RichText<QuiltedPayload>(replicaId = "peer-a")
            val peerB = RichText<QuiltedPayload>(replicaId = "peer-b")

            // Shared base
            for (ch in "Hello") {
                peerA.insertChar(peerA.length, ch)
            }
            peerA.insertAnchorPair(SpanId("s1"), 0, 5, QuiltedPayload(tags = setOf("base")), ExpandBehavior.None)
            peerB.piece(peerA)

            val initialAnchorCount = peerA.allItems().count { it is RichTextItem.SpanAnchor }
            assertEquals(2, initialAnchorCount)

            // Partition: concurrent payload updates
            peerA.updateSpanPayload(SpanId("s1"), QuiltedPayload(tags = setOf("base", "fromA")))
            peerB.updateSpanPayload(SpanId("s1"), QuiltedPayload(tags = setOf("base", "fromB")))

            // Heal partition
            peerB.piece(peerA)
            peerA.piece(peerB)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())

            // No duplicate anchors created in Fugue sequence
            val finalAnchorCountA = peerA.allItems().count { it is RichTextItem.SpanAnchor }
            val finalAnchorCountB = peerB.allItems().count { it is RichTextItem.SpanAnchor }
            assertEquals(2, finalAnchorCountA)
            assertEquals(2, finalAnchorCountB)

            // Both peers converge on lattice-merged anchor payload
            val spansA = peerA.spans()
            val spansB = peerB.spans()
            assertEquals(1, spansA.size)
            assertEquals(1, spansB.size)
            assertEquals(spansA[0].payload, spansB[0].payload)
            assertEquals(setOf("base", "fromA", "fromB"), spansA[0].payload.tags)
            assertEquals(setOf("base", "fromA", "fromB"), spansB[0].payload.tags)
        }
    }

    testSuite("RichTextCrdt pure CRDT delta-mutator methods") {
        test("RichTextCrdt mutators return EditResult satisfying delta homomorphism.") {
            val replica = ReplicaId("peer1")
            var state = RichTextCrdt.empty<MdBlock, QuiltedPayload>()

            // Insert characters via entityIndex
            val res1 = state.insertChar(replica, 0, 'H')
            assertEquals(state.piece(res1.patch.delta), res1.state)
            val res2 = res1.state.insertChar(replica, 1, 'i')
            assertEquals(res1.state.piece(res2.patch.delta), res2.state)
            state = res2.state
            val id1 = res1.value

            assertEquals("Hi", state.text())
            assertEquals(2, state.length)
            assertEquals(2, state.entityCount)

            // Insert anchor pair via entity indices
            val res3 = state.insertAnchorPair(
                replicaId = replica,
                spanId = SpanId("s1"),
                startEntityIndex = 0,
                endEntityIndex = 2,
                payload = QuiltedPayload(tags = setOf("bold")),
            )
            assertEquals(state.piece(res3.patch.delta), res3.state)
            state = res3.state

            val ropeAfterSpan = BTreeRichTextRope.fromCrdt(state, MdBlock.DEFAULT)
            assertEquals(1, ropeAfterSpan.spans.size)
            assertEquals("Hi", state.text())

            // Delete character by FugueId
            val res4 = state.deleteById(replica, id1)
            assertEquals(state.piece(res4.patch.delta), res4.state)
            assertTrue(res4.value)
            state = res4.state

            assertEquals("i", state.text())
            assertEquals(1, state.length)

            // Undelete character by FugueId
            val res5 = state.undeleteById(replica, id1)
            assertEquals(state.piece(res5.patch.delta), res5.state)
            assertTrue(res5.value)
            state = res5.state

            assertEquals("Hi", state.text())
            assertEquals(2, state.length)

            // Delete anchor pair
            val res6 = state.deleteAnchorPair(replica, SpanId("s1"))
            assertEquals(state.piece(res6.patch.delta), res6.state)
            assertTrue(res6.value)
            state = res6.state

            assertEquals(0, BTreeRichTextRope.fromCrdt(state, MdBlock.DEFAULT).spans.size)
            assertEquals("Hi", state.text())

            // Revive anchor pair
            val res7 = state.reviveAnchorPair(replica, SpanId("s1"), QuiltedPayload(tags = setOf("italic")))
            assertEquals(state.piece(res7.patch.delta), res7.state)
            assertTrue(res7.value)
            state = res7.state

            val ropeRevived = BTreeRichTextRope.fromCrdt(state, MdBlock.DEFAULT)
            assertEquals(1, ropeRevived.spans.size)
            assertEquals(setOf("bold", "italic"), state.spanAttribute(SpanId("s1"))?.tags)

            // Insert block break (BlockBreak) and updateBlock
            val headingAttr = MdBlock.heading(2, lamport = 10L, replicaId = replica)
            val res8 = state.insertBlockBreak(replica, state.entityCount, headingAttr)
            assertEquals(state.piece(res8.patch.delta), res8.state)
            state = res8.state
            val newBlockId = res8.value
            assertEquals(headingAttr, state.blockAttribute(newBlockId))

            val updatedBlockAttr = MdBlock.heading(3, lamport = 11L, replicaId = replica)
            val res9 = state.updateBlock(newBlockId, updatedBlockAttr)
            assertEquals(state.piece(res9.patch.delta), res9.state)
            state = res9.state
            assertEquals(updatedBlockAttr, state.blockAttribute(newBlockId))

            val res10 = state.deleteBlockBreak(replica, newBlockId)
            assertEquals(state.piece(res10.patch.delta), res10.state)
            state = res10.state
            assertEquals(1, BTreeRichTextRope.fromCrdt(state, MdBlock.DEFAULT).blockCount)

            val res11 = state.undeleteBlockBreak(replica, newBlockId)
            assertEquals(state.piece(res11.patch.delta), res11.state)
            state = res11.state
            assertEquals(2, BTreeRichTextRope.fromCrdt(state, MdBlock.DEFAULT).blockCount)
        }
    }

    testSuite("Basic text operations") {
        test("starts empty with zero length.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            assertEquals("", rt.text())
            assertEquals(0, rt.length)
            assertEquals(0, rt.entityLength())
        }

        test("inserts characters and returns correct text.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'i')

            assertEquals("Hi", rt.text())
            assertEquals(2, rt.length)
            assertEquals(2, rt.entityLength())
        }

        test("inserts characters at arbitrary positions.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'b')
            rt.insertChar(0, 'a') // insert at beginning
            rt.insertChar(2, 'c') // insert at end

            assertEquals("abc", rt.text())
        }

        test("removes characters by visible index.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'a')
            rt.insertChar(1, 'b')
            rt.insertChar(2, 'c')

            rt.deleteChar(1) // remove 'b'
            assertEquals("ac", rt.text())
            assertEquals(2, rt.length)
        }

        test("deleteChar for out-of-bounds index leaves text unchanged.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'x')
            rt.deleteChar(5)
            assertEquals("x", rt.text())
        }

        test("deleting character and inserting does not misplace characters.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'a')
            rt.insertChar(1, 'b')
            rt.insertChar(2, 'c')
            assertEquals("abc", rt.text())

            rt.deleteChar(1)
            assertEquals("ac", rt.text())

            rt.insertChar(1, 'x')
            assertEquals("axc", rt.text())

            rt.insertChar(2, 'y')
            assertEquals("axyc", rt.text())

            rt.insertChar(4, 'z')
            assertEquals("axycz", rt.text())
        }

        test("inserting inside a word and backspacing deletes the newly inserted characters.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for ((idx, ch) in "hello".withIndex()) {
                rt.insertChar(idx, ch)
            }
            assertEquals("hello", rt.text())

            // Format "he" as bold to also exercise anchor presence before mid-word edits
            rt.insertAnchorPair(SpanId("s-bold"), 0, 2, StylePayload("bold"))

            // Go inside the word at index 2 ("he|llo") and insert "abc" -> "heabcllo"
            rt.insertChar(2, 'a')
            rt.insertChar(3, 'b')
            rt.insertChar(4, 'c')
            assertEquals("heabcllo", rt.text())

            // Backspace 'c' at index 4 and 'b' at index 3
            rt.deleteChar(4)
            assertEquals("heabllo", rt.text())

            rt.deleteChar(3)
            assertEquals("heallo", rt.text())

            rt.deleteChar(2)
            assertEquals("hello", rt.text())
        }
    }

    testSuite("Dual coordinate indexing") {
        test("unicode index excludes anchors from count.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(SpanId("span1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            assertEquals(2, rt.length) // 'A', 'B'
            assertEquals(4, rt.entityLength()) // StartAnchor, 'A', 'B', EndAnchor
        }

        test("unicodeToEntityIndex maps visible positions correctly around anchors.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            // Insert anchor around AB: [Start, 'A', 'B', End]
            rt.insertAnchorPair(SpanId("span1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            // Unicode 0 is at start (entity 0)
            assertEquals(0, rt.unicodeToEntityIndex(0))
            // Unicode 1 is after 'A' (entity 2, because Start is entity 0, 'A' is entity 1)
            assertEquals(2, rt.unicodeToEntityIndex(1))
            // Unicode 2 is after 'B' (entity 3, 'B' is at entity 2, End is at entity 3)
            assertEquals(3, rt.unicodeToEntityIndex(2))
        }

        test("entityToUnicodeIndex maps Fugue positions back to visible character offsets.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(SpanId("span1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            // Entity 0 (StartAnchor) -> Unicode 0
            assertEquals(0, rt.entityToUnicodeIndex(0))
            // Entity 1 ('A') -> Unicode 0 (before 'A')
            assertEquals(0, rt.entityToUnicodeIndex(1))
            // Entity 2 ('B') -> Unicode 1 (after 'A')
            assertEquals(1, rt.entityToUnicodeIndex(2))
            // Entity 3 (EndAnchor) -> Unicode 2 (after 'B')
            assertEquals(2, rt.entityToUnicodeIndex(3))
        }
    }

    testSuite("Spans and companion SpanAttributeMap attributes") {
        test("insertAnchorPair inserts paired anchors into sequence and payload into SpanAttributeMap.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'e')
            rt.insertChar(2, 'l')
            rt.insertChar(3, 'l')
            rt.insertChar(4, 'o')

            rt.insertAnchorPair(
                spanId = SpanId("bold-1"),
                start = 0,
                end = 5,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            assertEquals(7, rt.entityLength()) // 5 chars + 2 anchors
            assertEquals(5, rt.length) // text unchanged
            assertEquals("Hello", rt.text())

            val items = rt.allItems()
            val startAnchor = items[0] as RichTextItem.SpanAnchor
            val endAnchor = items[6] as RichTextItem.SpanAnchor

            assertEquals(SpanAnchorType.Start, startAnchor.type)
            assertEquals(SpanId("bold-1"), startAnchor.spanId)
            assertEquals(ExpandBehavior.Both, startAnchor.expand)

            assertEquals(SpanAnchorType.End, endAnchor.type)
            assertEquals(SpanId("bold-1"), endAnchor.spanId)
            assertEquals(ExpandBehavior.Both, endAnchor.expand)

            assertEquals(StylePayload("bold"), rt.getPayload(SpanId("bold-1")))
        }

        test("spansAt returns active anchors covering a character.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertChar(2, 'C')

            // Span over AB (0..2)
            rt.insertAnchorPair(SpanId("bold-1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            // Character at index 0 ('A') should be covered by bold-1
            val spans0 = rt.spansAt(0)
            assertEquals(1, spans0.size)
            assertEquals(SpanId("bold-1"), spans0[0].spanId)

            // Character at index 1 ('B') should be covered by bold-1
            val spans1 = rt.spansAt(1)
            assertEquals(1, spans1.size)

            // Character at index 2 ('C') should NOT be covered
            val spans2 = rt.spansAt(2)
            assertEquals(0, spans2.size)
        }

        test("deleteAnchorPair tombstones anchors and removes attributes while preserving text.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(SpanId("span1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            assertEquals(1, rt.spans().size)
            val removed = rt.deleteAnchorPair(SpanId("span1"))
            assertTrue(removed)

            assertEquals("AB", rt.text()) // Text topology intact
            assertEquals(0, rt.spans().size)
            assertEquals(null, rt.getPayload(SpanId("span1")))
        }

        test("overlapping spans are tracked independently.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertChar(2, 'C')

            // Span 1: AB (0..2)
            rt.insertAnchorPair(SpanId("s1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)
            // Span 2: BC (1..3)
            rt.insertAnchorPair(SpanId("s2"), 1, 3, StylePayload("italic"), ExpandBehavior.Both)

            val spansAt0 = rt.spansAt(0) // 'A': only s1
            assertEquals(1, spansAt0.size)
            assertEquals(SpanId("s1"), spansAt0[0].spanId)

            val spansAt1 = rt.spansAt(1) // 'B': both s1 and s2
            assertEquals(2, spansAt1.size)
            val spanIdsAt1 = spansAt1.map { it.spanId.value }.toSet()
            assertTrue(spanIdsAt1.contains("s1"))
            assertTrue(spanIdsAt1.contains("s2"))

            val spansAt2 = rt.spansAt(2) // 'C': only s2
            assertEquals(1, spansAt2.size)
            assertEquals(SpanId("s2"), spansAt2[0].spanId)
        }

        test("nested spans are tracked independently.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertChar(2, 'C')
            rt.insertChar(3, 'D')

            // Outer span: ABCD
            rt.insertAnchorPair(SpanId("outer"), 0, 4, StylePayload("bold"), ExpandBehavior.Both)
            // Inner span: BC
            rt.insertAnchorPair(SpanId("inner"), 1, 3, StylePayload("italic"), ExpandBehavior.Both)

            // Character at index 1 ('B') should be covered by both spans
            val spans = rt.spansAt(1)
            assertEquals(2, spans.size)
            val spanIds = spans.map { it.spanId.value }.toSet()
            assertTrue(spanIds.contains("outer"))
            assertTrue(spanIds.contains("inner"))
        }
    }

    testSuite("Boundary expansion rules") {
        test("formatting spans use ExpandBehavior.Both for natural expansion.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'i')
            rt.insertAnchorPair(SpanId("bold-1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            val items = rt.allItems()
            val anchor = items.filterIsInstance<RichTextItem.SpanAnchor>().first()
            assertEquals(ExpandBehavior.Both, anchor.expand)
        }

        test("entity annotations use ExpandBehavior.None for strict boundaries.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'L')
            rt.insertChar(1, 'D')
            rt.insertAnchorPair(SpanId("entity-1"), 0, 2, StylePayload("entity"), ExpandBehavior.None)

            val items = rt.allItems()
            val anchor = items.filterIsInstance<RichTextItem.SpanAnchor>().first()
            assertEquals(ExpandBehavior.None, anchor.expand)
        }

        test("characters typed at entity boundary stay outside the entity.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(SpanId("entity-1"), 0, 2, StylePayload("entity"), ExpandBehavior.None)

            // Type a character after the entity boundary
            rt.insertChar(2, 'C')

            // The entity span should still only cover AB, not ABC
            val spans = rt.spansAt(2) // 'C' at index 2
            assertEquals(0, spans.size) // C should NOT be inside the entity

            val spansAt0 = rt.spansAt(0) // 'A' at index 0
            assertEquals(1, spansAt0.size)
            assertEquals(SpanId("entity-1"), spansAt0[0].spanId)
        }
    }

    testSuite("Multi-peer convergence") {
        test("concurrent text insertions converge to identical state.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hi", then syncs to Peer B
            peerA.insertChar(0, 'H')
            peerA.insertChar(1, 'i')
            peerB.piece(peerA)

            // Now peers diverge (partition)
            peerA.insertChar(2, '!')
            peerB.insertChar(2, '?')

            // Heal partition: sync both directions
            peerB.piece(peerA)
            peerA.piece(peerB)

            // Both should converge to identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.length, peerB.length)
        }

        test("concurrent anchor insertions converge deterministically.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hello", then syncs to Peer B
            for (ch in "Hello") {
                peerA.insertChar(peerA.length, ch)
            }
            peerB.piece(peerA)

            // Peers diverge: concurrent anchor insertions
            peerA.insertAnchorPair(SpanId("bold-a"), 0, 2, StylePayload("bold"), ExpandBehavior.Both)
            peerB.insertAnchorPair(SpanId("italic-b"), 2, 5, StylePayload("italic"), ExpandBehavior.Both)

            // Sync both directions
            peerB.piece(peerA)
            peerA.piece(peerB)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())

            // Both should have the same entity length
            assertEquals(peerA.entityLength(), peerB.entityLength())
            assertEquals(2, peerA.spans().size)
            assertEquals(2, peerB.spans().size)
        }

        test("concurrent text editing and overlapping formatting changes converge without corrupted span boundaries.") {
            val peerA = RichText<QuiltedPayload>(replicaId = "peer-a")
            val peerB = RichText<QuiltedPayload>(replicaId = "peer-b")
            val peerC = RichText<QuiltedPayload>(replicaId = "peer-c")

            // Initial base: "Collaborative Editing"
            val base = "Collaborative Editing"
            for (ch in base) {
                peerA.insertChar(peerA.length, ch)
            }
            peerA.insertAnchorPair(SpanId("span-1"), 0, 13, QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both)
            peerB.piece(peerA)
            peerC.piece(peerA)

            // Peer A edits text inside span-1 and updates span-1 formatting
            peerA.insertChar(13, '!')
            peerA.updateSpanPayload(SpanId("span-1"), QuiltedPayload(tags = setOf("bold", "blue")))

            // Peer B concurrently edits text outside span-1 and adds overlapping span-2
            peerB.insertChar(peerB.length, '?')
            peerB.insertAnchorPair(SpanId("span-2"), 14, 21, QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None)

            // Peer C concurrently updates span-1 attributes and removes a character
            peerC.updateSpanPayload(SpanId("span-1"), QuiltedPayload(tags = setOf("bold", "underlined")))
            peerC.deleteChar(0)

            // Full mesh sync
            peerB.piece(peerA)
            peerC.piece(peerB)
            peerA.piece(peerC)
            peerB.piece(peerA)
            peerC.piece(peerB)

            // Convergence assertions
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerB.text(), peerC.text())
            assertEquals(peerA.currentState, peerB.currentState)
            assertEquals(peerB.currentState, peerC.currentState)

            // Formatting converged in companion SpanAttributeMap
            val span1Payload = peerA.getPayload(SpanId("span-1"))
            assertNotNull(span1Payload)
            assertTrue(span1Payload.tags.isNotEmpty())

            val span2Payload = peerA.getPayload(SpanId("span-2"))
            assertNotNull(span2Payload)
            assertEquals(setOf("italic"), span2Payload.tags)
        }

        test("partition and reconnection converges cleanly.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hi", then syncs to Peer B
            for (ch in "Hi") {
                peerA.insertChar(peerA.length, ch)
            }
            peerB.piece(peerA)

            // Partition happens: both peers perform extensive edits
            peerA.insertChar(2, ' ')
            peerA.insertChar(3, 'A')
            peerA.insertAnchorPair(SpanId("a-span"), 0, 4, StylePayload("a-style"), ExpandBehavior.Both)

            peerB.insertChar(2, ' ')
            peerB.insertChar(3, 'B')
            peerB.insertAnchorPair(SpanId("b-span"), 0, 4, StylePayload("b-style"), ExpandBehavior.Both)

            // Partition heals: exchange states
            peerA.piece(peerB)
            peerB.piece(peerA)

            // Both should have identical state
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.entityLength(), peerB.entityLength())
            assertEquals(peerA.currentState, peerB.currentState)
        }
    }

    testSuite("Wire serialization and deserialization") {
        test("round-trips empty sequence.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            val bytes = RichTextCrdt.encode(rt.currentState, StylePayload.serializer())
            assertTrue(bytes.isNotEmpty())

            val restoredState = RichTextCrdt.decode(bytes, StylePayload.serializer())
            val restored = RichText("peer1", restoredState)
            assertEquals("", restored.text())
            assertEquals(0, restored.entityLength())
            assertEquals(emptyList(), restored.allItems())
        }

        test("round-trips arbitrary sequence with interleaved insertions, concurrent deletions, span anchors, and attributes.") {
            val peerA = RichText<QuiltedPayload>(replicaId = "peer-a")
            val peerB = RichText<QuiltedPayload>(replicaId = "peer-b")

            // Base text: "Hello Beautiful World"
            for (ch in "Hello Beautiful World") {
                peerA.insertChar(peerA.length, ch)
            }

            // Add formatting span on "Hello" (0..5) and semantic entity span on "World" (16..21)
            peerA.insertAnchorPair(
                spanId = SpanId("span-greeting"),
                start = 0,
                end = 5,
                payload = QuiltedPayload(tags = setOf("style:bold"), label = "Greeting"),
                expand = ExpandBehavior.Both,
            )
            peerA.insertAnchorPair(
                spanId = SpanId("span-entity"),
                start = 16,
                end = 21,
                payload = QuiltedPayload(tags = setOf("entity:Concept"), label = "WorldEntity"),
                expand = ExpandBehavior.None,
            )

            // Replicate base state to peerB
            peerB.piece(peerA)

            // Interleaved concurrent edits:
            // Peer A removes "Beautiful " (from index 6 to 15) and appends "!"
            for (i in 0 until 10) {
                peerA.deleteChar(6)
            }
            peerA.insertChar(peerA.length, '!')

            // Peer B concurrently edits: inserts "Cruel " at index 6 and tombstones the greeting span
            for ((idx, ch) in "Cruel ".withIndex()) {
                peerB.insertChar(6 + idx, ch)
            }
            peerB.deleteAnchorPair(SpanId("span-greeting"))

            // Merge both peers
            peerA.piece(peerB)
            peerB.piece(peerA)

            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.allItems(), peerB.allItems())

            // Serialize Peer A's complex rich text state to binary CBOR
            val bytes = RichTextCrdt.encode(peerA.currentState, QuiltedPayload.serializer())
            assertTrue(bytes.isNotEmpty())

            // Decode from bytes and reconstruct a fresh RichText instance
            val restored = RichText("peer-c", RichTextCrdt.decode(bytes, QuiltedPayload.serializer()))

            // Verify visible character output is identical
            assertEquals(peerA.text(), restored.text())
            assertEquals(peerA.length, restored.length)

            // Verify exact internal sequence topology including span anchors and tombstones
            assertEquals(peerA.entityLength(), restored.entityLength())
            assertEquals(peerA.allItems(), restored.allItems())
            assertEquals(peerA.currentState, restored.currentState)

            // Verify span anchors retain exact provenance and metadata
            val originalAnchors = peerA.allItems().filterIsInstance<RichTextItem.SpanAnchor>()
            val restoredAnchors = restored.allItems().filterIsInstance<RichTextItem.SpanAnchor>()
            assertEquals(originalAnchors.size, restoredAnchors.size)
            for (i in originalAnchors.indices) {
                assertEquals(originalAnchors[i].spanId, restoredAnchors[i].spanId)
                assertEquals(originalAnchors[i].type, restoredAnchors[i].type)
                assertEquals(originalAnchors[i].expand, restoredAnchors[i].expand)
            }

            assertEquals(peerA.getPayload(SpanId("span-entity")), restored.getPayload(SpanId("span-entity")))
        }

        test("encodes and decodes discrete FugueOp mutations on RichTextItem.") {
            val emptySeq = Fugue.empty<RichTextItem>()

            // Generate an insert Text operation
            val (seqWithText, insertTextOp) = emptySeq.insertAt(
                ReplicaId("peer1"),
                0,
                RichTextItem.Text('Z'),
            )
            val encodedTextOp = RichTextCrdt.encodeOp(insertTextOp)
            assertTrue(encodedTextOp.isNotEmpty())

            val decodedTextOp = RichTextCrdt.decodeOp(encodedTextOp)
            assertEquals(insertTextOp, decodedTextOp)

            // Generate an insert Anchor operation on seqWithText
            val (_, insertAnchorOp) = seqWithText.insertAt(
                ReplicaId("peer1"),
                1,
                RichTextItem.SpanAnchor(SpanId("span-op"), SpanAnchorType.Start, ExpandBehavior.Both),
            )
            val encodedAnchorOp = RichTextCrdt.encodeOp(insertAnchorOp)
            assertTrue(encodedAnchorOp.isNotEmpty())

            val decodedAnchorOp = RichTextCrdt.decodeOp(encodedAnchorOp)
            assertEquals(insertAnchorOp, decodedAnchorOp)

            // Apply decoded operations to a fresh sequence
            val rtTarget = RichText<StylePayload>(replicaId = "peer2")
            assertTrue(rtTarget.apply(decodedTextOp))
            assertEquals("Z", rtTarget.text())
            assertTrue(rtTarget.apply(decodedAnchorOp))
            assertEquals(2, rtTarget.entityLength())
        }
    }

    testSuite("Single-peer undo/redo and keystroke coalescing for rich text") {
        test("undoing typing removes inserted characters.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'i')
            assertEquals("Hi", rt.text())
            assertTrue(rt.undo())
            assertEquals("", rt.text())
            assertTrue(rt.redo())
            assertEquals("Hi", rt.text())
        }

        test("undoing deletion revives deleted character.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.flushActiveGroup()
            rt.deleteChar(0)
            assertEquals("B", rt.text())
            assertTrue(rt.undo())
            assertEquals("AB", rt.text())
        }
    }

    testSuite("Topological text inversion and multi-peer deletion tracking") {
        test("multi-peer simulation: Peer A types hello, Peer B deletes ll concurrently while Peer A types world, Peer B undos -> hello world converges deterministically.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            for (ch in "hello") {
                peerA.insertChar(peerA.length, ch)
            }
            peerB.piece(peerA)
            assertEquals("hello", peerB.text())

            // Peer B deletes "ll"
            peerB.deleteChar(2) // removes first 'l'
            peerB.deleteChar(2) // removes second 'l'
            assertEquals("heo", peerB.text())

            // Concurrently, Peer A types " world"
            for (ch in " world") {
                peerA.insertChar(peerA.length, ch)
            }
            assertEquals("hello world", peerA.text())

            // Exchange updates
            peerA.piece(peerB)
            peerB.piece(peerA)
            assertEquals("heo world", peerA.text())
            assertEquals("heo world", peerB.text())

            // Peer B undos deletion
            assertTrue(peerB.undo())
            assertEquals("hello world", peerB.text())

            // Sync undeletion to Peer A
            peerA.piece(peerB)
            assertEquals("hello world", peerA.text())
            assertEquals("hello world", peerB.text())
        }

        test("concurrent deletions from multiple peers require all peers to undo before character revives.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            peerA.insertChar(0, 'X')
            peerB.piece(peerA)

            // Both peers delete 'X' concurrently
            peerA.deleteChar(0)
            peerB.deleteChar(0)

            peerA.piece(peerB)
            peerB.piece(peerA)
            assertEquals("", peerA.text())
            assertEquals("", peerB.text())

            // Peer A undos deletion — but Peer B's deletion is still active
            assertTrue(peerA.undo())
            assertEquals("", peerA.text()) // still deleted because Peer B deletingPeers contains peer-b

            peerB.piece(peerA)
            assertEquals("", peerB.text())

            // Now Peer B also undos deletion
            assertTrue(peerB.undo())
            assertEquals("X", peerB.text())

            peerA.piece(peerB)
            assertEquals("X", peerA.text())
        }

        test("undoing edit inverts only local peer actions leaving concurrent typing in same paragraph intact.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            for (ch in "The brown fox") {
                peerA.insertChar(peerA.length, ch)
            }
            peerB.piece(peerA)

            // Peer A inserts "quick " at index 4 ("The quick brown fox")
            for ((idx, ch) in "quick ".withIndex()) {
                peerA.insertChar(4 + idx, ch)
            }

            // Peer B concurrently inserts " jumps" at the end ("The brown fox jumps")
            for (ch in " jumps") {
                peerB.insertChar(peerB.length, ch)
            }

            // Sync
            peerA.piece(peerB)
            peerB.piece(peerA)
            assertEquals("The quick brown fox jumps", peerA.text())
            assertEquals("The quick brown fox jumps", peerB.text())

            // Peer A undos the insertion of "quick "
            assertTrue(peerA.undo())
            assertEquals("The brown fox jumps", peerA.text())

            // Sync to Peer B
            peerB.piece(peerA)
            assertEquals("The brown fox jumps", peerB.text())
        }
    }

    testSuite("Paired anchor inversion for style and linked data spans") {
        test("undoing an applied style tombstones both StartAnchor and EndAnchor while leaving enclosed text visible and intact.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "Hello World") {
                rt.insertChar(rt.length, ch)
            }

            rt.insertAnchorPair(
                spanId = SpanId("bold-1"),
                start = 0,
                end = 5,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            assertEquals(1, rt.spans().size)
            assertEquals(1, rt.spansAt(0).size)
            assertEquals("Hello World", rt.text())

            // Undo the formatting
            assertTrue(rt.undo())

            // Text remains completely intact
            assertEquals("Hello World", rt.text())
            assertEquals(11, rt.length)
            // Spans are removed
            assertEquals(0, rt.spans().size)
            assertEquals(0, rt.spansAt(0).size)

            // Redo revives the anchor pair
            assertTrue(rt.redo())
            assertEquals("Hello World", rt.text())
            assertEquals(1, rt.spans().size)
            assertEquals(SpanId("bold-1"), rt.spans()[0].spanId)
            assertEquals(1, rt.spansAt(0).size)
        }

        test("undoing formatting preserves concurrent co-author formatting and typing.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            for (ch in "Collaborative Document") {
                peerA.insertChar(peerA.length, ch)
            }
            peerB.piece(peerA)

            // Peer A applies bold to "Collaborative" (0..13)
            peerA.insertAnchorPair(SpanId("bold-a"), 0, 13, StylePayload("bold"), ExpandBehavior.Both)

            // Peer B concurrently applies italic to "Document" (14..22)
            peerB.insertAnchorPair(SpanId("italic-b"), 14, 22, StylePayload("italic"), ExpandBehavior.Both)

            // Sync
            peerA.piece(peerB)
            peerB.piece(peerA)
            assertEquals(2, peerA.spans().size)
            assertEquals(2, peerB.spans().size)

            // Peer A undos bold-a
            assertTrue(peerA.undo())
            assertEquals(1, peerA.spans().size)
            assertEquals(SpanId("italic-b"), peerA.spans()[0].spanId)

            // Sync to Peer B: Peer A's bold is removed, Peer B's italic remains
            peerB.piece(peerA)
            assertEquals(1, peerB.spans().size)
            assertEquals(SpanId("italic-b"), peerB.spans()[0].spanId)
            assertEquals("Collaborative Document", peerB.text())
        }
    }

    testSuite("Issue 04: Pure Character-Coordinate API, Peritext Boundary Expansion, and Undo Fix") {
        test("character-coordinate queries and properties.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            assertEquals("", rt.text())
            assertEquals(0, rt.length)

            rt.insertChar(0, 'H')
            rt.insertChar(1, 'i')

            assertEquals("Hi", rt.text())
            assertEquals(2, rt.length)

            // Add span around "Hi" (0..2)
            rt.insertAnchorPair(
                spanId = SpanId("s1"),
                start = 0,
                end = 2,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            // Length and character coordinates remain 2 despite internal anchors
            assertEquals("Hi", rt.text())
            assertEquals(2, rt.length)

            val spans = rt.spans()
            assertEquals(1, spans.size)
            val span = spans.first()
            assertEquals(SpanId("s1"), span.spanId)
            assertEquals(0, span.start)
            assertEquals(2, span.end)
            assertEquals(StylePayload("bold"), span.payload)
            assertEquals(ExpandBehavior.Both, span.expand)

            assertEquals(1, rt.spansAt(0).size)
            assertEquals(1, rt.spansAt(1).size)
            assertEquals(0, rt.spansAt(2).size) // spansAt checks start <= index < end
            assertEquals(span, rt.span(SpanId("s1")))
        }

        test("Peritext ExpandBehavior: ExpandBehavior.Both expands at both boundaries (Start and End).") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "ABCD") {
                rt.insertChar(rt.length, ch)
            }
            // Span around "BC" (1..3) with Both
            rt.insertAnchorPair(SpanId("span-both"), 1, 3, StylePayload("bold"), ExpandBehavior.Both)

            // Typing at start boundary (index 1) expands the span
            rt.insertChar(1, 'x') // "AxBCD" -> span now covers "xBC" (1..4)
            val spanAfterStart = rt.span(SpanId("span-both"))
            assertNotNull(spanAfterStart)
            assertEquals(1, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)
            assertEquals("AxBCD", rt.text())

            // Typing at end boundary (index 4) expands the span
            rt.insertChar(4, 'y') // "AxBCyD" -> span now covers "xBCy" (1..5)
            val spanAfterEnd = rt.span(SpanId("span-both"))
            assertNotNull(spanAfterEnd)
            assertEquals(1, spanAfterEnd.start)
            assertEquals(5, spanAfterEnd.end)
            assertEquals("AxBCyD", rt.text())
        }

        test("Peritext ExpandBehavior: ExpandBehavior.None does not expand at either boundary.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "ABCD") {
                rt.insertChar(rt.length, ch)
            }
            // Span around "BC" (1..3) with None
            rt.insertAnchorPair(SpanId("span-none"), 1, 3, StylePayload("entity"), ExpandBehavior.None)

            // Typing at start boundary (index 1) does NOT expand (shifts span to 2..4)
            rt.insertChar(1, 'x') // "AxBCD" -> span still covers "BC" (2..4)
            val spanAfterStart = rt.span(SpanId("span-none"))
            assertNotNull(spanAfterStart)
            assertEquals(2, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)
            assertEquals("AxBCD", rt.text())

            // Typing at end boundary (index 4) does NOT expand (span remains 2..4)
            rt.insertChar(4, 'y') // "AxBCyD" -> span still covers "BC" (2..4)
            val spanAfterEnd = rt.span(SpanId("span-none"))
            assertNotNull(spanAfterEnd)
            assertEquals(2, spanAfterEnd.start)
            assertEquals(4, spanAfterEnd.end)
            assertEquals("AxBCyD", rt.text())
        }

        test("Peritext ExpandBehavior: ExpandBehavior.Before expands only at start boundary.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "ABCD") {
                rt.insertChar(rt.length, ch)
            }
            // Span around "BC" (1..3) with Before
            rt.insertAnchorPair(SpanId("span-before"), 1, 3, StylePayload("prefix"), ExpandBehavior.Before)

            // Typing at start boundary (index 1) expands (1..4)
            rt.insertChar(1, 'x') // "AxBCD"
            val spanAfterStart = rt.span(SpanId("span-before"))
            assertNotNull(spanAfterStart)
            assertEquals(1, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)

            // Typing at end boundary (index 4) does NOT expand (remains 1..4)
            rt.insertChar(4, 'y') // "AxBCyD"
            val spanAfterEnd = rt.span(SpanId("span-before"))
            assertNotNull(spanAfterEnd)
            assertEquals(1, spanAfterEnd.start)
            assertEquals(4, spanAfterEnd.end)
            assertEquals("AxBCyD", rt.text())
        }

        test("Peritext ExpandBehavior: ExpandBehavior.After expands only at end boundary.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "ABCD") {
                rt.insertChar(rt.length, ch)
            }
            // Span around "BC" (1..3) with After
            rt.insertAnchorPair(SpanId("span-after"), 1, 3, StylePayload("postfix"), ExpandBehavior.After)

            // Typing at start boundary (index 1) does NOT expand (shifts to 2..4)
            rt.insertChar(1, 'x') // "AxBCD"
            val spanAfterStart = rt.span(SpanId("span-after"))
            assertNotNull(spanAfterStart)
            assertEquals(2, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)

            // Typing at end boundary (index 4) expands (becomes 2..5)
            rt.insertChar(4, 'y') // "AxBCyD"
            val spanAfterEnd = rt.span(SpanId("span-after"))
            assertNotNull(spanAfterEnd)
            assertEquals(2, spanAfterEnd.start)
            assertEquals(5, spanAfterEnd.end)
            assertEquals("AxBCyD", rt.text())
        }

        test("Peritext ExpandBehavior at document boundary index 0.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "World") {
                rt.insertChar(rt.length, ch)
            }
            // Span at document start (0..5) with ExpandBehavior.Both
            rt.insertAnchorPair(SpanId("span-zero-both"), 0, 5, StylePayload("bold"), ExpandBehavior.Both)

            // Typing at index 0 expands span to include new char
            rt.insertChar(0, 'A')
            val spanBoth = rt.span(SpanId("span-zero-both"))
            assertNotNull(spanBoth)
            assertEquals(0, spanBoth.start)
            assertEquals(6, spanBoth.end)

            // Now test with ExpandBehavior.None at index 0
            val rtNone = RichText<StylePayload>(replicaId = "peer2")
            for (ch in "World") {
                rtNone.insertChar(rtNone.length, ch)
            }
            rtNone.insertAnchorPair(SpanId("span-zero-none"), 0, 5, StylePayload("entity"), ExpandBehavior.None)

            // Typing at index 0 does NOT expand span (shifts span to 1..6)
            rtNone.insertChar(0, 'A')
            val spanNone = rtNone.span(SpanId("span-zero-none"))
            assertNotNull(spanNone)
            assertEquals(1, spanNone.start)
            assertEquals(6, spanNone.end)
        }

        test("spans() gracefully filters unpaired, deleted, or inverted anchors during partial delivery.") {
            val crdt = RichTextCrdt.empty<NoBlock, StylePayload>()

            // 1. Unpaired: only StartAnchor present
            val (crdt1, _, _) = crdt.insertChar(ReplicaId("peer1"), 0, 'A')
            val (seqWithStart, _) = crdt1.baseSequence.insertAt(
                ReplicaId("peer1"),
                0,
                RichTextItem.SpanAnchor(SpanId("unpaired-start"), SpanAnchorType.Start, ExpandBehavior.Both),
            )
            val (attrMap, _) = crdt1.spanAttributes.put(SpanId("unpaired-start"), StylePayload("test"))
            val crdtUnpairedStart = RichTextCrdt<NoBlock, StylePayload>(
                baseSequence = seqWithStart,
                attributes = attrMap,
                deletions = crdt1.deletions,
            )

            // Rope spans ignores unpaired start
            val ropeUnpaired = BTreeRichTextRope.fromCrdt(crdtUnpairedStart)
            assertEquals(0, ropeUnpaired.spans.size)
            assertNull(ropeUnpaired.spanById(SpanId("unpaired-start")))

            // 2. Normal pair
            val crdtWithPair = crdt1.insertAnchorPair(
                replicaId = ReplicaId("peer1"),
                spanId = SpanId("pair-1"),
                startEntityIndex = 0,
                endEntityIndex = 1,
                payload = StylePayload("normal"),
                expand = ExpandBehavior.Both,
            ).state

            val ropeWithPair = BTreeRichTextRope.fromCrdt(crdtWithPair)
            assertEquals(1, ropeWithPair.spans.size)
            assertNotNull(ropeWithPair.spanById(SpanId("pair-1")))

            // 3. Delete the anchor pair
            val crdtDeleted = crdtWithPair.deleteAnchorPair(ReplicaId("peer1"), SpanId("pair-1")).state
            val ropeDeleted = BTreeRichTextRope.fromCrdt(crdtDeleted)
            assertEquals(0, ropeDeleted.spans.size)
            assertNull(ropeDeleted.spanById(SpanId("pair-1")))
        }

        test("deleteChar and local undo/redo with preceding Paired Anchors.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "Hello World") {
                rt.insertChar(rt.length, ch)
            }

            // Insert span around "Hello" (0..5)
            rt.insertAnchorPair(SpanId("span-hello"), 0, 5, StylePayload("bold"), ExpandBehavior.Both)

            // Insert span around "World" (6..11)
            rt.insertAnchorPair(SpanId("span-world"), 6, 11, StylePayload("italic"), ExpandBehavior.Both)

            assertEquals("Hello World", rt.text())
            assertEquals(11, rt.length)

            // Remove character 'W' at index 6 (immediately preceded by space and span-world start anchor)
            rt.deleteChar(6)
            assertEquals("Hello orld", rt.text())
            assertEquals(10, rt.length)

            // Undo restores 'W' at exact position
            assertTrue(rt.undo())
            assertEquals("Hello World", rt.text())
            assertEquals(11, rt.length)
            assertEquals('W', rt.text()[6])

            // Redo re-deletes 'W'
            assertTrue(rt.redo())
            assertEquals("Hello orld", rt.text())
            assertEquals(10, rt.length)

            // Undo again restores 'W'
            assertTrue(rt.undo())
            assertEquals("Hello World", rt.text())
        }
    }

    testSuite("Causal Compaction, Paired-Anchor Attribute Purging, and Semilattice Invariants") {
        test("RichTextCrdt.causalDots() and causalFloor() delegate strictly to Fugue baseSequence.") {
            val peerA = ReplicaId("peer-a")
            var crdt = RichTextCrdt.empty<NoBlock, StylePayload>()

            val r1 = crdt.insertChar(peerA, 0, 'H')
            crdt = r1.state
            val idH = r1.value
            crdt = crdt.insertChar(peerA, 1, 'i').state
            crdt = crdt.insertAnchorPair(peerA, SpanId("s1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both).state

            assertEquals(crdt.baseSequence.causalDots(), crdt.causalDots())
            assertEquals(crdt.baseSequence.causalFloor(), crdt.causalFloor())

            // Deletion does not contaminate causal dots/floor
            crdt = crdt.deleteAnchorPair(peerA, SpanId("s1")).state
            crdt = crdt.deleteById(peerA, idH).state

            assertEquals(crdt.baseSequence.causalDots(), crdt.causalDots())
            assertEquals(crdt.baseSequence.causalFloor(), crdt.causalFloor())
        }

        test("RichTextCrdt.compact emits minimal FugueOp.Compact delta and purges ReversibleDeletions.") {
            val peerA = ReplicaId("peer-a")
            val insRes = RichTextCrdt.empty<NoBlock, StylePayload>().insertText(peerA, 0, "Hello World!")
            var crdt = insRes.state
            val ids = insRes.value

            assertEquals("Hello World!", crdt.text())
            assertEquals(12, crdt.length)
            assertEquals(12, crdt.baseSequence.size)

            // Delete " World!" (indices 5..<12) -> leaving "Hello"
            for (i in 5 until 12) {
                crdt = crdt.deleteById(peerA, ids[i]).state
            }
            assertEquals("Hello", crdt.text())
            assertEquals(5, crdt.length)
            assertEquals(12, crdt.baseSequence.size)
            assertEquals(7, crdt.allDeletedIds().size)

            val vector = VersionVector(mapOf(peerA to 100L))
            val (compacted, patch) = crdt.compact(vector, vector, vector)
            assertNotNull(compacted)
            assertNotNull(patch)

            // Delta patch contains only FugueOp.Compact
            val compactOps = patch.delta.baseSequence.operations().filterIsInstance<FugueOp.Compact>().toList()
            assertTrue(compactOps.isNotEmpty())
            assertTrue(patch.delta.deletions.records.isEmpty())
            assertTrue(patch.delta.spanAttributes.isEmpty())

            // Compacted state has purged tombstones and cleared ReversibleDeletions for compacted elements
            assertEquals("Hello", compacted.text())
            assertEquals(5, compacted.length)
            assertEquals(5, compacted.baseSequence.size)
            assertTrue(compacted.deletions.records.isEmpty())
        }

        test("Compaction purges BlockAttributeMap and SpanAttributeMap entries when blocks and paired anchors are compacted.") {
            val peerA = ReplicaId("peer-a")
            var crdt = RichTextCrdt.empty<MdBlock, StylePayload>()

            crdt = crdt.insertText(peerA, 0, "Hello Beautiful World!").state
            crdt = crdt.insertAnchorPair(peerA, SpanId("span-beautiful"), 6, 15, StylePayload("beautiful"), ExpandBehavior.Both).state

            // Also insert a block break at the end and update HEAD block attributes
            val headAttr = MdBlock.heading(1, lamport = 1L, replicaId = peerA)
            crdt = crdt.updateBlock(BlockId.HEAD, headAttr).state
            val splitRes = crdt.insertBlockBreak(
                peerA,
                crdt.entityCount,
                MdBlock.paragraph(lamport = 2L, replicaId = peerA),
            )
            crdt = splitRes.state
            val splitBlockId = splitRes.value

            assertEquals(1, BTreeRichTextRope.fromCrdt(crdt, MdBlock.DEFAULT).spans.size)
            assertNotNull(crdt.spanAttributes[SpanId("span-beautiful")])
            assertNotNull(crdt.blockAttributes[splitBlockId])
            assertNotNull(crdt.blockAttributes[BlockId.HEAD])

            // Delete the anchor pair and the split block break
            crdt = crdt.deleteAnchorPair(peerA, SpanId("span-beautiful")).state
            crdt = crdt.deleteBlockBreak(peerA, splitBlockId).state
            assertEquals(0, BTreeRichTextRope.fromCrdt(crdt, MdBlock.DEFAULT).spans.size)
            // Attributes still present before compaction
            assertNotNull(crdt.spanAttributes[SpanId("span-beautiful")])
            assertNotNull(crdt.blockAttributes[splitBlockId])

            // Compact when stable
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compacted, patch) = crdt.compact(vector, vector, vector)
            assertNotNull(compacted)
            assertNotNull(patch)

            // After compaction, both anchors and the deleted block break are purged; HEAD block attribute remains
            assertTrue(compacted.spanAttributes.isEmpty())
            assertNull(compacted.spanAttributes[SpanId("span-beautiful")])
            assertNull(compacted.blockAttributes[splitBlockId])
            assertEquals(headAttr, compacted.blockAttributes[BlockId.HEAD])
        }

        test("Uncompacted deleted elements and spans remain in baseSequence and remain undoable.") {
            val session = RichText<StylePayload>(replicaId = "peer-a")

            for (ch in "StableUnstable") {
                session.insertChar(session.length, ch)
            }
            session.insertAnchorPair(SpanId("span-unstable"), 6, 14, StylePayload("volatile"), ExpandBehavior.Both)
            session.flushActiveGroup()

            assertEquals(1, session.spans().size)

            // Delete "Unstable" and the span inside a transaction
            session.transact {
                session.deleteAnchorPair(SpanId("span-unstable"))
                for (i in 0 until 8) {
                    session.deleteChar(6)
                }
            }
            session.flushActiveGroup()
            assertEquals("Stable", session.text())
            assertEquals(0, session.spans().size)

            // Undo restores text and span
            assertTrue(session.undo())
            assertEquals("StableUnstable", session.text())
            assertEquals(1, session.spans().size)
            assertNotNull(session.span(SpanId("span-unstable")))

            // Redo re-deletes
            assertTrue(session.redo())
            assertEquals("Stable", session.text())
            assertEquals(0, session.spans().size)
        }

        test("Compacted peer and uncompacted peer satisfy commutativity, associativity, and idempotence.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            val insRes = RichTextCrdt.empty<MdBlock, StylePayload>().insertText(peerA, 0, "CompactedText")
            var docA = insRes.state
            val charIds = insRes.value
            docA = docA.insertAnchorPair(peerA, SpanId("span-text"), 9, 13, StylePayload("text-style"), ExpandBehavior.Both).state
            val splitRes = docA.insertBlockBreak(peerA, docA.entityCount, MdBlock.heading(2, lamport = 5L, replicaId = peerA))
            docA = splitRes.state
            val splitBlockId = splitRes.value

            // Peer B starts from the same uncompacted state before deletions
            var docB = docA

            // Peer A deletes block break, span, and "Text", then compacts
            docA = docA.deleteBlockBreak(peerA, splitBlockId).state
            docA = docA.deleteAnchorPair(peerA, SpanId("span-text")).state
            for (i in 9 until 13) {
                docA = docA.deleteById(peerA, charIds[i]).state
            }
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedA, _) = docA.compact(vector, vector, vector)
            assertNotNull(compactedA)

            // Peer B deletes the same items without compacting
            docB = docB.deleteBlockBreak(peerB, splitBlockId).state
            docB = docB.deleteAnchorPair(peerB, SpanId("span-text")).state
            for (i in 9 until 13) {
                docB = docB.deleteById(peerB, charIds[i]).state
            }

            // Commutativity: a.piece(b) == b.piece(a)
            val mergedAB = compactedA.piece(docB)
            val mergedBA = docB.piece(compactedA)
            assertEquals(mergedAB.text(), mergedBA.text())
            assertEquals(mergedAB.baseSequence, mergedBA.baseSequence)
            assertEquals(mergedAB.blockAttributes, mergedBA.blockAttributes)
            assertEquals(mergedAB.spanAttributes, mergedBA.spanAttributes)
            assertEquals(mergedAB.deletions, mergedBA.deletions)
            assertEquals(mergedAB, mergedBA)

            // Idempotence: a.piece(a) == a
            assertEquals(compactedA, compactedA.piece(compactedA))

            // Associativity: (a.piece(b)).piece(c) == a.piece(b.piece(c))
            var docC = RichTextCrdt.empty<MdBlock, StylePayload>()
            docC = docC.insertChar(peerB, 0, 'Z').state
            val assoc1 = (compactedA.piece(docB)).piece(docC)
            val assoc2 = compactedA.piece(docB.piece(docC))
            assertEquals(assoc1, assoc2)
        }

        test("RichTextGcCoordinator reactively compacts RichTextCrdt state including blockAttributes and spanAttributes.") {
            val peerA = ReplicaId("peer-a")
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val insRes = RichTextCrdt.empty<MdBlock, StylePayload>().insertText(peerA, 0, "Hello World")
                var crdt = insRes.state
                val ids = insRes.value
                val splitRes = crdt.insertBlockBreak(peerA, crdt.entityCount, MdBlock.heading(2, lamport = 1L, replicaId = peerA))
                crdt = splitRes.state
                val splitBlockId = splitRes.value
                crdt = crdt.deleteBlockBreak(peerA, splitBlockId).state
                for (i in 5 until 11) {
                    crdt = crdt.deleteById(peerA, ids[i]).state
                }

                val stable = VersionVector(mapOf(peerA to 50L))
                val (compacted, compactionPatch) = crdt.compact(CutFrontier(stable, stable), stable)
                assertNotNull(compactionPatch)

                assertEquals(5, compacted.baseSequence.size)
                assertEquals("Hello", compacted.text())
                assertNull(compactionPatch.delta.blockAttributes[splitBlockId])
            } finally {
                testJob.cancel()
            }
        }
    }

    testSuite("Transactional RichTextEditor and Block/Span Undo/Redo") {
        test("supports block and span mutations with undo and redo.") {
            val doc = RichText<MdBlock, QuiltedPayload>(
                replicaId = "peer-editor",
                defaultBlockAttributes = MdBlock.DEFAULT,
            )

            // 1. Insert text and split into Heading + Paragraph
            var secondBlockId: BlockId = BlockId.HEAD
            doc.edit {
                insert(0, "TitleBody")
                updateBlock(BlockId.HEAD, MdBlock.heading(1))
                secondBlockId = splitBlock(5, MdBlock.paragraph())
            }

            assertEquals("Title\nBody", doc.text())
            assertEquals(2, doc.currentView.blockCount)
            assertEquals(MdBlockKind.Heading(1), doc.blockByIndex(0).attributes.kind)
            assertEquals("Title", doc.currentView.text(doc.blockByIndex(0).charRange))
            assertEquals(secondBlockId, doc.blockByIndex(1).id)
            assertEquals(MdBlockKind.Paragraph, doc.blockByIndex(1).attributes.kind)
            assertEquals("Body", doc.currentView.text(doc.blockByIndex(1).charRange))

            // 2. Update block 1 to Heading(2), then undo and redo UPDATE_BLOCK
            doc.edit {
                updateBlock(secondBlockId, MdBlock.heading(2))
            }
            assertEquals(MdBlockKind.Heading(2), doc.blockById(secondBlockId)?.attributes?.kind)

            assertTrue(doc.undo())
            assertEquals(MdBlockKind.Paragraph, doc.blockById(secondBlockId)?.attributes?.kind)

            assertTrue(doc.redo())
            assertEquals(MdBlockKind.Heading(2), doc.blockById(secondBlockId)?.attributes?.kind)

            // 3. Add span, updateSpan, then undo and redo UPDATE_SPAN
            val spanId = SpanId("span-body")
            doc.edit {
                addSpan(6..<10, QuiltedPayload(tags = setOf("bold"), label = "v1"), ExpandBehavior.Both, spanId)
            }
            assertEquals(setOf("bold"), doc.spanById(spanId)?.payload?.tags)
            assertEquals("v1", doc.spanById(spanId)?.payload?.label)

            doc.edit {
                updateSpan(spanId, QuiltedPayload(tags = setOf("italic"), label = "v2"))
            }
            assertEquals(setOf("bold", "italic"), doc.spanById(spanId)?.payload?.tags)
            assertEquals("v1", doc.spanById(spanId)?.payload?.label)

            // Undo UPDATE_SPAN restores previousSpanAttributes
            assertTrue(doc.undo())
            assertEquals(setOf("bold"), doc.spanById(spanId)?.payload?.tags)
            assertEquals("v1", doc.spanById(spanId)?.payload?.label)

            // Redo UPDATE_SPAN reapplies newSpanAttributes
            assertTrue(doc.redo())
            assertEquals(setOf("bold", "italic"), doc.spanById(spanId)?.payload?.tags)

            // 4. Join block 1 back into block 0, then undo and redo JOIN_BLOCK
            doc.edit {
                assertTrue(joinBlock(secondBlockId))
            }
            assertEquals("TitleBody", doc.text())
            assertEquals(1, doc.currentView.blockCount)
            assertNull(doc.blockById(secondBlockId))

            assertTrue(doc.undo())
            assertEquals("Title\nBody", doc.text())
            assertEquals(2, doc.currentView.blockCount)
            assertEquals(MdBlockKind.Heading(2), doc.blockById(secondBlockId)?.attributes?.kind)

            assertTrue(doc.redo())
            assertEquals("TitleBody", doc.text())
            assertEquals(1, doc.currentView.blockCount)
        }

        test("re-parents contiguous trailing continuation blocks on splitBlock and undoes atomically.") {
            val wQuote = WrapperId("quote-shared")
            val wItem1 = WrapperId("list-item-1")
            val wItem2 = WrapperId("list-item-2")
            val wItemOther = WrapperId("list-item-other")

            val item1Attrs = MdBlock.paragraph(
                wrappers = listOf(
                    MdBlockWrapper.Blockquote(wQuote),
                    MdBlockWrapper.ListItem(id = wItem1, kind = MdListKind.Bullet),
                ),
            )
            val otherItemAttrs = MdBlock.paragraph(
                wrappers = listOf(
                    MdBlockWrapper.Blockquote(wQuote),
                    MdBlockWrapper.ListItem(id = wItemOther, kind = MdListKind.Bullet),
                ),
            )

            val doc = RichText<MdBlock, StylePayload>(
                replicaId = "peer-split",
                defaultBlockAttributes = MdBlock.DEFAULT,
            )

            // Create 4 blocks:
            // Block 0 (HEAD): "Para 1a" with wItem1
            // Block 1 (b1):   "Para 1b" with wItem1 (continuation of wItem1)
            // Block 2 (b2):   "Para 1c" with wItem1 (continuation of wItem1)
            // Block 3 (b3):   "Para 2"  with wItemOther (separate list item)
            var b1: BlockId = BlockId.HEAD
            var b2: BlockId = BlockId.HEAD
            var b3: BlockId = BlockId.HEAD
            doc.edit {
                insert(0, "Para 1a")
                updateBlock(BlockId.HEAD, item1Attrs)
                b1 = splitBlock(length, item1Attrs)
                insert(length, "Para 1b")
                b2 = splitBlock(length, item1Attrs)
                insert(length, "Para 1c")
                b3 = splitBlock(length, otherItemAttrs)
                insert(length, "Para 2")
            }

            assertEquals(4, doc.currentView.blockCount)
            assertEquals(wItem1, doc.blockByIndex(0).attributes.wrappers[1].id)
            assertEquals(wItem1, doc.blockByIndex(1).attributes.wrappers[1].id)
            assertEquals(wItem1, doc.blockByIndex(2).attributes.wrappers[1].id)
            assertEquals(wItemOther, doc.blockByIndex(3).attributes.wrappers[1].id)

            // Split Block 0 ("Para 1a") at index 4 ("Para| 1a") with new list item wrapper wItem2
            val newBlockAttrs = MdBlock.paragraph(
                wrappers = listOf(
                    MdBlockWrapper.Blockquote(wQuote),
                    MdBlockWrapper.ListItem(id = wItem2, kind = MdListKind.Bullet),
                ),
            )
            val splitId = doc.edit {
                splitBlock(4, newBlockAttrs)
            }

            // Now there are 5 blocks:
            // Block 0 (HEAD): "Para" -> wItem1
            // Block 1 (splitId): " 1a" -> wItem2
            // Block 2 (b1): "Para 1b" -> re-parented to wItem2!
            // Block 3 (b2): "Para 1c" -> re-parented to wItem2!
            // Block 4 (b3): "Para 2" -> remains wItemOther!
            assertEquals(5, doc.currentView.blockCount)
            assertEquals(wItem1, doc.blockById(BlockId.HEAD)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem2, doc.blockById(splitId)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem2, doc.blockById(b1)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem2, doc.blockById(b2)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItemOther, doc.blockById(b3)?.attributes?.wrappers?.get(1)?.id)
            // Outer blockquote wrapper wQuote is untouched across all blocks
            for (b in doc.blocks) {
                assertEquals(wQuote, b.attributes.wrappers[0].id)
            }

            // Verify WrapperProjection sees Block 1 opening wItem2 and Blocks 2 & 3 continuing wItem2
            val projected = WrapperProjection.project(doc.blocks.map { it.attributes })
            assertTrue(projected[0].opensContainerAt(1))
            assertTrue(projected[1].opensContainerAt(1))
            assertTrue(projected[2].continuesContainerAt(1))
            assertTrue(projected[3].continuesContainerAt(1))
            assertTrue(projected[4].opensContainerAt(1))

            // Undo the split: atomically removes the new block AND restores b1 and b2 back to wItem1!
            assertTrue(doc.undo())
            assertEquals(4, doc.currentView.blockCount)
            assertEquals(wItem1, doc.blockById(BlockId.HEAD)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem1, doc.blockById(b1)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem1, doc.blockById(b2)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItemOther, doc.blockById(b3)?.attributes?.wrappers?.get(1)?.id)

            // Redo the split: atomically restores splitId and re-parents b1 and b2 to wItem2!
            assertTrue(doc.redo())
            assertEquals(5, doc.currentView.blockCount)
            assertEquals(wItem2, doc.blockById(splitId)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem2, doc.blockById(b1)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItem2, doc.blockById(b2)?.attributes?.wrappers?.get(1)?.id)
            assertEquals(wItemOther, doc.blockById(b3)?.attributes?.wrappers?.get(1)?.id)
        }

        test("short-circuits trailing rebinding when wrapper hierarchies are unchanged and preserves nested wrapper continuity across splits and joins.") {
            val wQuote = WrapperId("quote-nest")
            val wCallout = WrapperId("callout-nest")
            val wItem1 = WrapperId("item-1-nest")
            val wItem2 = WrapperId("item-2-nest")
            val wItem3 = WrapperId("item-3-nest")

            val nestedWrappers1 = listOf(
                MdBlockWrapper.Blockquote(wQuote),
                MdBlockWrapper.Callout(wCallout, MdCalloutKind.Note),
                MdBlockWrapper.ListItem(id = wItem1, kind = MdListKind.Ordered, ordinal = 1),
            )
            val nestedWrappers2 = listOf(
                MdBlockWrapper.Blockquote(wQuote),
                MdBlockWrapper.Callout(wCallout, MdCalloutKind.Note),
                MdBlockWrapper.ListItem(id = wItem2, kind = MdListKind.Ordered, ordinal = 2),
            )
            val nestedWrappers3 = listOf(
                MdBlockWrapper.Blockquote(wQuote),
                MdBlockWrapper.Callout(wCallout, MdCalloutKind.Note),
                MdBlockWrapper.ListItem(id = wItem3, kind = MdListKind.Ordered, ordinal = 3),
            )

            val doc = RichText<MdBlock, StylePayload>(
                replicaId = "peer-nested",
                defaultBlockAttributes = MdBlock.DEFAULT,
            )

            // 1. Build document with 4 blocks: b0, b1, b2 in item1, b3 in item3
            var b1: BlockId = BlockId.HEAD
            var b2: BlockId = BlockId.HEAD
            var b3: BlockId = BlockId.HEAD

            doc.edit {
                insert(0, "Item 1 Line A")
                updateBlock(BlockId.HEAD, MdBlock.paragraph(wrappers = nestedWrappers1))
                // Append at end of document with identical wrappers (short-circuits rebinding)
                b1 = splitBlock(length, MdBlock.paragraph(wrappers = nestedWrappers1))
                insert(length, "Item 1 Line B")
                b2 = splitBlock(length, MdBlock.paragraph(wrappers = nestedWrappers1))
                insert(length, "Item 1 Line C")
                b3 = splitBlock(length, MdBlock.paragraph(wrappers = nestedWrappers3))
                insert(length, "Item 3 Line A")
            }

            assertEquals(4, doc.currentView.blockCount)

            // 2. Split b0 in middle ("Item 1| Line A") with nestedWrappers2 (splits item1 into item2)
            val splitBlockId = doc.edit {
                splitBlock(6, MdBlock.paragraph(wrappers = nestedWrappers2))
            }

            // Invariants:
            // Block 0 (HEAD): Item 1
            // Block 1 (splitBlockId): Item 2
            // Block 2 (b1): rebound to Item 2
            // Block 3 (b2): rebound to Item 2
            // Block 4 (b3): remains Item 3
            // Outer Quote and Callout are unchanged across all 5 blocks
            assertEquals(5, doc.currentView.blockCount)
            for (i in 0 until 5) {
                val blk = doc.blockByIndex(i)
                assertEquals(wQuote, blk.attributes.wrappers[0].id)
                assertEquals(wCallout, blk.attributes.wrappers[1].id)
            }
            assertEquals(wItem1, doc.blockById(BlockId.HEAD)?.attributes?.wrappers?.get(2)?.id)
            assertEquals(wItem2, doc.blockById(splitBlockId)?.attributes?.wrappers?.get(2)?.id)
            assertEquals(wItem2, doc.blockById(b1)?.attributes?.wrappers?.get(2)?.id)
            assertEquals(wItem2, doc.blockById(b2)?.attributes?.wrappers?.get(2)?.id)
            assertEquals(wItem3, doc.blockById(b3)?.attributes?.wrappers?.get(2)?.id)

            // 3. Join back splitBlockId
            val joinSuccess = doc.edit {
                joinBlock(splitBlockId)
            }
            assertTrue(joinSuccess)
            assertEquals(4, doc.currentView.blockCount)
            assertEquals("Item 1 Line A\nItem 1 Line B\nItem 1 Line C\nItem 3 Line A", doc.text())
        }

        test("splits and appends without re-scanning when wrapper depths or contents are empty.") {
            val doc = RichText<MdBlock, StylePayload>(
                replicaId = "peer-plain",
                defaultBlockAttributes = MdBlock.DEFAULT,
            )
            val plain = MdBlock.paragraph()

            doc.edit {
                insert(0, "Line 1")
                splitBlock(length, plain)
                insert(length, "Line 2")
                splitBlock(length, plain)
                insert(length, "Line 3")
                // Split in middle of Line 2
                splitBlock(10, plain)
            }

            assertEquals(4, doc.currentView.blockCount)
            for (b in doc.blocks) {
                assertTrue(b.attributes.wrappers.isEmpty())
            }
        }

        test("coalesces single-character typing within 750ms and groups multi-op edits atomically.") {
            var fakeTime = 1000L
            val doc = RichText<MdBlock, StylePayload>(
                replicaId = ReplicaId("peer-coalesce"),
                defaultBlockAttributes = MdBlock.DEFAULT,
                clock = { fakeTime },
            )

            // Single-character typing within 750ms window coalesces into 1 group
            doc.edit { insert(0, "a") }
            fakeTime += 100L
            doc.edit { insert(1, "b") }
            fakeTime += 100L
            doc.edit { insert(2, "c") }
            assertEquals("abc", doc.text())
            assertEquals(1, doc.undoStackDepth())

            // Wait > 750ms -> new group
            fakeTime += 800L
            doc.edit { insert(3, "d") }
            assertEquals(2, doc.undoStackDepth())

            // Multi-operation edit lambda forms a single atomic group
            doc.edit {
                insert(4, "ef")
                addSpan(0..<6, StylePayload("bold"), ExpandBehavior.Both, SpanId("s-all"))
                updateBlock(BlockId.HEAD, MdBlock.heading(1))
            }
            assertEquals(3, doc.undoStackDepth())
            assertEquals("abcdef", doc.text())
            assertEquals(1, doc.spans().size)
            assertEquals(MdBlockKind.Heading(1), doc.blockByIndex(0).attributes.kind)

            // Undo the atomic multi-op group in one step
            assertTrue(doc.undo())
            assertEquals("abcd", doc.text())
            assertEquals(0, doc.spans().size)
            assertEquals(MdBlockKind.Paragraph, doc.blockByIndex(0).attributes.kind)

            // Redo the atomic multi-op group in one step
            assertTrue(doc.redo())
            assertEquals("abcdef", doc.text())
            assertEquals(1, doc.spans().size)
            assertEquals(MdBlockKind.Heading(1), doc.blockByIndex(0).attributes.kind)
        }

        test("RichText.undo() and RichText.redo() after causal compaction filter compacted IDs cleanly and undo/redo active entities.") {
            val peerA = ReplicaId("peer-a")
            val doc = RichText<MdBlock, StylePayload>(
                replicaId = peerA,
                defaultBlockAttributes = MdBlock.DEFAULT,
            )

            // Step 1: Insert "Hello"
            doc.edit(coalesce = false) { insert(0, "Hello") }

            // Step 2: Insert a new block with "World" and a span
            val spanId = SpanId("span-world")
            doc.edit(coalesce = false) {
                splitBlock(5, MdBlock.paragraph())
                insert(6, "World")
                addSpan(6 until 11, StylePayload("bold"), ExpandBehavior.Both, spanId)
            }
            assertEquals(2, doc.currentView.blockCount)
            assertEquals(1, doc.currentView.spans.size)

            // Step 3: Delete the block break and "World", and remove the span
            doc.edit(coalesce = false) {
                removeSpan(spanId)
                delete(5 until 11)
            }
            assertEquals(1, doc.currentView.blockCount)
            assertEquals(0, doc.currentView.spans.size)
            assertEquals("Hello", doc.currentView.text())

            // Compact stable deletions
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedCrdt, _) = doc.currentState.compact(vector, vector, vector)
            assertNotNull(compactedCrdt)
            doc.piece(compactedCrdt)
            assertEquals("Hello", doc.currentView.text())

            // Step 4: Insert " Lava"
            doc.edit(coalesce = false) { insert(5, " Lava") }
            assertEquals("Hello Lava", doc.currentView.text())

            // Undo Step 4 (active non-compacted " Lava"):
            assertTrue(doc.undo())
            assertEquals("Hello", doc.currentView.text())

            // Undo Step 3 (deletion of span and "\nWorld", compacted):
            // Compacted IDs are filtered out cleanly without throwing
            assertTrue(doc.undo())
            assertEquals("Hello", doc.currentView.text())

            // Undo Step 2 (insertion of span and "\nWorld", compacted):
            // Compacted IDs are filtered out cleanly without throwing
            assertTrue(doc.undo())
            assertEquals("Hello", doc.currentView.text())

            // Undo Step 1 (insertion of "Hello", active non-compacted):
            assertTrue(doc.undo())
            assertEquals("", doc.currentView.text())

            // Redo Step 1:
            assertTrue(doc.redo())
            assertEquals("Hello", doc.currentView.text())
        }
    }
}
