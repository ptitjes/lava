package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.SpanId
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private data class DummyPayload(val value: String) : Quilted<DummyPayload> {
    override fun piece(other: DummyPayload): DummyPayload =
        if (value >= other.value) this else other
}

val DocumentTest by testSuite {
    testSuite("Document Reactive Flows and Visibility Invariants") {
        test("Text updates stateFlow, patches on local edits/undo/redo, and mutations on local and remote edits.") {
            val docA = Text("peer-a")
            val docB = Text("peer-b")

            val patchesEmitted = mutableListOf<String>()
            val mutationsEmitted = mutableListOf<String>()

            val jobPatches = launch {
                docA.patches.collect { patch ->
                    patchesEmitted.add(patch.delta.text())
                }
            }

            val jobMutations = launch {
                docA.mutations.collect { state ->
                    mutationsEmitted.add(state.text())
                }
            }

            yield()

            assertEquals("", docA.state.value.text())
            assertEquals("", docA.currentView.text())
            assertEquals(0, docA.currentView.length)

            // Local insert via transactional edit
            docA.edit {
                insert(0, "Hi")
            }
            docA.flushActiveGroup()

            assertEquals("Hi", docA.state.value.text())
            assertEquals("Hi", docA.view.value.text())
            assertEquals("Hi", docA.currentView.text())
            assertEquals(2, docA.currentView.length)

            // Undo
            assertTrue(docA.undo())
            assertEquals("", docA.state.value.text())
            assertEquals("", docA.view.value.text())

            // Redo
            assertTrue(docA.redo())
            assertEquals("Hi", docA.state.value.text())
            assertEquals("Hi", docA.view.value.text())

            // Remote edit merge via piece
            docB.edit {
                insert(0, "Yo")
            }
            docA.piece(docB.currentState)
            assertEquals(true, docA.currentView.text().contains("Yo"))
            assertEquals(docA.state.value.text(), docA.currentView.text())

            yield()

            jobPatches.cancel()
            jobMutations.cancel()

            assertTrue(patchesEmitted.isNotEmpty())
            assertTrue(mutationsEmitted.isNotEmpty())
        }

        test("RichText updates state, patches, and mutations, encapsulating FugueId.") {
            val doc = RichText<DummyPayload>("peer-rt")

            assertEquals("", doc.state.value.text())
            assertEquals(0, doc.currentView.length)

            doc.edit {
                insert(0, "Hello")
            }
            assertEquals("Hello", doc.currentView.text())
            assertEquals(5, doc.currentView.length)

            doc.edit {
                addSpan(
                    range = 0..<5,
                    attributes = DummyPayload("bold"),
                    expand = ExpandBehavior.Both,
                    spanId = SpanId("span-1"),
                )
            }

            // Spans are queryable via SpanId and visible character coordinates only
            val span = doc.currentView.spanById(SpanId("span-1"))
            assertEquals(0, span?.start)
            assertEquals(5, span?.end)
            assertEquals(DummyPayload("bold"), span?.payload)

            // Update span payload
            val updated = doc.edit {
                updateSpan(SpanId("span-1"), DummyPayload("bold-italic"))
            }
            assertTrue(updated)
            assertEquals(DummyPayload("bold-italic"), doc.currentView.spanById(SpanId("span-1"))?.payload)

            // Delete anchor pair
            val removed = doc.edit {
                removeSpan(SpanId("span-1"))
            }
            assertTrue(removed)
            assertEquals(null, doc.currentView.spanById(SpanId("span-1")))

            // Undo restores the span
            assertTrue(doc.undo())
            assertEquals(0, doc.currentView.spanById(SpanId("span-1"))?.start)
            assertEquals(5, doc.currentView.spanById(SpanId("span-1"))?.end)
        }

        test("Transact and edit(coalesce = true/false) group multiple edits into a single atomic undo unit and single Patch emission.") {
            val doc = Text("peer-tx")
            val patches = mutableListOf<String>()
            val job = launch {
                doc.patches.collect { patches.add(it.delta.text()) }
            }
            yield()

            doc.edit {
                insert(0, "First ")
                insert(6, "Second ")
                insert(13, "Third")
            }
            yield()

            assertEquals("First Second Third", doc.currentView.text())
            assertEquals(1, doc.undoStackDepth())
            assertEquals(1, patches.size)

            assertTrue(doc.undo())
            assertEquals("", doc.currentView.text())

            assertTrue(doc.redo())
            assertEquals("First Second Third", doc.currentView.text())

            job.cancel()
        }

        test("UndoManager respects 200-group cap and breaks on punctuation boundaries.") {
            var time = 1000L
            val doc = Text(ReplicaId("peer-cap"), clock = { time })

            // Word 1: "abc"
            doc.edit { insert(0, "a") }
            doc.edit { insert(1, "b") }
            doc.edit { insert(2, "c") }
            assertEquals(1, doc.undoStackDepth())

            // Punctuation space breaks boundary and flushes previous group into undo stack
            doc.edit { insert(3, " ") }
            assertEquals(1, doc.undoStackDepth())

            // Word 2: "def"
            doc.edit { insert(4, "d") }
            assertEquals(2, doc.undoStackDepth())

            // Test 200-group cap
            for (i in 0 until 250) {
                time += 1000L // Exceed 750ms so each edit is a separate group
                doc.edit { insert(length, (('a'.code + (i % 26)).toChar()).toString()) }
            }
            doc.flushActiveGroup()

            assertEquals(200, doc.undoStackDepth())
        }

        test("Text.undo() and Text.redo() after causal compaction filter compacted IDs cleanly and undo/redo active entities.") {
            val peerA = ReplicaId("peer-a")
            val doc = Text(peerA)

            // Step 1: Insert "Hello"
            doc.edit(coalesce = false) { insert(0, "Hello") }

            // Step 2: Insert " World"
            doc.edit(coalesce = false) { insert(5, " World") }

            // Step 3: Delete " World" (tombstones recorded in undo group)
            doc.edit(coalesce = false) { delete(5 until 11) }
            assertEquals("Hello", doc.currentView.text())

            // Compact the tombstones for " World"
            val vector = VersionVector(mapOf(peerA to 100L))
            val (compactedCrdt, _) = doc.currentState.compact(vector, vector, vector)
            assertNotNull(compactedCrdt)
            doc.piece(compactedCrdt)
            assertEquals("Hello", doc.currentView.text())

            // Step 4: Insert " Kotlin"
            doc.edit(coalesce = false) { insert(5, " Kotlin") }
            assertEquals("Hello Kotlin", doc.currentView.text())

            // Undo Step 4 (active non-compacted edit): removes " Kotlin"
            assertTrue(doc.undo())
            assertEquals("Hello", doc.currentView.text())

            // Undo Step 3 (deletion of " World", whose IDs were causally compacted):
            // Compacted IDs are filtered out cleanly without throwing
            assertTrue(doc.undo())
            assertEquals("Hello", doc.currentView.text())

            // Undo Step 2 (insertion of " World", whose IDs were causally compacted):
            // Compacted IDs are filtered out cleanly without throwing
            assertTrue(doc.undo())
            assertEquals("Hello", doc.currentView.text())

            // Undo Step 1 (insertion of "Hello", active non-compacted):
            assertTrue(doc.undo())
            assertEquals("", doc.currentView.text())

            // Redo Step 1: restores "Hello"
            assertTrue(doc.redo())
            assertEquals("Hello", doc.currentView.text())
        }
    }
}
