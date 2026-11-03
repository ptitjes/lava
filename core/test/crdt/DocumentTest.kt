package io.github.ptitjes.lava.core.crdt

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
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
            assertEquals("", docA.currentRope.text())
            assertEquals("", docA.text())
            assertEquals(0, docA.length)

            // Local insert via transactional edit
            docA.edit {
                insert(0, "Hi")
            }
            docA.flushActiveGroup()

            assertEquals("Hi", docA.state.value.text())
            assertEquals("Hi", docA.rope.value.text())
            assertEquals("Hi", docA.currentRope.text())
            assertEquals("Hi", docA.text())
            assertEquals(2, docA.length)

            // Undo
            assertTrue(docA.undo())
            assertEquals("", docA.state.value.text())
            assertEquals("", docA.rope.value.text())

            // Redo
            assertTrue(docA.redo())
            assertEquals("Hi", docA.state.value.text())
            assertEquals("Hi", docA.rope.value.text())

            // Remote edit merge via piece
            docB.edit {
                insert(0, "Yo")
            }
            docA.piece(docB.currentState)
            assertEquals(true, docA.text().contains("Yo"))
            assertEquals(docA.text(), docA.currentRope.text())

            yield()

            jobPatches.cancel()
            jobMutations.cancel()

            assertTrue(patchesEmitted.isNotEmpty())
            assertTrue(mutationsEmitted.isNotEmpty())
        }

        test("RichText updates state, patches, and mutations, encapsulating FugueId.") {
            val doc = RichText<DummyPayload>("peer-rt")

            assertEquals("", doc.state.value.text())
            assertEquals(0, doc.length)

            doc.edit {
                insert(0, "Hello")
            }
            assertEquals("Hello", doc.text())
            assertEquals(5, doc.length)

            doc.edit {
                addSpan(
                    range = 0..<5,
                    attributes = DummyPayload("bold"),
                    expand = ExpandBehavior.Both,
                    spanId = SpanId("span-1"),
                )
            }

            // Spans are queryable via SpanId and visible character coordinates only
            val span = doc.spanById(SpanId("span-1"))
            assertEquals(0, span?.start)
            assertEquals(5, span?.end)
            assertEquals(DummyPayload("bold"), span?.payload)

            // Update span payload
            val updated = doc.edit {
                updateSpan(SpanId("span-1"), DummyPayload("bold-italic"))
            }
            assertTrue(updated)
            assertEquals(DummyPayload("bold-italic"), doc.spanById(SpanId("span-1"))?.payload)

            // Delete anchor pair
            val removed = doc.edit {
                removeSpan(SpanId("span-1"))
            }
            assertTrue(removed)
            assertEquals(null, doc.spanById(SpanId("span-1")))

            // Undo restores the span
            assertTrue(doc.undo())
            assertEquals(0, doc.spanById(SpanId("span-1"))?.start)
            assertEquals(5, doc.spanById(SpanId("span-1"))?.end)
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

            assertEquals("First Second Third", doc.text())
            assertEquals("First Second Third", doc.currentRope.text())
            assertEquals(1, doc.undoStackDepth())
            assertEquals(1, patches.size)

            assertTrue(doc.undo())
            assertEquals("", doc.text())
            assertEquals("", doc.currentRope.text())

            assertTrue(doc.redo())
            assertEquals("First Second Third", doc.text())
            assertEquals("First Second Third", doc.currentRope.text())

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
    }
}
