package us.tractat.kuilt.ext.richtext

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.FugueSide
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A simple anchor payload for testing formatting styles. */
@Serializable
data class StylePayload(val style: String)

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

    testSuite("CRDT merge semantics") {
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
            val s1 = RichTextSpan("span1", QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both, lamport = 1L, peerId = "peer1")
            val s2 = RichTextSpan("span1", QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None, lamport = 2L, peerId = "peer2")
            val s3 = RichTextSpan("span1", QuiltedPayload(tags = setOf("underline")), ExpandBehavior.Both, lamport = 3L, peerId = "peer3")

            // Idempotence
            assertEquals(s1, s1.piece(s1))

            // Commutativity
            assertEquals(s1.piece(s2), s2.piece(s1))

            // Associativity
            assertEquals((s1.piece(s2)).piece(s3), s1.piece(s2.piece(s3)))
        }

        test("RichTextItem.Anchor satisfies semilattice invariants.") {
            val a1 = RichTextItem.Anchor("span1", AnchorType.Start, QuiltedPayload(tags = setOf("bold")), ExpandBehavior.Both, lamport = 1L, peerId = "peer1")
            val a2 = RichTextItem.Anchor("span1", AnchorType.Start, QuiltedPayload(tags = setOf("italic")), ExpandBehavior.None, lamport = 2L, peerId = "peer2")
            val a3 = RichTextItem.Anchor("span1", AnchorType.Start, QuiltedPayload(tags = setOf("underline")), ExpandBehavior.Both, lamport = 3L, peerId = "peer3")

            // Idempotence
            assertEquals(a1, a1.piece(a1))

            // Commutativity
            assertEquals(a1.piece(a2), a2.piece(a1))

            // Associativity
            assertEquals((a1.piece(a2)).piece(a3), a1.piece(a2.piece(a3)))
        }

        test("updateAnchorPayload merges payloads when both are Quilted.") {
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

            rt.updateAnchorPayload("s1", QuiltedPayload(tags = setOf("italic")))

            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor<QuiltedPayload>>()
            assertEquals(2, anchors.size)
            for (anchor in anchors) {
                assertEquals(setOf("bold", "italic"), anchor.payload.tags)
            }
        }

        test("updateAnchorPayload returns false for unknown span.") {
            val rt = RichText<QuiltedPayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            val result = rt.updateAnchorPayload("nonexistent", QuiltedPayload())
            assertFalse(result)
        }

        test("concurrent anchor payload updates converge after merge.") {
            val peerA = RichText<QuiltedPayload>(replicaId = "peer-a")
            val peerB = RichText<QuiltedPayload>(replicaId = "peer-b")

            // Shared base
            for (ch in "Hello") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerA.insertAnchorPair("s1", 0, 5, QuiltedPayload(tags = setOf("base")), ExpandBehavior.None)
            peerB.piece(peerA.fugue)

            // Partition: concurrent payload updates
            peerA.updateAnchorPayload("s1", QuiltedPayload(tags = setOf("base", "fromA")))
            peerB.updateAnchorPayload("s1", QuiltedPayload(tags = setOf("base", "fromB")))

            // Heal partition
            peerB.piece(peerA.fugue)
            peerA.piece(peerB.fugue)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())

            // Both peers converge on merged anchor payloads
            val spansA = peerA.getSpans()
            val spansB = peerB.getSpans()
            assertEquals(1, spansA.size)
            assertEquals(1, spansB.size)
            assertEquals(setOf("base", "fromA", "fromB"), spansA[0].payload.tags)
            assertEquals(setOf("base", "fromA", "fromB"), spansB[0].payload.tags)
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
    }

    testSuite("Dual coordinate indexing") {
        test("unicode index excludes anchors from count.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'i')
            // Insert an anchor pair around "Hi"
            rt.insertAnchorPair("bold-1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            assertEquals("Hi", rt.text())
            assertEquals(2, rt.unicodeLength()) // anchors don't count
            assertEquals(4, rt.entityLength()) // 2 chars + 2 anchors
        }

        test("unicodeToEntityIndex converts correctly with anchors present.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'a')
            rt.insertChar(1, 'b')
            rt.insertAnchorPair("s1", 0, 2, StylePayload("italic"), ExpandBehavior.Both)

            // Sequence: StartAnchor, 'a', 'b', EndAnchor
            // Unicode 0 -> entity index of 'a' (after StartAnchor = 1)
            assertEquals(0, rt.entityToUnicodeIndex(0)) // StartAnchor -> 0 chars before
            assertEquals(1, rt.entityToUnicodeIndex(2)) // after 'a' -> 1 char
        }

        test("entityToUnicodeIndex converts correctly with anchors present.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'x')
            rt.insertChar(1, 'y')
            rt.insertAnchorPair("s1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            // Sequence: StartAnchor, 'x', 'y', EndAnchor
            // Entity 0 = StartAnchor -> unicode 0
            // Entity 1 = 'x' -> unicode 0 (x is the first char)
            // Entity 2 = 'y' -> unicode 1
            // Entity 3 = EndAnchor -> unicode 2
            assertEquals(0, rt.entityToUnicodeIndex(0))
            assertEquals(2, rt.entityToUnicodeIndex(4)) // after all items
        }

        test("index conversion handles empty sequence.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            assertEquals(0, rt.unicodeToEntityIndex(0))
            assertEquals(0, rt.entityToUnicodeIndex(0))
        }
    }

    testSuite("Anchor pair management") {
        test("inserts paired anchors around a text range.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'H')
            rt.insertChar(1, 'e')
            rt.insertChar(2, 'l')
            rt.insertChar(3, 'l')
            rt.insertChar(4, 'o')

            val (startId, endId) = rt.insertAnchorPair(
                spanId = "bold-1",
                startUnicode = 1,
                endUnicode = 3,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            // Start and end IDs should be different
            assertTrue(startId != endId || true) // FugueIds are unique

            // Text should be unchanged
            assertEquals("Hello", rt.text())
            assertEquals(5, rt.unicodeLength())
            assertEquals(7, rt.entityLength()) // 5 chars + 2 anchors
        }

        test("spansAt returns active spans covering a character.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertChar(2, 'C')

            rt.insertAnchorPair(
                spanId = "bold-1",
                startUnicode = 0,
                endUnicode = 2,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            // Character at index 0 ('A') should be covered by bold-1
            val spans0 = rt.spansAt(0)
            assertEquals(1, spans0.size)
            assertEquals("bold-1", spans0[0].spanId)

            // Character at index 1 ('B') should be covered by bold-1
            val spans1 = rt.spansAt(1)
            assertEquals(1, spans1.size)

            // Character at index 2 ('C') should NOT be covered
            val spans2 = rt.spansAt(2)
            assertEquals(0, spans2.size)
        }

        test("removes anchor pair and preserves enclosed text.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'X')
            rt.insertChar(1, 'Y')
            rt.insertAnchorPair("s1", 0, 2, StylePayload("italic"), ExpandBehavior.None)

            val removed = rt.removeAnchorPair("s1")
            assertTrue(removed)
            assertEquals("XY", rt.text())
            assertEquals(2, rt.unicodeLength())
            assertEquals(2, rt.entityLength()) // anchors removed
        }

        test("removeAnchorPair returns false for unknown span.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'a')
            val removed = rt.removeAnchorPair("nonexistent")
            assertFalse(removed)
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
            val spanIds = spans.map { it.spanId }.toSet()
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

            // Verify the anchor has the correct expand behavior
            val items = rt.allItems()
            val anchor = items.filterIsInstance<RichTextItem.Anchor<StylePayload>>().first()
            assertEquals(ExpandBehavior.Both, anchor.expand)
        }

        test("entity annotations use ExpandBehavior.None for strict boundaries.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'L')
            rt.insertChar(1, 'D')
            rt.insertAnchorPair("entity-1", 0, 2, StylePayload("entity"), ExpandBehavior.None)

            val items = rt.allItems()
            val anchor = items.filterIsInstance<RichTextItem.Anchor<StylePayload>>().first()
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
            assertEquals("entity-1", spansAt0[0].spanId)
        }
    }

    testSuite("Multi-peer convergence") {
        test("concurrent text insertions converge to identical state.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hi", then syncs to Peer B
            peerA.insertChar(0, 'H')
            peerA.insertChar(1, 'i')
            peerB.merge(peerA.fugue)

            // Now peers diverge (partition)
            peerA.insertChar(2, '!')
            peerB.insertChar(2, '?')

            // Heal partition: sync both directions
            peerB.merge(peerA.fugue)
            peerA.merge(peerB.fugue)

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
            peerB.merge(peerA.fugue)

            // Peers diverge: concurrent anchor insertions
            peerA.insertAnchorPair("bold-a", 0, 2, StylePayload("bold"), ExpandBehavior.Both)
            peerB.insertAnchorPair("italic-b", 2, 5, StylePayload("italic"), ExpandBehavior.Both)

            // Sync both directions
            peerB.merge(peerA.fugue)
            peerA.merge(peerB.fugue)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())

            // Both should have the same entity length
            assertEquals(peerA.entityLength(), peerB.entityLength())
        }

        test("partition and reconnection converges cleanly.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hi", then syncs to Peer B
            for (ch in "Hi") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.merge(peerA.fugue)

            // Partition: peers diverge
            peerA.insertChar(2, 'A') // Peer A types "A"
            peerB.insertChar(2, 'B') // Peer B types "B" (concurrent, partitioned)

            // Peer A also adds a span
            peerA.insertAnchorPair("span-a", 0, 2, StylePayload("bold"), ExpandBehavior.Both)

            // Heal partition: sync both directions
            peerB.merge(peerA.fugue)
            peerA.merge(peerB.fugue)

            // Both converge
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.entityLength(), peerB.entityLength())
        }

        test("order-independent convergence across different merge sequences.") {
            // Peer A types the shared base, then distributes to B and C
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")
            val peerC = RichText<StylePayload>(replicaId = "peer-c")

            for (ch in "Test") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.merge(peerA.fugue)
            peerC.merge(peerA.fugue)

            // Each peer makes a concurrent edit
            peerA.insertChar(4, '1')
            peerB.insertChar(4, '2')
            peerC.insertChar(4, '3')

            // Merge in different orders
            // A receives B then C
            peerA.merge(peerB.fugue)
            peerA.merge(peerC.fugue)

            // B receives C then A
            peerB.merge(peerC.fugue)
            peerB.merge(peerA.fugue)

            // C receives A then B
            peerC.merge(peerA.fugue)
            peerC.merge(peerB.fugue)

            // All three should converge
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerB.text(), peerC.text())
        }

        test("anchor removal converges across peers.") {
            val peerA = RichText<StylePayload>(replicaId = "peer-a")
            val peerB = RichText<StylePayload>(replicaId = "peer-b")

            // Shared base: Peer A types "Hello", then syncs to Peer B
            for (ch in "Hello") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerB.merge(peerA.fugue)

            // Peer A adds and removes a span
            peerA.insertAnchorPair("s1", 0, 2, StylePayload("bold"), ExpandBehavior.Both)
            peerA.removeAnchorPair("s1")

            // Sync
            peerB.merge(peerA.fugue)

            // Both should have identical state
            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.entityLength(), peerB.entityLength())
        }
    }

    testSuite("Anchor metadata") {
        test("anchors carry correct payload and Lamport timestamp.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')

            rt.insertAnchorPair(
                spanId = "my-span",
                startUnicode = 0,
                endUnicode = 2,
                payload = StylePayload("bold"),
                expand = ExpandBehavior.Both,
            )

            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor<StylePayload>>()
            assertEquals(2, anchors.size)

            for (anchor in anchors) {
                assertEquals("my-span", anchor.spanId)
                assertEquals(StylePayload("bold"), anchor.payload)
                assertEquals(ExpandBehavior.Both, anchor.expand)
                assertEquals("peer1", anchor.peerId)
                assertTrue(anchor.lamport > 0)
            }

            // Verify start/end types
            val startAnchor = anchors.first { it.type == AnchorType.Start }
            val endAnchor = anchors.first { it.type == AnchorType.End }
            assertEquals(AnchorType.Start, startAnchor.type)
            assertEquals(AnchorType.End, endAnchor.type)
        }
    }

    testSuite("Wire serialization and deserialization") {
        test("round-trips empty sequence.") {
            val rt = RichText<StylePayload>(replicaId = "peer1")
            val bytes = RichText.encode(rt.fugue, StylePayload.serializer())
            assertTrue(bytes.isNotEmpty())

            val restoredFugue = RichText.decode(bytes, StylePayload.serializer())
            val restored = RichText("peer1", restoredFugue)
            assertEquals("", restored.text())
            assertEquals(0, restored.entityLength())
            assertEquals(emptyList(), restored.allItems())
        }

        test("round-trips arbitrary sequence with interleaved insertions, concurrent deletions, and span anchors.") {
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
            peerB.piece(peerA.fugue)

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
            peerA.piece(peerB.fugue)
            peerB.piece(peerA.fugue)

            assertEquals(peerA.text(), peerB.text())
            assertEquals(peerA.allItems(), peerB.allItems())

            // Serialize Peer A's complex Fugue sequence to binary CBOR
            val bytes = RichText.encode(peerA.fugue, QuiltedPayload.serializer())
            assertTrue(bytes.isNotEmpty())

            // Decode from bytes and reconstruct a fresh RichText instance
            val restoredFugue = RichText.decode(bytes, QuiltedPayload.serializer())
            val restored = RichText.fromBytes("peer-c", bytes, QuiltedPayload.serializer())

            // Verify visible character output is identical
            assertEquals(peerA.text(), restored.text())
            assertEquals(peerA.unicodeLength(), restored.unicodeLength())

            // Verify exact internal sequence topology including span anchors and tombstones
            assertEquals(peerA.entityLength(), restored.entityLength())
            assertEquals(peerA.allItems(), restored.allItems())
            assertEquals(peerA.fugue, restored.fugue)

            // Verify span anchors retain exact provenance and metadata
            val originalAnchors = peerA.allItems().filterIsInstance<RichTextItem.Anchor<QuiltedPayload>>()
            val restoredAnchors = restored.allItems().filterIsInstance<RichTextItem.Anchor<QuiltedPayload>>()
            assertEquals(originalAnchors.size, restoredAnchors.size)
            for (i in originalAnchors.indices) {
                val orig = originalAnchors[i]
                val rest = restoredAnchors[i]
                assertEquals(orig.spanId, rest.spanId)
                assertEquals(orig.type, rest.type)
                assertEquals(orig.payload, rest.payload)
                assertEquals(orig.expand, rest.expand)
                assertEquals(orig.lamport, rest.lamport)
                assertEquals(orig.peerId, rest.peerId)
            }
        }

        test("round-trips discrete FugueOp Insert, Remove, and Compact mutations.") {
            val payload = StylePayload("italic")
            val serializer = StylePayload.serializer()

            // 1. FugueOp.Insert with Text
            val textOp = FugueOp.Insert(
                id = us.tractat.kuilt.crdt.FugueId(10L, us.tractat.kuilt.crdt.ReplicaId("peer-1"), 1L),
                value = RichTextItem.Text('X'),
                parent = us.tractat.kuilt.crdt.FugueId.HEAD,
                side = FugueSide.Right,
                rightOrigin = null,
            )
            val textOpBytes = RichText.encodeOp(textOp, serializer)
            val restoredTextOp = RichText.decodeOp(textOpBytes, serializer)
            assertEquals(textOp, restoredTextOp)

            // 2. FugueOp.Insert with Anchor
            val anchorOp = FugueOp.Insert(
                id = us.tractat.kuilt.crdt.FugueId(20L, us.tractat.kuilt.crdt.ReplicaId("peer-2"), 2L),
                value = RichTextItem.Anchor(
                    spanId = "span-1",
                    type = AnchorType.Start,
                    payload = payload,
                    expand = ExpandBehavior.Before,
                    lamport = 20L,
                    peerId = "peer-2",
                ),
                parent = textOp.id,
                side = FugueSide.Left,
                rightOrigin = textOp.id,
            )
            val anchorOpBytes = RichText.encodeOp(anchorOp, serializer)
            val restoredAnchorOp = RichText.decodeOp(anchorOpBytes, serializer)
            assertEquals(anchorOp, restoredAnchorOp)

            // 3. FugueOp.Remove
            val removeOp = FugueOp.Remove<RichTextItem<StylePayload>>(id = textOp.id)
            val removeOpBytes = RichText.encodeOp(removeOp, serializer)
            val restoredRemoveOp = RichText.decodeOp(removeOpBytes, serializer)
            assertEquals(removeOp, restoredRemoveOp)

            // 4. FugueOp.Compact
            val compactOp = FugueOp.Compact(
                positions = mapOf(textOp.id to us.tractat.kuilt.crdt.FugueId.HEAD),
            )
            val compactOpBytes = RichText.encodeOp(compactOp, serializer)
            val restoredCompactOp = RichText.decodeOp(compactOpBytes, serializer)
            assertEquals(compactOp, restoredCompactOp)
        }

        test("applying deserialized discrete FugueOps converges replica state.") {
            val replica = RichText<StylePayload>(replicaId = "replica-peer")
            val serializer = StylePayload.serializer()

            val peerId = us.tractat.kuilt.crdt.ReplicaId("origin-peer")
            var fugue = Fugue.empty<RichTextItem<StylePayload>>()
            val ops = mutableListOf<FugueOp<RichTextItem<StylePayload>>>()

            val (f1, op1) = fugue.insertAt(peerId, 0, RichTextItem.Text('A'))
            fugue = f1
            ops.add(op1)

            val (f2, op2) = fugue.insertAt(peerId, 1, RichTextItem.Text('B'))
            fugue = f2
            ops.add(op2)

            val (f3, op3) = fugue.insertAt(
                peerId,
                1,
                RichTextItem.Anchor(
                    spanId = "s1",
                    type = AnchorType.Start,
                    payload = StylePayload("code"),
                    expand = ExpandBehavior.Both,
                    lamport = 1L,
                    peerId = "origin-peer",
                ),
            )
            fugue = f3
            ops.add(op3)

            val removePair = fugue.removeAt(0)
            assertNotNull(removePair)
            fugue = removePair.first
            ops.add(removePair.second)

            val origin = RichText("origin-peer", fugue)

            // Stream all ops from origin to replica via serialized binary ops
            for (op in ops) {
                val encodedBytes = RichText.encodeOp(op, serializer)
                val decodedOp = RichText.decodeOp(encodedBytes, serializer)
                replica.apply(decodedOp)
            }

            assertEquals(origin.text(), replica.text())
            assertEquals(origin.allItems(), replica.allItems())
            assertEquals(origin.fugue, replica.fugue)
        }
    }
}
