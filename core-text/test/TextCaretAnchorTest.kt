package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val TextCaretAnchorTest by testSuite {

    testSuite("CaretAnchor serialization") {
        test("CaretAnchor serializes and roundtrips with JSON.") {
            val json = Json { ignoreUnknownKeys = true }
            val anchor = CaretAnchor(
                entityId = FugueId(5L, ReplicaId("peer-a"), 5L),
                bias = CaretBias.Left,
            )
            val anchorDecoded = json.decodeFromString(CaretAnchor.serializer(), json.encodeToString(CaretAnchor.serializer(), anchor))
            assertEquals(anchor, anchorDecoded)
        }
    }

    testSuite("TextRope caretAnchorAt and resolveCaretAnchor") {
        test("round-trips every index and CaretBias across empty and multi-line Text documents.") {
            val doc = Text(replicaId = "peer-a")
            assertEquals(CaretAnchor(FugueId.HEAD, CaretBias.Right), doc.currentView.caretAnchorAt(0, CaretBias.Right))
            assertEquals(0, doc.currentView.resolveCaretAnchor(doc.currentView.caretAnchorAt(0, CaretBias.Right)))
            assertEquals(0, doc.currentView.resolveCaretAnchor(doc.currentView.caretAnchorAt(0, CaretBias.Left)))

            doc.edit(coalesce = false) {
                insert(0, "Hello\nWorld\nKotlin")
            }

            for (idx in 0..doc.currentView.length) {
                val rightAnchor = doc.currentView.caretAnchorAt(idx, CaretBias.Right)
                val leftAnchor = doc.currentView.caretAnchorAt(idx, CaretBias.Left)
                assertEquals(idx, doc.currentView.resolveCaretAnchor(rightAnchor), "Right anchor mismatch at index $idx")
                assertEquals(idx, doc.currentView.resolveCaretAnchor(leftAnchor), "Left anchor mismatch at index $idx")
            }
        }

        test("keeps local caret and selection pinned across concurrent remote insertions, deletions, and undo/redo.") {
            val peerA = Text(replicaId = "peer-a")
            val peerB = Text(replicaId = "peer-b")

            peerA.edit(coalesce = false) {
                insert(0, "Alpha Beta Gamma")
            }
            peerB.piece(peerA.currentState)

            // Peer B places caret before "Beta" (index 6) and selects "Beta" (6..<10)
            val betaStartAnchor = peerB.currentView.caretAnchorAt(6, CaretBias.Right)
            val betaEndAnchor = peerB.currentView.caretAnchorAt(10, CaretBias.Right)
            assertEquals(6, peerB.currentView.resolveCaretAnchor(betaStartAnchor))
            assertEquals(10, peerB.currentView.resolveCaretAnchor(betaEndAnchor))

            // Peer A inserts "000 " at the beginning and deletes "Alpha"
            peerA.edit(coalesce = false) {
                insert(0, "000 ")
                delete(4..<9) // deletes "Alpha"
            }
            // Peer A text is now "000  Beta Gamma" ("Beta" is at 5..<9)
            assertEquals("000  Beta Gamma", peerA.currentView.text())

            // Merge Peer A into Peer B
            peerB.piece(peerA.currentState)
            assertEquals("000  Beta Gamma", peerB.currentView.text())

            // Resolve Peer B's saved CaretAnchors against the merged rope
            val resolvedStart = peerB.currentView.resolveCaretAnchor(betaStartAnchor)
            val resolvedEnd = peerB.currentView.resolveCaretAnchor(betaEndAnchor)
            assertEquals(5, resolvedStart)
            assertEquals(9, resolvedEnd)
            assertEquals("Beta", peerB.currentView.text(resolvedStart..<resolvedEnd))

            // Undo on Peer A and re-merge into Peer B -> selection shifts back to 6..<10 ("Beta")
            peerA.undo()
            peerB.piece(peerA.currentState)
            assertEquals("Alpha Beta Gamma", peerB.currentView.text())
            assertEquals(6, peerB.currentView.resolveCaretAnchor(betaStartAnchor))
            assertEquals(10, peerB.currentView.resolveCaretAnchor(betaEndAnchor))
            assertEquals("Beta", peerB.currentView.text(peerB.currentView.resolveCaretAnchor(betaStartAnchor)..<peerB.currentView.resolveCaretAnchor(betaEndAnchor)))
        }

        test("resolves CaretAnchor deterministically when anchored character is deleted and subsequently compacted.") {
            val peerA = Text(replicaId = "peer-a")
            peerA.edit(coalesce = false) {
                insert(0, "ABCDEFG")
            }

            // Anchor right after 'F' (index 6) and right after 'D' (index 4)
            val anchorAfterF = peerA.currentView.caretAnchorAt(6, CaretBias.Right)
            val anchorAfterD = peerA.currentView.caretAnchorAt(4, CaretBias.Right)
            assertEquals(6, peerA.currentView.resolveCaretAnchor(anchorAfterF))
            assertEquals(4, peerA.currentView.resolveCaretAnchor(anchorAfterD))

            // Delete trailing "EFG" (indices 4..6, a leaf chain in Fugue) -> remaining text is "ABCD"
            peerA.edit(coalesce = false) {
                delete(4..6)
            }
            assertEquals("ABCD", peerA.currentView.text())
            assertEquals(4, peerA.currentView.resolveCaretAnchor(anchorAfterF))
            assertEquals(4, peerA.currentView.resolveCaretAnchor(anchorAfterD))

            // Now causally compact the deleted leaf tombstones ("EFG")
            val vv = VersionVector(mapOf(ReplicaId("peer-a") to 200L))
            val compacted = peerA.compact(vv, vv, vv)
            assertTrue(compacted)
            assertEquals(4, peerA.currentState.baseSequence.size)
            assertEquals("ABCD", peerA.currentView.text())

            // Even after 'F' is evicted from baseSequence by compaction, resolveCaretAnchor resolves via compactPositions to 'D' -> index 4!
            assertEquals(4, peerA.currentView.resolveCaretAnchor(anchorAfterF))
            assertEquals(4, peerA.currentView.resolveCaretAnchor(anchorAfterD))
        }

        test("works identically on RichTextRope across block splits and inline span anchors.") {
            val rich = RichText<MdBlock, MdLdPayload>(
                replicaId = "peer-a",
                defaultBlockAttributes = MdBlock.DEFAULT,
            )
            rich.edit(coalesce = false) {
                insert(0, "Hello World")
                splitBlock(5, MdBlock.heading(2))
                addSpan(6..<11, MdLdPayload(iri = "ex:world"), ExpandBehavior.None, SpanId("sp-1"))
            }

            for (idx in 0..rich.currentView.length) {
                val anchorRight = rich.currentView.caretAnchorAt(idx, CaretBias.Right)
                val anchorLeft = rich.currentView.caretAnchorAt(idx, CaretBias.Left)
                assertEquals(idx, rich.currentView.resolveCaretAnchor(anchorRight))
                assertEquals(idx, rich.currentView.resolveCaretAnchor(anchorLeft))
            }
        }

        test("property test: caret anchor stays pinned to target character across random concurrent edits.") {
            val rng = Random(99)
            val peerA = Text(replicaId = "peer-a")
            val peerB = Text(replicaId = "peer-b")

            peerA.edit(coalesce = false) {
                insert(0, "0123456789abcdefghij")
            }
            peerB.piece(peerA.currentState)

            // Pick a target character on Peer B ('a' at index 10)
            val anchorBeforeA = peerB.currentView.caretAnchorAt(10, CaretBias.Left) // anchored to 'a' with Left bias
            val anchorAfterA = peerB.currentView.caretAnchorAt(11, CaretBias.Right) // anchored to 'a' with Right bias

            for (step in 0 until 50) {
                // Peer A performs random insertions/deletions that never delete 'a'
                val textA = peerA.currentView.text()
                val idxOfA = textA.indexOf('a')
                assertTrue(idxOfA >= 0)

                if (rng.nextBoolean() || textA.length < 6) {
                    val insertIdx = rng.nextInt(textA.length + 1)
                    val ch = ('K' + rng.nextInt(10)).toString()
                    peerA.edit(coalesce = false) { insert(insertIdx, ch) }
                } else {
                    val delIdx = rng.nextInt(textA.length)
                    if (delIdx != idxOfA) {
                        peerA.edit(coalesce = false) { delete(delIdx..delIdx) }
                    }
                }

                peerB.piece(peerA.currentState)
                val currentIdxOfA = peerB.currentView.text().indexOf('a')
                assertEquals(currentIdxOfA, peerB.currentView.resolveCaretAnchor(anchorBeforeA))
                assertEquals(currentIdxOfA + 1, peerB.currentView.resolveCaretAnchor(anchorAfterA))
            }
        }
    }
}
