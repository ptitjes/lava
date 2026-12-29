package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.MdDocumentTypeHandler
import io.github.ptitjes.lava.core.document.text.MdLdDocumentTypeHandler
import io.github.ptitjes.lava.core.document.text.TextDocumentTypeHandler
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DocumentTypeHandlerSlicingAndCompactionTest by testSuite {
    val replicaA = ReplicaId("replica-a")
    val replicaB = ReplicaId("replica-b")

    testSuite("TextDocumentTypeHandler") {
        val handler = TextDocumentTypeHandler()

        test("encodes incremental slice since baseline watermark and merges cleanly.") {
            val docA = handler.createDocument(replicaA)
            handler.insertText(docA, 0, "Hello World")
            val w1 = docA.currentState.causalWatermark()

            val docB = handler.createDocument(replicaB)
            docB.piece(docA.currentState)

            val bindingA = handler.createEntityBinding(docA)
            handler.insertText(docA, 11, " from Lava")

            val sliceBytes = bindingA.encodeSliceSince(w1)
            assertNotNull(sliceBytes)
            val fullBytes = bindingA.encodeFullState()
            assertTrue(sliceBytes.size < fullBytes.size)

            val bindingB = handler.createEntityBinding(docB)
            val outcome = bindingB.decodeAndMerge(sliceBytes)
            assertTrue(outcome.changed)
            assertEquals("Hello World from Lava", handler.serializeToText(docB))
        }

        test("compacts tombstones into FugueOp.Compact when CutFrontier advances.") {
            val doc = handler.createDocument(replicaA)
            handler.insertText(doc, 0, "Hello World")
            handler.replaceText(doc, 5, 6, "") // Delete " World" -> leaves "Hello"
            assertEquals("Hello", handler.serializeToText(doc))

            val stable = VersionVector(mapOf(replicaA to 1000L))
            val cut = CutFrontier(stableCut = stable, frontierMax = stable)

            val binding = handler.createEntityBinding(doc)
            val compactDeltaBytes = binding.compact(cut)
            assertNotNull(compactDeltaBytes)

            val ops = doc.currentState.fugue.baseSequence.operations()
            assertTrue(ops.any { it is FugueOp.Compact })
            assertEquals("Hello", handler.serializeToText(doc))
        }

        test("falls back to full state (returns null slice) when watermark is behind compaction boundary.") {
            val doc = handler.createDocument(replicaA)
            val staleWatermark = CausalWatermark()

            handler.insertText(doc, 0, "Original Content")
            handler.replaceText(doc, 8, 8, "") // Delete " Content"
            val stable = VersionVector(mapOf(replicaA to 1000L))
            val binding = handler.createEntityBinding(doc)
            val compactResult = binding.compact(CutFrontier(stable, stable))
            assertNotNull(compactResult)

            handler.insertText(doc, doc.currentView.length, " Updated")

            // Slicing since stale watermark before compaction must safely return null (triggering full state fallback)
            val sliceBytes = binding.encodeSliceSince(staleWatermark)
            assertNull(sliceBytes)
        }
    }

    testSuite("MdDocumentTypeHandler") {
        val handler = MdDocumentTypeHandler()

        test("encodes incremental slice since baseline watermark and merges cleanly.") {
            val docA = handler.createDocument(replicaA)
            handler.insertText(docA, 0, "# Title\n\nParagraph text.")
            val w1 = docA.currentState.causalWatermark()

            val docB = handler.createDocument(replicaB)
            docB.piece(docA.currentState)

            val bindingA = handler.createEntityBinding(docA)
            handler.insertText(docA, handler.serializeToText(docA).length, "\n\nAdditional markdown paragraph.")

            val sliceBytes = bindingA.encodeSliceSince(w1)
            assertNotNull(sliceBytes)
            val fullBytes = bindingA.encodeFullState()
            assertTrue(sliceBytes.size < fullBytes.size)

            val bindingB = handler.createEntityBinding(docB)
            val outcome = bindingB.decodeAndMerge(sliceBytes)
            assertTrue(outcome.changed)
            assertEquals("# Title\n\nParagraph text.\n\nAdditional markdown paragraph.", handler.serializeToText(docB))
        }

        test("compacts tombstones into FugueOp.Compact across Markdown rich text CRDT.") {
            val doc = handler.createDocument(replicaA)
            handler.insertText(doc, 0, "Line 1\nLine 2")
            handler.replaceText(doc, 6, 7, "") // Delete "\nLine 2"

            val stable = VersionVector(mapOf(replicaA to 1000L))
            val cut = CutFrontier(stableCut = stable, frontierMax = stable)

            val binding = handler.createEntityBinding(doc)
            val compactDeltaBytes = binding.compact(cut)
            assertNotNull(compactDeltaBytes)

            val ops = doc.currentState.fugue.baseSequence.operations()
            assertTrue(ops.any { it is FugueOp.Compact })
            assertEquals("Line 1", handler.serializeToText(doc))
        }

        test("falls back to full state when slicing across compaction boundary.") {
            val doc = handler.createDocument(replicaA)
            val staleWatermark = CausalWatermark()

            handler.insertText(doc, 0, "# Markdown heading")
            handler.replaceText(doc, 10, 8, "") // Delete " heading"
            val stable = VersionVector(mapOf(replicaA to 1000L))
            val binding = handler.createEntityBinding(doc)
            val compactResult = binding.compact(CutFrontier(stable, stable))
            assertNotNull(compactResult)

            handler.insertText(doc, doc.currentView.length, " updated")

            val sliceBytes = binding.encodeSliceSince(staleWatermark)
            assertNull(sliceBytes)
        }
    }

    testSuite("MdLdDocumentTypeHandler") {
        val handler = MdLdDocumentTypeHandler()

        test("encodes incremental slice since baseline watermark and merges cleanly.") {
            val docA = handler.createDocument(replicaA)
            handler.insertText(docA, 0, "Article Title")
            val w1 = docA.currentState.causalWatermark()

            val docB = handler.createDocument(replicaB)
            docB.piece(docA.currentState)

            val bindingA = handler.createEntityBinding(docA)
            handler.insertText(docA, docA.currentView.length, " and more body text.")

            val sliceBytes = bindingA.encodeSliceSince(w1)
            assertNotNull(sliceBytes)
            val fullBytes = bindingA.encodeFullState()
            assertTrue(sliceBytes.size < fullBytes.size)

            val bindingB = handler.createEntityBinding(docB)
            val outcome = bindingB.decodeAndMerge(sliceBytes)
            assertTrue(outcome.changed)
            assertEquals("Article Title and more body text.", handler.serializeToText(docB))
        }

        test("compacts tombstones into FugueOp.Compact across Markdown-LD rich text CRDT.") {
            val doc = handler.createDocument(replicaA)
            handler.insertText(doc, 0, "Initial Text Content")
            handler.replaceText(doc, 12, 8, "") // Delete " Content"

            val stable = VersionVector(mapOf(replicaA to 1000L))
            val cut = CutFrontier(stableCut = stable, frontierMax = stable)

            val binding = handler.createEntityBinding(doc)
            val compactDeltaBytes = binding.compact(cut)
            assertNotNull(compactDeltaBytes)

            val ops = doc.currentState.fugue.baseSequence.operations()
            assertTrue(ops.any { it is FugueOp.Compact })
        }

        test("falls back to full state when slicing across compaction boundary.") {
            val doc = handler.createDocument(replicaA)
            val staleWatermark = CausalWatermark()

            handler.insertText(doc, 0, "Details Content")
            handler.replaceText(doc, 7, 8, "") // Delete " Content"
            val stable = VersionVector(mapOf(replicaA to 1000L))
            val binding = handler.createEntityBinding(doc)
            val compactResult = binding.compact(CutFrontier(stable, stable))
            assertNotNull(compactResult)

            handler.insertText(doc, doc.currentView.length, " Prefix")

            val sliceBytes = binding.encodeSliceSince(staleWatermark)
            assertNull(sliceBytes)
        }

        test("compact delta is minimal relative to full state on large compacted Markdown-LD document.") {
            val doc = handler.createDocument(replicaA)
            val body = "Paragraph body content. ".repeat(100)
            handler.insertText(doc, 0, body)
            handler.insertText(doc, doc.currentView.length, "obsolete")
            handler.replaceText(doc, body.length, 8, "")

            val stable = VersionVector(mapOf(replicaA to 10_000L))
            val binding = handler.createEntityBinding(doc)
            val fullBefore = binding.encodeFullState()
            val compactDelta = binding.compact(CutFrontier(stable, stable))
            assertNotNull(compactDelta)
            val fullAfter = binding.encodeFullState()

            assertTrue(
                compactDelta.size < fullAfter.size / 10,
                "Expected compact delta (${compactDelta.size}B) < 10% of full state (${fullAfter.size}B, before=${fullBefore.size}B)",
            )
        }
    }
}
