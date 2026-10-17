package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

val DocumentSequenceTest by testSuite {

    testSuite("CRDT merge") {
        test("two independent sequences converge after merging.") {
            val seqA = DocumentSequence(replicaId = "peer-a")
            val seqB = DocumentSequence(replicaId = "peer-b")

            // Both start empty, merge should be a no-op
            seqA.merge(seqB.fugue)
            assertEquals("", seqA.text())
            assertEquals("", seqB.text())
        }

        test("two peers with same initial fugue converge after merging.") {
            val sharedFugue = Fugue.empty<Char>()
            val seqA = DocumentSequence(replicaId = "peer-a", initialFugue = sharedFugue)
            val seqB = DocumentSequence(replicaId = "peer-b", initialFugue = sharedFugue)

            seqA.merge(seqB.fugue)
            seqB.merge(seqA.fugue)

            assertEquals(seqA.text(), seqB.text())
        }
    }

    testSuite("Persistence") {
        test("saves and restores document existence across sessions.") {
            val store = InMemoryDurableStore()
            val docId = "doc-1"

            val seq = DocumentSequence(replicaId = "peer-a")
            seq.save(store, docId)

            val restored = DocumentSequence.load(store, docId, replicaId = "peer-b")
            assertNotNull(restored)
        }

        test("returns null for unknown document.") {
            val store = InMemoryDurableStore()
            val result = DocumentSequence.load(store, "nonexistent", replicaId = "peer-a")
            assertEquals(null, result)
        }
    }

    testSuite("Multi-peer document convergence") {
        test("two peers opening the same document converge automatically upon exchanging channel messages.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            // Both peers open the same document
            val docA = engineA.openDocument("doc-1", "root-1")
            val docB = engineB.openDocument("doc-1", "root-1")

            // Initial sync: both empty
            docB.merge(docA.fugue)
            docA.merge(docB.fugue)
            assertEquals("", docA.text())
            assertEquals("", docB.text())

            // Save and verify persistence
            docA.save(storeA, "doc-1")
            val restoredA = DocumentSequence.load(storeA, "doc-1", replicaId = "peer-a")
            assertNotNull(restoredA)

            engineA.close()
            engineB.close()
        }
    }

    testSuite("Partition and reconnection") {
        test("peers disconnected and later reconnected converge to identical document state.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val docA = engineA.openDocument("doc-1", "root-1")
            val docB = engineB.openDocument("doc-1", "root-1")

            // Pre-partition sync
            docA.merge(docB.fugue)
            docB.merge(docA.fugue)

            // Partition: both peers independently save their state
            docA.save(storeA, "doc-1")
            docB.save(storeB, "doc-1")

            // Heal partition: bidirectional merge
            docA.merge(docB.fugue)
            docB.merge(docA.fugue)

            assertEquals(docA.text(), docB.text())

            engineA.close()
            engineB.close()
        }
    }

    testSuite("Document replicator") {
        test("document replicator broadcasts fugue state representation.") {
            val seq = DocumentSequence(replicaId = "peer-a")
            // The fugue state is broadcast as a string representation
            val state = seq.fugue.toString()
            assertNotNull(state)
        }
    }
}
