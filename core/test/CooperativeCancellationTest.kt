package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.DevicePairingHoster
import io.github.ptitjes.lava.core.repository.DevicePairingJoiner
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.session.DocumentSessionStatus
import io.github.ptitjes.lava.core.util.runSuspendCatching
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import io.github.ptitjes.lava.core.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
        test("cancelling caller job of DevicePairingHoster.awaitCompletion propagates CancellationException.") {
            val store = InMemoryDurableStore()
            val identityRepo = LavaIdentityRepository(store)
            val loom = InMemoryMeshLoom(PeerId("peer-cancel-host"))
            val hoster = DevicePairingHoster(loom = loom, identityRepository = identityRepo)

            try {
                val payload = identityRepo.generatePairingPayload(ttlSeconds = 180)
                val session = hoster.startHosting(payload)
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
            } finally {
                hoster.close()
                identityRepo.close()
            }
        }

        test("cancelling caller job of DevicePairingJoiner.awaitCompletion propagates CancellationException.") {
            val store = InMemoryDurableStore()
            val identityRepo = LavaIdentityRepository(store)
            val loom = InMemoryMeshLoom(PeerId("peer-cancel-joiner"))
            val joiner = DevicePairingJoiner(loom = loom, identityRepository = identityRepo)

            try {
                val payload = identityRepo.generatePairingPayload(ttlSeconds = 180)
                val session = joiner.startJoining(payload)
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
            } finally {
                joiner.close()
                identityRepo.close()
            }
        }
    }

    testSuite("DocumentSessionManager teardown") {
        test("closing DocumentSessionManager flushes pending edits and disposes open DocumentSession instances.") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-teardown")
            ws.treeRepository.createRoot("Workspace", rootId = "root-teardown")
            val sessionManager = ws.sessionManager

            val handle = sessionManager.acquireSession("root-teardown", "doc-teardown")
            val session = handle.session
            assertEquals(DocumentSessionStatus.ACTIVE, session.status.value)

            // Perform direct unpersisted mutation on document to verify close() flushes and saves it
            session.document.insertChar(0, 'X')
            session.document.insertChar(1, 'Y')
            session.document.insertChar(2, 'Z')

            sessionManager.close()

            assertTrue(session.isDisposed, "Open DocumentSession must be marked DISPOSED when DocumentSessionManager closes")
            assertEquals(DocumentSessionStatus.DISPOSED, session.status.value)
            assertTrue(sessionManager.activeSessions.value.isEmpty(), "activeSessions must be empty after close()")
            assertEquals(1, session.document.undoStackDepth(), "Active undo group must be flushed on close()")

            until(5.seconds) {
                io.github.ptitjes.lava.core.persistence.loadTextDocument(store, "doc-teardown", "peer-teardown")?.text() == "XYZ"
            }
            val loaded = io.github.ptitjes.lava.core.persistence.loadTextDocument(store, "doc-teardown", "peer-teardown")
            assertEquals("XYZ", loaded?.text())

            ws.close()
        }
    }
}
