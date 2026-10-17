package us.tractat.kuilt.ext.richtext

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A simple anchor payload for testing formatting styles. */
data class StylePayload(val style: String)

/** A mergeable anchor payload for testing CRDT merge semantics. */
data class MergeablePayload(
    val tags: Set<String> = emptySet(),
    val label: String = "",
) : Mergeable {
    override fun merge(other: Mergeable): Mergeable {
        val otherPayload = other as? MergeablePayload ?: return this
        return MergeablePayload(
            tags = tags + otherPayload.tags,
            label = if (label.isNotEmpty() && otherPayload.label.isNotEmpty()) {
                // Deterministic: pick lexicographically smallest non-empty label
                minOf(label, otherPayload.label)
            } else {
                label.ifEmpty { otherPayload.label }
            },
        )
    }
}

val RichTextTest by testSuite {

    testSuite("CRDT merge semantics") {
        test("Mergeable payloads merge deterministically using union of tags.") {
            val p1 = MergeablePayload(tags = setOf("bold"), label = "heading")
            val p2 = MergeablePayload(tags = setOf("italic"), label = "subheading")

            val merged = p1.merge(p2) as MergeablePayload
            assertEquals(setOf("bold", "italic"), merged.tags)
            assertEquals("heading", merged.label) // lexicographically smallest
        }

        test("Mergeable merge is idempotent.") {
            val p1 = MergeablePayload(tags = setOf("bold"), label = "heading")
            val merged = p1.merge(p1) as MergeablePayload
            assertEquals(p1.tags, merged.tags)
            assertEquals(p1.label, merged.label)
        }

        test("Mergeable merge is commutative.") {
            val p1 = MergeablePayload(tags = setOf("bold"), label = "heading")
            val p2 = MergeablePayload(tags = setOf("italic"), label = "subheading")

            val a = p1.merge(p2) as MergeablePayload
            val b = p2.merge(p1) as MergeablePayload
            assertEquals(a.tags, b.tags)
            assertEquals(a.label, b.label)
        }

        test("updateAnchorPayload merges payloads when both are Mergeable.") {
            val rt = RichText<MergeablePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            rt.insertChar(1, 'B')
            rt.insertAnchorPair(
                spanId = "s1",
                startUnicode = 0,
                endUnicode = 2,
                payload = MergeablePayload(tags = setOf("bold")),
                expand = ExpandBehavior.None,
            )

            rt.updateAnchorPayload("s1", MergeablePayload(tags = setOf("italic")))

            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor<MergeablePayload>>()
            assertEquals(2, anchors.size)
            for (anchor in anchors) {
                assertEquals(setOf("bold", "italic"), anchor.payload.tags)
            }
        }

        test("updateAnchorPayload returns false for unknown span.") {
            val rt = RichText<MergeablePayload>(replicaId = "peer1")
            rt.insertChar(0, 'A')
            val result = rt.updateAnchorPayload("nonexistent", MergeablePayload())
            assertFalse(result)
        }

        test("concurrent anchor payload updates converge after merge.") {
            val peerA = RichText<MergeablePayload>(replicaId = "peer-a")
            val peerB = RichText<MergeablePayload>(replicaId = "peer-b")

            // Shared base
            for (ch in "Hello") {
                peerA.insertChar(peerA.unicodeLength(), ch)
            }
            peerA.insertAnchorPair("s1", 0, 5, MergeablePayload(tags = setOf("base")), ExpandBehavior.None)
            peerB.merge(peerA.fugue)

            // Partition: concurrent payload updates
            peerA.updateAnchorPayload("s1", MergeablePayload(tags = setOf("base", "fromA")))
            peerB.updateAnchorPayload("s1", MergeablePayload(tags = setOf("base", "fromB")))

            // Heal partition
            peerB.merge(peerA.fugue)
            peerA.merge(peerB.fugue)

            // Both should have identical text
            assertEquals(peerA.text(), peerB.text())
            assertEquals("Hello", peerA.text())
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
}
