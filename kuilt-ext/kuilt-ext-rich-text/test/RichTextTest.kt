package us.tractat.kuilt.ext.richtext

import de.infix.testBalloon.framework.core.testSuite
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

        test("SpanAttributeMap merges per-key values via T.piece.") {
            val m1 = SpanAttributeMap(mapOf(SpanId("s1") to QuiltedPayload(tags = setOf("bold"))))
            val m2 = SpanAttributeMap(mapOf(SpanId("s1") to QuiltedPayload(tags = setOf("italic"))))
            val m3 = SpanAttributeMap(mapOf(SpanId("s2") to QuiltedPayload(tags = setOf("underline"))))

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

        test("RichTextSpan satisfies semilattice invariants.") {
            val s1 = RichTextSpan(SpanId("span1"), QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both, lamport = 1L, peerId = "peer1")
            val s2 = RichTextSpan(SpanId("span1"), QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None, lamport = 2L, peerId = "peer2")
            val s3 = RichTextSpan(SpanId("span1"), QuiltedPayload(tags = setOf("underline")), ExpandBehavior.Both, lamport = 3L, peerId = "peer3")

            // Idempotence
            assertEquals(s1, s1.piece(s1))

            // Commutativity
            assertEquals(s1.piece(s2), s2.piece(s1))

            // Associativity
            assertEquals((s1.piece(s2)).piece(s3), s1.piece(s2.piece(s3)))
        }

        test("RichTextCrdt satisfies semilattice invariants.") {
            val rt1 = RichText<QuiltedPayload>(replicaId = "peer1")
            rt1.insertChar(0, 'A')
            rt1.insertAnchorPair("s1", 0, 1, QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both)

            val rt2 = RichText<QuiltedPayload>(replicaId = "peer2")
            rt2.insertChar(0, 'B')
            rt2.insertAnchorPair("s2", 0, 1, QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None)

            val rt3 = RichText<QuiltedPayload>(replicaId = "peer3")
            rt3.insertChar(0, 'C')
            rt3.insertAnchorPair("s3", 0, 1, QuiltedPayload(tags = setOf("underline")), ExpandBehavior.Both)

            val state1 = rt1.state
            val state2 = rt2.state
            val state3 = rt3.state

            // Idempotence
            assertEquals(state1, state1.piece(state1))

            // Commutativity
            assertEquals(state1.piece(state2), state2.piece(state1))

            // Associativity
            assertEquals((state1.piece(state2)).piece(state3), state1.piece(state2.piece(state3)))
        }

        test("RichTextCrdt peerDeletions satisfies semilattice invariants under concurrent deletions.") {
            val rt1 = RichText<QuiltedPayload>(replicaId = "peer1")
            rt1.insertChar(0, 'X')
            val id = rt1.state.sequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>().first().id

            val rt2 = RichText<QuiltedPayload>(replicaId = "peer2")
            rt2.piece(rt1.state)

            val rt3 = RichText<QuiltedPayload>(replicaId = "peer3")
            rt3.piece(rt1.state)

            // Peer 1 deletes X
            rt1.deleteText(id, "peer1")
            // Peer 2 deletes X
            rt2.deleteText(id, "peer2")
            // Peer 3 deletes and undeletes X
            rt3.deleteText(id, "peer3")
            rt3.undeleteText(id, "peer3")

            val s1 = rt1.state
            val s2 = rt2.state
            val s3 = rt3.state

            // Commutativity of states with peerDeletions
            assertEquals(s1.piece(s2), s2.piece(s1))
            assertEquals(s2.piece(s3), s3.piece(s2))

            // Associativity of states with peerDeletions
            assertEquals((s1.piece(s2)).piece(s3), s1.piece(s2.piece(s3)))

            // Both peer1 and peer2 deleting peers are preserved
            val merged = (s1.piece(s2)).piece(s3)
            assertEquals(setOf("peer1", "peer2"), merged.deletingPeers(id))
            assertTrue(merged.isDeleted(id))
        }

        test("updateAnchorPayload updates companion SpanAttributeMap without tombstoning or re-inserting anchors in Fugue.") {
            val rt = RichText<QuiltedPayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(
                spanId = "s1",
                startUnicode = 0,
                endUnicode = 2,
                payload = QuiltedPayload(tags = setOf("bold")),
                expand = ExpandBehavior.None,
            )

            val itemsBefore = rt.allItems()
            val sequenceSizeBefore = rt.entityLength()

            // Update formatting attributes
            val success = rt.updateAnchorPayload("s1", QuiltedPayload(tags = setOf("italic")))
            assertTrue(success)

            val itemsAfter = rt.allItems()
            val sequenceSizeAfter = rt.entityLength()

            // Sequence topology and Fugue items remain identical — no removals or re-insertions
            assertEquals(sequenceSizeBefore, sequenceSizeAfter)
            assertEquals(itemsBefore, itemsAfter)

            // Companion SpanAttributeMap updated with merged payload
            val updatedPayload = rt.getPayload("s1")
            assertNotNull(updatedPayload)
            assertEquals(setOf("bold", "italic"), updatedPayload.tags)
        }

        test("updateAnchorPayload returns false for unknown span.") {
            val rt = RichText<QuiltedPayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            val result = rt.updateAnchorPayload("nonexistent", QuiltedPayload())
            assertFalse(result)
        }

        test("concurrent anchor payload updates converge via Quilted.piece without duplicate span markers.") {
            val peerA = RichText<QuiltedPayload>(replicaId = "peer-a")
            val peerB = RichText<QuiltedPayload>(replicaId = "peer-b")

            // Shared base
            for (ch in "Hello") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerA.insertAnchorPair("s1", 0, 5, QuiltedPayload(tags = setOf("base")), ExpandBehavior.None)
            peerB.piece(peerA)

            val initialAnchorCount = peerA.allItems().count { it is RichTextItem.Anchor }
            assertEquals(2, initialAnchorCount)

            // Partition: concurrent payload updates
            peerA.updateAnchorPayload("s1", QuiltedPayload(tags = setOf("base", "fromA")))
            peerB.updateAnchorPayload("s1", QuiltedPayload(tags = setOf("base", "fromB")))

            // Heal partition
            peerB.piece(peerA)
            peerA.piece(peerB)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())

            // No duplicate anchors created in Fugue sequence
            val finalAnchorCountA = peerA.allItems().count { it is RichTextItem.Anchor }
            val finalAnchorCountB = peerB.allItems().count { it is RichTextItem.Anchor }
            assertEquals(2, finalAnchorCountA)
            assertEquals(2, finalAnchorCountB)

            // Both peers converge on lattice-merged anchor payload
            val spansA = peerA.getSpans()
            val spansB = peerB.getSpans()
            assertEquals(1, spansA.size)
            assertEquals(1, spansB.size)
            assertEquals(spansA[0].payload, spansB[0].payload)
            assertEquals(setOf("base", "fromA", "fromB"), spansA[0].payload.tags)
            assertEquals(setOf("base", "fromA", "fromB"), spansB[0].payload.tags)
        }
    }

    testSuite("RichTextCrdt pure CRDT delta-mutator methods") {
        test("RichTextCrdt mutators return RichTextEditResult satisfying delta homomorphism.") {
            val replica = ReplicaId("peer1")
            var state = RichTextCrdt.empty<QuiltedPayload>()

            // Insert characters
            val res1 = state.insertChar(replica, 0, 'H')
            assertEquals(state.piece(res1.patch.delta), res1.state)
            val res2 = res1.state.insertChar(replica, 1, 'i')
            assertEquals(res1.state.piece(res2.patch.delta), res2.state)
            state = res2.state
            val id1 = res1.value

            assertEquals("Hi", state.text())
            assertEquals(2, state.length())
            assertEquals(2, state.entityLength())

            // Insert anchor pair
            val res3 = state.insertAnchorPair(
                replicaId = replica,
                spanId = SpanId("s1"),
                startIndex = 0,
                endIndex = 2,
                payload = QuiltedPayload(tags = setOf("bold")),
            )
            assertEquals(state.piece(res3.patch.delta), res3.state)
            state = res3.state
            val anchorIds = res3.value

            assertEquals(1, state.getSpans().size)
            assertEquals("Hi", state.text())

            // Remove character
            val res4 = state.removeChar(replica, 0)
            assertEquals(state.piece(res4.patch.delta), res4.state)
            state = res4.state

            assertEquals(id1, res4.value)
            assertEquals("i", state.text())
            assertEquals(1, state.length())

            // Undelete character
            val res5 = state.undeleteText(replica, id1)
            assertEquals(state.piece(res5.patch.delta), res5.state)
            assertTrue(res5.value)
            state = res5.state

            assertEquals("Hi", state.text())
            assertEquals(2, state.length())

            // Delete anchor pair
            val res6 = state.deleteAnchorPair(replica, SpanId("s1"))
            assertEquals(state.piece(res6.patch.delta), res6.state)
            assertTrue(res6.value)
            state = res6.state

            assertEquals(0, state.getSpans().size)
            assertEquals("Hi", state.text())

            // Revive anchor pair
            val res7 = state.reviveAnchorPair(replica, SpanId("s1"), QuiltedPayload(tags = setOf("italic")))
            assertEquals(state.piece(res7.patch.delta), res7.state)
            assertTrue(res7.value)
            state = res7.state

            assertEquals(1, state.getSpans().size)
            assertEquals(setOf("bold", "italic"), state.getPayload(SpanId("s1"))?.tags)
        }
    }

    testSuite("Basic text operations") {
        test("starts empty with zero length.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            assertEquals("", rt.text())
            assertEquals(0, rt.unicodeLength())
            assertEquals(0, rt.entityLength())
        }

        test("inserts characters and returns correct text.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'i')

            assertEquals("Hi", rt.text())
            assertEquals(2, rt.unicodeLength())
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

            rt.removeChar(1) // remove 'b'
            assertEquals("ac", rt.text())
            assertEquals(2, rt.unicodeLength())
        }

        test("removeAt returns null for out-of-bounds index.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'x')
            val result = rt.removeChar(5)
            assertEquals(null, result)
        }

        test("deleting character and inserting does not misplace characters.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'a')
            rt.insertChar(1, 'b')
            rt.insertChar(2, 'c')
            assertEquals("abc", rt.text())

            rt.removeChar(1)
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
            rt.insertAnchorPair("s-bold", 0, 2, StylePayload("bold"))

            // Go inside the word at index 2 ("he|llo") and insert "abc" -> "heabcllo"
            rt.insertChar(2, 'a')
            rt.insertChar(3, 'b')
            rt.insertChar(4, 'c')
            assertEquals("heabcllo", rt.text())

            // Backspace 'c' at index 4 and 'b' at index 3
            rt.removeChar(4)
            assertEquals("heabllo", rt.text())

            rt.removeChar(3)
            assertEquals("heallo", rt.text())

            rt.removeChar(2)
            assertEquals("hello", rt.text())
        }
    }

    testSuite("Dual coordinate indexing") {
        test("unicode index excludes anchors from count.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair("span1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            assertEquals(2, rt.unicodeLength()) // 'A', 'B'
            assertEquals(4, rt.entityLength()) // StartAnchor, 'A', 'B', EndAnchor
        }

        test("unicodeToEntityIndex maps visible positions correctly around anchors.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            // Insert anchor around AB: [Start, 'A', 'B', End]
            rt.insertAnchorPair("span1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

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
            rt.insertAnchorPair("span1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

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

            val (startId, endId) = rt.insertAnchorPair(
                spanId = "bold-1",
                startUnicode = 0,
                endUnicode = 5,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            assertNotNull(startId)
            assertNotNull(endId)
            assertEquals(7, rt.entityLength()) // 5 chars + 2 anchors
            assertEquals(5, rt.unicodeLength()) // text unchanged
            assertEquals("Hello", rt.text())

            val items = rt.allItems()
            val startAnchor = items[0] as RichTextItem.Anchor
            val endAnchor = items[6] as RichTextItem.Anchor

            assertEquals(AnchorType.Start, startAnchor.type)
            assertEquals(SpanId("bold-1"), startAnchor.spanId)
            assertEquals(ExpandBehavior.Both, startAnchor.expand)

            assertEquals(AnchorType.End, endAnchor.type)
            assertEquals(SpanId("bold-1"), endAnchor.spanId)
            assertEquals(ExpandBehavior.Both, endAnchor.expand)

            assertEquals(StylePayload("bold"), rt.getPayload("bold-1"))
        }

        test("spansAt returns active anchors covering a character.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertChar(2, 'C')

            // Span over AB (0..2)
            rt.insertAnchorPair("bold-1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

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

        test("removeAnchorPair tombstones anchors and removes attributes while preserving text.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair("span1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            assertEquals(1, rt.getSpans().size)
            val removed = rt.removeAnchorPair("span1")
            assertTrue(removed)

            assertEquals("AB", rt.text()) // Text topology intact
            assertEquals(0, rt.getSpans().size)
            assertEquals(null, rt.getPayload("span1"))
        }

        test("overlapping spans are tracked independently.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertChar(2, 'C')

            // Span 1: AB (0..2)
            rt.insertAnchorPair("s1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)
            // Span 2: BC (1..3)
            rt.insertAnchorPair("s2", 1, 3, StylePayload("italic"), ExpandBehavior.Both)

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
            rt.insertAnchorPair("outer", 0, 4, StylePayload("bold"), ExpandBehavior.Both)
            // Inner span: BC
            rt.insertAnchorPair("inner", 1, 3, StylePayload("italic"), ExpandBehavior.Both)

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
            rt.insertAnchorPair("bold-1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            val items = rt.allItems()
            val anchor = items.filterIsInstance<RichTextItem.Anchor>().first()
            assertEquals(ExpandBehavior.Both, anchor.expand)
        }

        test("entity annotations use ExpandBehavior.None for strict boundaries.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'L')
            rt.insertChar(1, 'D')
            rt.insertAnchorPair("entity-1", 0, 2, StylePayload("entity"), ExpandBehavior.None)

            val items = rt.allItems()
            val anchor = items.filterIsInstance<RichTextItem.Anchor>().first()
            assertEquals(ExpandBehavior.None, anchor.expand)
        }

        test("characters typed at entity boundary stay outside the entity.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair("entity-1", 0, 2, StylePayload("entity"), ExpandBehavior.None)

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
            assertEquals(peerA.unicodeLength(), peerB.unicodeLength())
        }

        test("concurrent anchor insertions converge deterministically.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hello", then syncs to Peer B
            for (ch in "Hello") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.piece(peerA)

            // Peers diverge: concurrent anchor insertions
            peerA.insertAnchorPair("bold-a", 0, 2, StylePayload("bold"), ExpandBehavior.Both)
            peerB.insertAnchorPair("italic-b", 2, 5, StylePayload("italic"), ExpandBehavior.Both)

            // Sync both directions
            peerB.piece(peerA)
            peerA.piece(peerB)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())

            // Both should have the same entity length
            assertEquals(peerA.entityLength(), peerB.entityLength())
            assertEquals(2, peerA.getSpans().size)
            assertEquals(2, peerB.getSpans().size)
        }

        test("concurrent text editing and overlapping formatting changes converge without corrupted span boundaries.") {
            val peerA = RichText<QuiltedPayload>(replicaId = "peer-a")
            val peerB = RichText<QuiltedPayload>(replicaId = "peer-b")
            val peerC = RichText<QuiltedPayload>(replicaId = "peer-c")

            // Initial base: "Collaborative Editing"
            val base = "Collaborative Editing"
            for (ch in base) {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerA.insertAnchorPair("span-1", 0, 13, QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both)
            peerB.piece(peerA)
            peerC.piece(peerA)

            // Peer A edits text inside span-1 and updates span-1 formatting
            peerA.insertChar(13, '!')
            peerA.updateAnchorPayload("span-1", QuiltedPayload(tags = setOf("bold", "blue")))

            // Peer B concurrently edits text outside span-1 and adds overlapping span-2
            peerB.insertChar(peerB.unicodeLength(), '?')
            peerB.insertAnchorPair("span-2", 14, 21, QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None)

            // Peer C concurrently updates span-1 attributes and removes a character
            peerC.updateAnchorPayload("span-1", QuiltedPayload(tags = setOf("bold", "underlined")))
            peerC.removeChar(0)

            // Full mesh sync
            peerB.piece(peerA)
            peerC.piece(peerB)
            peerA.piece(peerC)
            peerB.piece(peerA)
            peerC.piece(peerB)

            // Convergence assertions
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerB.text(), peerC.text())
            assertEquals(peerA.state, peerB.state)
            assertEquals(peerB.state, peerC.state)

            // Formatting converged in companion SpanAttributeMap
            val span1Payload = peerA.getPayload("span-1")
            assertNotNull(span1Payload)
            assertTrue(span1Payload.tags.isNotEmpty())

            val span2Payload = peerA.getPayload("span-2")
            assertNotNull(span2Payload)
            assertEquals(setOf("italic"), span2Payload.tags)
        }

        test("partition and reconnection converges cleanly.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hi", then syncs to Peer B
            for (ch in "Hi") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.piece(peerA)

            // Partition happens: both peers perform extensive edits
            peerA.insertChar(2, ' ')
            peerA.insertChar(3, 'A')
            peerA.insertAnchorPair("a-span", 0, 4, StylePayload("a-style"), ExpandBehavior.Both)

            peerB.insertChar(2, ' ')
            peerB.insertChar(3, 'B')
            peerB.insertAnchorPair("b-span", 0, 4, StylePayload("b-style"), ExpandBehavior.Both)

            // Partition heals: exchange states
            peerA.piece(peerB)
            peerB.piece(peerA)

            // Both should have identical state
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.entityLength(), peerB.entityLength())
            assertEquals(peerA.state, peerB.state)
        }
    }

    testSuite("Wire serialization and deserialization") {
        test("round-trips empty sequence.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            val bytes = rt.encode(StylePayload.serializer())
            assertTrue(bytes.isNotEmpty())

            val restoredState = RichText.decode(bytes, StylePayload.serializer())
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
                peerA.insertChar(peerA.unicodeLength(), ch)
            }

            // Add formatting span on "Hello" (0..5) and semantic entity span on "World" (16..21)
            peerA.insertAnchorPair(
                spanId = "span-greeting",
                startUnicode = 0,
                endUnicode = 5,
                payload = QuiltedPayload(tags = setOf("style:bold"), label = "Greeting"),
                expand = ExpandBehavior.Both,
            )
            peerA.insertAnchorPair(
                spanId = "span-entity",
                startUnicode = 16,
                endUnicode = 21,
                payload = QuiltedPayload(tags = setOf("entity:Concept"), label = "WorldEntity"),
                expand = ExpandBehavior.None,
            )

            // Replicate base state to peerB
            peerB.piece(peerA)

            // Interleaved concurrent edits:
            // Peer A removes "Beautiful " (from index 6 to 15) and appends "!"
            for (i in 0 until 10) {
                peerA.removeChar(6)
            }
            peerA.insertChar(peerA.unicodeLength(), '!')

            // Peer B concurrently edits: inserts "Cruel " at index 6 and tombstones the greeting span
            for ((idx, ch) in "Cruel ".withIndex()) {
                peerB.insertChar(6 + idx, ch)
            }
            peerB.removeAnchorPair("span-greeting")

            // Merge both peers
            peerA.piece(peerB)
            peerB.piece(peerA)

            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.allItems(), peerB.allItems())

            // Serialize Peer A's complex rich text state to binary CBOR
            val bytes = peerA.encode(QuiltedPayload.serializer())
            assertTrue(bytes.isNotEmpty())

            // Decode from bytes and reconstruct a fresh RichText instance
            val restored = RichText.fromBytes("peer-c", bytes, QuiltedPayload.serializer())

            // Verify visible character output is identical
            assertEquals(peerA.text(), restored.text())
            assertEquals(peerA.unicodeLength(), restored.unicodeLength())

            // Verify exact internal sequence topology including span anchors and tombstones
            assertEquals(peerA.entityLength(), restored.entityLength())
            assertEquals(peerA.allItems(), restored.allItems())
            assertEquals(peerA.state, restored.state)

            // Verify span anchors retain exact provenance and metadata
            val originalAnchors = peerA.allItems().filterIsInstance<RichTextItem.Anchor>()
            val restoredAnchors = restored.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(originalAnchors.size, restoredAnchors.size)
            for (i in originalAnchors.indices) {
                assertEquals(originalAnchors[i].spanId, restoredAnchors[i].spanId)
                assertEquals(originalAnchors[i].type, restoredAnchors[i].type)
                assertEquals(originalAnchors[i].expand, restoredAnchors[i].expand)
            }

            assertEquals(peerA.getPayload("span-entity"), restored.getPayload("span-entity"))
        }

        test("encodes and decodes discrete FugueOp mutations on RichTextItem.") {
            val emptySeq = Fugue.empty<RichTextItem>()

            // Generate an insert Text operation
            val (seqWithText, insertTextOp) = emptySeq.insertAt(
                ReplicaId("peer1"),
                0,
                RichTextItem.Text('Z'),
            )
            val encodedTextOp = RichText.encodeOp(insertTextOp)
            assertTrue(encodedTextOp.isNotEmpty())

            val decodedTextOp = RichText.decodeOp(encodedTextOp)
            assertEquals(insertTextOp, decodedTextOp)

            // Generate an insert Anchor operation on seqWithText
            val (_, insertAnchorOp) = seqWithText.insertAt(
                ReplicaId("peer1"),
                1,
                RichTextItem.Anchor(SpanId("span-op"), AnchorType.Start, ExpandBehavior.Both),
            )
            val encodedAnchorOp = RichText.encodeOp(insertAnchorOp)
            assertTrue(encodedAnchorOp.isNotEmpty())

            val decodedAnchorOp = RichText.decodeOp(encodedAnchorOp)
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
            rt.removeChar(0)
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
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.piece(peerA)
            assertEquals("hello", peerB.text())

            // Peer B deletes "ll"
            peerB.removeChar(2) // removes first 'l'
            peerB.removeChar(2) // removes second 'l'
            assertEquals("heo", peerB.text())

            // Concurrently, Peer A types " world"
            for (ch in " world") {
                peerA.insertChar(peerA.unicodeLength(), ch)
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
            peerA.removeChar(0)
            peerB.removeChar(0)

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
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.piece(peerA)

            // Peer A inserts "quick " at index 4 ("The quick brown fox")
            for ((idx, ch) in "quick ".withIndex()) {
                peerA.insertChar(4 + idx, ch)
            }

            // Peer B concurrently inserts " jumps" at the end ("The brown fox jumps")
            for (ch in " jumps") {
                peerB.insertChar(peerB.unicodeLength(), ch)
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
                rt.insertChar(rt.unicodeLength(), ch)
            }

            rt.insertAnchorPair(
                spanId = "bold-1",
                startUnicode = 0,
                endUnicode = 5,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            assertEquals(1, rt.getSpans().size)
            assertEquals(1, rt.spansAt(0).size)
            assertEquals("Hello World", rt.text())

            // Undo the formatting
            assertTrue(rt.undo())

            // Text remains completely intact
            assertEquals("Hello World", rt.text())
            assertEquals(11, rt.unicodeLength())
            // Spans are removed
            assertEquals(0, rt.getSpans().size)
            assertEquals(0, rt.spansAt(0).size)

            // Redo revives the anchor pair
            assertTrue(rt.redo())
            assertEquals("Hello World", rt.text())
            assertEquals(1, rt.getSpans().size)
            assertEquals(SpanId("bold-1"), rt.getSpans()[0].spanId)
            assertEquals(1, rt.spansAt(0).size)
        }

        test("undoing formatting preserves concurrent co-author formatting and typing.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            for (ch in "Collaborative Document") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.piece(peerA)

            // Peer A applies bold to "Collaborative" (0..13)
            peerA.insertAnchorPair("bold-a", 0, 13, StylePayload("bold"), ExpandBehavior.Both)

            // Peer B concurrently applies italic to "Document" (14..22)
            peerB.insertAnchorPair("italic-b", 14, 22, StylePayload("italic"), ExpandBehavior.Both)

            // Sync
            peerA.piece(peerB)
            peerB.piece(peerA)
            assertEquals(2, peerA.getSpans().size)
            assertEquals(2, peerB.getSpans().size)

            // Peer A undos bold-a
            assertTrue(peerA.undo())
            assertEquals(1, peerA.getSpans().size)
            assertEquals(SpanId("italic-b"), peerA.getSpans()[0].spanId)

            // Sync to Peer B: Peer A's bold is removed, Peer B's italic remains
            peerB.piece(peerA)
            assertEquals(1, peerB.getSpans().size)
            assertEquals(SpanId("italic-b"), peerB.getSpans()[0].spanId)
            assertEquals("Collaborative Document", peerB.text())
        }
    }

    testSuite("Issue 04: Pure Character-Coordinate API, Peritext Boundary Expansion, and Undo Fix") {
        test("character-coordinate queries and properties.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            assertEquals("", rt.text())
            assertEquals(0, rt.length)
            assertEquals(0, rt.length())

            val idH = rt.insertChar(0, 'H')
            val idI = rt.insertChar(1, 'i')

            assertEquals("Hi", rt.text())
            assertEquals(2, rt.length)
            assertEquals(2, rt.length())

            assertEquals(idH, rt.charIdAt(0))
            assertEquals(idI, rt.charIdAt(1))
            assertEquals(0, rt.indexOf(idH))
            assertEquals(1, rt.indexOf(idI))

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
            assertEquals(0, rt.indexOf(idH))
            assertEquals(1, rt.indexOf(idI))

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
            assertEquals(span, rt.span("s1"))
        }

        test("Peritext ExpandBehavior: ExpandBehavior.Both expands at both boundaries (Start and End).") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "ABCD") {
                rt.insertChar(rt.length, ch)
            }
            // Span around "BC" (1..3) with Both
            rt.insertAnchorPair("span-both", 1, 3, StylePayload("bold"), ExpandBehavior.Both)

            // Typing at start boundary (index 1) expands the span
            rt.insertChar(1, 'x') // "AxBCD" -> span now covers "xBC" (1..4)
            val spanAfterStart = rt.span("span-both")
            assertNotNull(spanAfterStart)
            assertEquals(1, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)
            assertEquals("AxBCD", rt.text())

            // Typing at end boundary (index 4) expands the span
            rt.insertChar(4, 'y') // "AxBCyD" -> span now covers "xBCy" (1..5)
            val spanAfterEnd = rt.span("span-both")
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
            rt.insertAnchorPair("span-none", 1, 3, StylePayload("entity"), ExpandBehavior.None)

            // Typing at start boundary (index 1) does NOT expand (shifts span to 2..4)
            rt.insertChar(1, 'x') // "AxBCD" -> span still covers "BC" (2..4)
            val spanAfterStart = rt.span("span-none")
            assertNotNull(spanAfterStart)
            assertEquals(2, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)
            assertEquals("AxBCD", rt.text())

            // Typing at end boundary (index 4) does NOT expand (span remains 2..4)
            rt.insertChar(4, 'y') // "AxBCyD" -> span still covers "BC" (2..4)
            val spanAfterEnd = rt.span("span-none")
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
            rt.insertAnchorPair("span-before", 1, 3, StylePayload("prefix"), ExpandBehavior.Before)

            // Typing at start boundary (index 1) expands (1..4)
            rt.insertChar(1, 'x') // "AxBCD"
            val spanAfterStart = rt.span("span-before")
            assertNotNull(spanAfterStart)
            assertEquals(1, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)

            // Typing at end boundary (index 4) does NOT expand (remains 1..4)
            rt.insertChar(4, 'y') // "AxBCyD"
            val spanAfterEnd = rt.span("span-before")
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
            rt.insertAnchorPair("span-after", 1, 3, StylePayload("postfix"), ExpandBehavior.After)

            // Typing at start boundary (index 1) does NOT expand (shifts to 2..4)
            rt.insertChar(1, 'x') // "AxBCD"
            val spanAfterStart = rt.span("span-after")
            assertNotNull(spanAfterStart)
            assertEquals(2, spanAfterStart.start)
            assertEquals(4, spanAfterStart.end)

            // Typing at end boundary (index 4) expands (becomes 2..5)
            rt.insertChar(4, 'y') // "AxBCyD"
            val spanAfterEnd = rt.span("span-after")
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
            rt.insertAnchorPair("span-zero-both", 0, 5, StylePayload("bold"), ExpandBehavior.Both)

            // Typing at index 0 expands span to include new char
            rt.insertChar(0, 'A')
            val spanBoth = rt.span("span-zero-both")
            assertNotNull(spanBoth)
            assertEquals(0, spanBoth.start)
            assertEquals(6, spanBoth.end)

            // Now test with ExpandBehavior.None at index 0
            val rtNone = RichText<StylePayload>(replicaId = "peer2")
            for (ch in "World") {
                rtNone.insertChar(rtNone.length, ch)
            }
            rtNone.insertAnchorPair("span-zero-none", 0, 5, StylePayload("entity"), ExpandBehavior.None)

            // Typing at index 0 does NOT expand span (shifts span to 1..6)
            rtNone.insertChar(0, 'A')
            val spanNone = rtNone.span("span-zero-none")
            assertNotNull(spanNone)
            assertEquals(1, spanNone.start)
            assertEquals(6, spanNone.end)
        }

        test("spans() gracefully filters unpaired, deleted, or inverted anchors during partial delivery.") {
            val crdt = RichTextCrdt.empty<StylePayload>()

            // 1. Unpaired: only StartAnchor present
            val (crdt1, _, _) = crdt.insertChar(ReplicaId("peer1"), 0, 'A')
            val (seqWithStart, _) = crdt1.fullSequence.insertAt(
                ReplicaId("peer1"),
                0,
                RichTextItem.Anchor(SpanId("unpaired-start"), AnchorType.Start, ExpandBehavior.Both),
            )
            val (attrMap, _) = crdt1.attributes.put(SpanId("unpaired-start"), StylePayload("test"))
            val crdtUnpairedStart = RichTextCrdt(
                fullSequence = seqWithStart,
                attributes = attrMap,
                deletions = crdt1.deletions,
            )

            // spans() ignores unpaired start
            assertEquals(0, crdtUnpairedStart.spans().size)
            assertNull(crdtUnpairedStart.span("unpaired-start"))

            // 2. Normal pair
            val crdtWithPair = crdt1.insertAnchorPair(
                replicaId = ReplicaId("peer1"),
                spanId = SpanId("pair-1"),
                startIndex = 0,
                endIndex = 1,
                payload = StylePayload("normal"),
                expand = ExpandBehavior.Both,
            ).state

            assertEquals(1, crdtWithPair.spans().size)
            assertNotNull(crdtWithPair.span("pair-1"))

            // 3. Delete the anchor pair
            val crdtDeleted = crdtWithPair.deleteAnchorPair(ReplicaId("peer1"), SpanId("pair-1")).state
            assertEquals(0, crdtDeleted.spans().size)
            assertNull(crdtDeleted.span("pair-1"))
        }

        test("removeChar and local undo/redo with preceding Paired Anchors.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            for (ch in "Hello World") {
                rt.insertChar(rt.length, ch)
            }

            // Insert span around "Hello" (0..5)
            rt.insertAnchorPair("span-hello", 0, 5, StylePayload("bold"), ExpandBehavior.Both)

            // Insert span around "World" (6..11)
            rt.insertAnchorPair("span-world", 6, 11, StylePayload("italic"), ExpandBehavior.Both)

            assertEquals("Hello World", rt.text())
            assertEquals(11, rt.length)

            // Remove character 'W' at index 6 (immediately preceded by space and span-world start anchor)
            val removedId = rt.removeChar(6)
            assertNotNull(removedId)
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
            var crdt = RichTextCrdt.empty<StylePayload>()

            crdt = crdt.insertChar(peerA, 0, 'H').state
            crdt = crdt.insertChar(peerA, 1, 'i').state
            crdt = crdt.insertAnchorPair(peerA, SpanId("s1"), 0, 2, StylePayload("bold"), ExpandBehavior.Both).state

            assertEquals(crdt.fullSequence.causalDots(), crdt.causalDots())
            assertEquals(crdt.fullSequence.causalFloor(), crdt.causalFloor())

            // Deletion does not contaminate causal dots/floor
            crdt = crdt.deleteAnchorPair(peerA, SpanId("s1")).state
            crdt = crdt.deleteText(peerA, crdt.charIdAt(0)).state

            assertEquals(crdt.fullSequence.causalDots(), crdt.causalDots())
            assertEquals(crdt.fullSequence.causalFloor(), crdt.causalFloor())
        }

        test("RichTextCrdt.compact emits minimal FugueOp.Compact delta and purges ReversibleDeletions.") {
            val peerA = ReplicaId("peer-a")
            var crdt = RichTextCrdt.empty<StylePayload>()

            // Insert "Hello World!"
            for ((idx, ch) in "Hello World!".withIndex()) {
                crdt = crdt.insertChar(peerA, idx, ch).state
            }
            assertEquals("Hello World!", crdt.text())
            assertEquals(12, crdt.length)
            assertEquals(12, crdt.fullSequence.size)

            // Delete " World!" (indices 5..12) -> leaving "Hello"
            for (i in 0 until 7) {
                crdt = crdt.deleteText(peerA, crdt.charIdAt(5)).state
            }
            assertEquals("Hello", crdt.text())
            assertEquals(5, crdt.length)
            assertEquals(12, crdt.fullSequence.size)
            assertEquals(7, crdt.allDeletedIds().size)

            val vector = VersionVector(mapOf(peerA to 100L))
            val (compacted, patch) = crdt.compact(vector, vector, vector)
            assertNotNull(compacted)
            assertNotNull(patch)

            // Delta patch contains only FugueOp.Compact
            val compactOps = patch.delta.fullSequence.operations().filterIsInstance<FugueOp.Compact>().toList()
            assertTrue(compactOps.isNotEmpty())
            assertTrue(patch.delta.deletions.records.isEmpty())
            assertTrue(patch.delta.attributes.isEmpty())

            // Compacted state has purged tombstones and cleared ReversibleDeletions for compacted elements
            assertEquals("Hello", compacted.text())
            assertEquals(5, compacted.length)
            assertEquals(5, compacted.fullSequence.size)
            assertTrue(compacted.deletions.records.isEmpty())
        }

        test("Compaction purges SpanAttributeMap entries when paired anchors are compacted.") {
            val peerA = ReplicaId("peer-a")
            var crdt = RichTextCrdt.empty<StylePayload>()

            for ((idx, ch) in "Hello Beautiful World!".withIndex()) {
                crdt = crdt.insertChar(peerA, idx, ch).state
            }
            crdt = crdt.insertAnchorPair(peerA, SpanId("span-beautiful"), 6, 15, StylePayload("beautiful"), ExpandBehavior.Both).state

            assertEquals(1, crdt.spans().size)
            assertNotNull(crdt.attributes[SpanId("span-beautiful")])

            // Delete the anchor pair
            crdt = crdt.deleteAnchorPair(peerA, SpanId("span-beautiful")).state
            assertEquals(0, crdt.spans().size)
            // Attributes still present before compaction
            assertNotNull(crdt.attributes[SpanId("span-beautiful")])

            // Compact when stable
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compacted, patch) = crdt.compact(vector, vector, vector)
            assertNotNull(compacted)
            assertNotNull(patch)

            // After compaction, both anchors are purged and the span attribute is pruned
            assertTrue(compacted.attributes.isEmpty())
            assertNull(compacted.attributes[SpanId("span-beautiful")])
        }

        test("Uncompacted deleted elements and spans remain in baseSequence and remain undoable.") {
            val peerA = ReplicaId("peer-a")
            val session = RichText<StylePayload>(replicaId = "peer-a")

            for (ch in "StableUnstable") {
                session.insertChar(session.length, ch)
            }
            session.insertAnchorPair("span-unstable", 6, 14, StylePayload("volatile"), ExpandBehavior.Both)
            session.flushActiveGroup()

            assertEquals(1, session.spans().size)

            // Delete "Unstable" and the span inside a transaction
            session.transact {
                session.removeAnchorPair("span-unstable")
                for (i in 0 until 8) {
                    session.removeChar(6)
                }
            }
            session.flushActiveGroup()
            assertEquals("Stable", session.text())
            assertEquals(0, session.spans().size)

            // Undo restores text and span
            assertTrue(session.undo())
            assertEquals("StableUnstable", session.text())
            assertEquals(1, session.spans().size)
            assertNotNull(session.span("span-unstable"))

            // Redo re-deletes
            assertTrue(session.redo())
            assertEquals("Stable", session.text())
            assertEquals(0, session.spans().size)
        }

        test("Compacted peer and uncompacted peer satisfy commutativity, associativity, and idempotence.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")

            var docA = RichTextCrdt.empty<StylePayload>()
            for ((idx, ch) in "CompactedText".withIndex()) {
                docA = docA.insertChar(peerA, idx, ch).state
            }
            docA = docA.insertAnchorPair(peerA, SpanId("span-text"), 9, 13, StylePayload("text-style"), ExpandBehavior.Both).state

            // Peer A deletes "Text" and span, then compacts
            docA = docA.deleteAnchorPair(peerA, SpanId("span-text")).state
            for (i in 0 until 4) {
                docA = docA.deleteText(peerA, docA.charIdAt(9)).state
            }
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedA, _) = docA.compact(vector, vector, vector)
            assertNotNull(compactedA)

            // Peer B has uncompacted state
            var docB = RichTextCrdt.empty<StylePayload>()
            for ((idx, ch) in "CompactedText".withIndex()) {
                docB = docB.insertChar(peerA, idx, ch).state
            }
            docB = docB.insertAnchorPair(peerA, SpanId("span-text"), 9, 13, StylePayload("text-style"), ExpandBehavior.Both).state
            docB = docB.deleteAnchorPair(peerB, SpanId("span-text")).state
            for (i in 0 until 4) {
                docB = docB.deleteText(peerB, docB.charIdAt(9)).state
            }

            // Commutativity: a.piece(b) == b.piece(a)
            val mergedAB = compactedA.piece(docB)
            val mergedBA = docB.piece(compactedA)
            assertEquals(mergedAB.text(), mergedBA.text())
            assertEquals(mergedAB.fullSequence, mergedBA.fullSequence)
            assertEquals(mergedAB.attributes, mergedBA.attributes)
            assertEquals(mergedAB.deletions, mergedBA.deletions)
            assertEquals(mergedAB, mergedBA)

            // Idempotence: a.piece(a) == a
            assertEquals(compactedA, compactedA.piece(compactedA))

            // Associativity: (a.piece(b)).piece(c) == a.piece(b.piece(c))
            var docC = RichTextCrdt.empty<StylePayload>()
            docC = docC.insertChar(peerB, 0, 'Z').state
            val assoc1 = (compactedA.piece(docB)).piece(docC)
            val assoc2 = compactedA.piece(docB.piece(docC))
            assertEquals(assoc1, assoc2)
        }

        test("RichTextGcCoordinator reactively compacts RichTextCrdt state.") {
            val peerA = ReplicaId("peer-a")
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                var crdt = RichTextCrdt.empty<StylePayload>()
                for ((idx, ch) in "Hello World".withIndex()) {
                    crdt = crdt.insertChar(peerA, idx, ch).state
                }
                for (i in 0 until 6) {
                    crdt = crdt.deleteText(peerA, crdt.charIdAt(5)).state
                }

                val stateFlow = MutableStateFlow(crdt)
                val cutFlow = MutableStateFlow(CutFrontier(VersionVector(), VersionVector()))
                val delFlow = MutableStateFlow(VersionVector())

                var appliedPatch: Patch<RichTextCrdt<StylePayload>>? = null
                val coordinator = RichTextGcCoordinator(
                    state = stateFlow,
                    cutFrontier = cutFlow,
                    delivered = delFlow,
                    applyCompaction = { patch ->
                        appliedPatch = patch
                        stateFlow.value = stateFlow.value.piece(patch.delta)
                    },
                    scope = scope,
                )

                assertNotNull(coordinator)
                // Advance stability cut
                val stable = VersionVector(mapOf(peerA to 50L))
                cutFlow.value = CutFrontier(stable, stable)
                delFlow.value = stable

                val mark = kotlin.time.TimeSource.Monotonic.markNow()
                while ((appliedPatch == null || stateFlow.value.fullSequence.size != 5) && mark.elapsedNow().inWholeMilliseconds < 2000) {
                    kotlinx.coroutines.delay(20)
                }

                assertNotNull(appliedPatch)
                assertEquals(5, stateFlow.value.fullSequence.size)
                assertEquals("Hello", stateFlow.value.text())

                coordinator.close()
            } finally {
                testJob.cancel()
            }
        }
    }
}
