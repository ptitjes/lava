package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.TextEditor
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.identity.LavaDevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.util.runSuspendCatching
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val CooperativeCancellationTest by testSuite {
    testSuite("runSuspendCatching") {
        test("returns Result.success on normal completion.") {
            val result = runSuspendCatching { 42 }
            assertTrue(result.isSuccess)
            assertEquals(42, result.getOrNull())
        }

        test("catches Exception subclasses into Result.failure.") {
            val result = runSuspendCatching<Int> {
                throw IllegalArgumentException("domain failure")
            }
            assertTrue(result.isFailure)
            assertIs<IllegalArgumentException>(result.exceptionOrNull())
            assertEquals("domain failure", result.exceptionOrNull()?.message)
        }

        test("rethrows CancellationException instead of capturing it into Result.failure.") {
            assertFailsWith<CancellationException> {
                runSuspendCatching {
                    throw CancellationException("coroutine cancelled")
                }
            }
        }

        test("leaves Error subclasses uncaught.") {
            assertFailsWith<AssertionError> {
                runSuspendCatching {
                    throw AssertionError("fatal assertion error")
                }
            }
        }
    }

    testSuite("DevicePairingSession awaitCompletion cancellation") {
        test("cancelling caller job of hoster session awaitCompletion propagates CancellationException.") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val deviceRegistryStore = LavaDeviceRegistryStore(store, identityStore)
            val loom = InMemoryMeshLoom(PeerId("peer-cancel-host"))
            val coordinator = LavaDevicePairingCoordinator(loom, identityStore, deviceRegistryStore)

            try {
                val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
                val session = coordinator.startPairingHostSession(payload)
                val started = CompletableDeferred<Unit>()
                var caughtCancellation: CancellationException? = null
                var returnedResult: Result<Unit>? = null

                val waiterJob = launch {
                    try {
                        started.complete(Unit)
                        returnedResult = session.awaitCompletion(30.seconds)
                    } catch (c: CancellationException) {
                        caughtCancellation = c
                        throw c
                    }
                }

                started.await()
                waiterJob.cancel(CancellationException("Caller cancelled hoster awaitCompletion"))
                waiterJob.join()

                assertEquals(null, returnedResult, "awaitCompletion must not swallow caller cancellation into Result.failure")
                assertIs<CancellationException>(caughtCancellation)
                session.close()
            } finally {
                coordinator.close()
                identityStore.close()
            }
        }

        test("cancelling caller job of joiner session awaitCompletion propagates CancellationException.") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val deviceRegistryStore = LavaDeviceRegistryStore(store, identityStore)
            val loom = InMemoryMeshLoom(PeerId("peer-cancel-joiner"))
            val coordinator = LavaDevicePairingCoordinator(loom, identityStore, deviceRegistryStore)

            try {
                val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
                val session = coordinator.createPairingJoinerSession(payload)
                val started = CompletableDeferred<Unit>()
                var caughtCancellation: CancellationException? = null
                var returnedResult: Result<Unit>? = null

                val waiterJob = launch {
                    try {
                        started.complete(Unit)
                        returnedResult = session.awaitCompletion(30.seconds)
                    } catch (c: CancellationException) {
                        caughtCancellation = c
                        throw c
                    }
                }

                started.await()
                waiterJob.cancel(CancellationException("Caller cancelled joiner awaitCompletion"))
                waiterJob.join()

                assertEquals(null, returnedResult, "awaitCompletion must not swallow caller cancellation into Result.failure")
                assertIs<CancellationException>(caughtCancellation)
                session.close()
            } finally {
                coordinator.close()
                identityStore.close()
            }
        }
    }

    testSuite("DocumentStore teardown") {
        test("closing DocumentStore flushes pending edits and saves managed documents.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = ReplicaId("peer-teardown"))
            ws.treeStore.createRoot("Workspace", rootId = RootId("root-teardown"))
            val documentStore = ws.documentStore

            val lease = documentStore.acquireLease(DocId("doc-teardown"), DocTypeIds.Text)
            val doc = lease.document

            // Perform direct unpersisted mutation on document to verify close() flushes and saves it
            @Suppress("UNCHECKED_CAST")
            (doc as io.github.ptitjes.lava.core.document.Document<*, TextRope<Unit>, TextEditor<Unit>>).edit {
                insert(0, "X")
            }
            doc.edit { insert(1, "Y") }
            doc.edit { insert(2, "Z") }

            documentStore.close()

            assertEquals(1, doc.undoStackDepth(), "Active undo group must be flushed on close()")

            until(5.seconds) {
                loadTextDocument(store, DocId("doc-teardown"), ReplicaId("peer-teardown"))?.currentView?.text() == "XYZ"
            }
            val loaded = loadTextDocument(store, DocId("doc-teardown"), ReplicaId("peer-teardown"))
            assertEquals("XYZ", loaded?.currentView?.text())

            ws.close()
        }
    }
}
