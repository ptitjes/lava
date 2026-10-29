package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.FileSystemDurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.ext.tree.StoreKey
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
val DispatcherConfinementAndMainSafetyTest by testSuite {
    testSuite("StandardTestDispatcher repository determinism") {
        test("executes TreeRepository, DocumentRepository, AccessRepository, IdentityRepository, and DocumentSessionManager deterministically on StandardTestDispatcher.") {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val testDispatcher = StandardTestDispatcher(scheduler)
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(
                store = store,
                peerId = "peer-test-disp",
                dispatcher = testDispatcher,
            )

            try {
                // Advance initial repository startup jobs
                scheduler.runCurrent()

                // 1. IdentityRepository executes on injected StandardTestDispatcher
                val identityDeferred = async(testDispatcher) {
                    ws.identityRepository.getOrCreateIdentity()
                }
                assertFalse(identityDeferred.isCompleted, "Work on StandardTestDispatcher should not complete before advancing scheduler")
                scheduler.runCurrent()
                val identity = identityDeferred.await()
                assertTrue(identity.userId.isNotBlank())

                // 2. TreeRepository executes on injected StandardTestDispatcher
                val treeEvents = mutableListOf<TreeChangeEvent>()
                val treeCollector = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    ws.treeRepository.treeEvents.collect { treeEvents.add(it) }
                }

                val rootDeferred = async(testDispatcher) {
                    ws.treeRepository.createRoot("Deterministic Vault", rootId = "root-det")
                }
                scheduler.runCurrent()
                val root = rootDeferred.await()
                assertEquals("root-det", root.rootId)
                assertEquals("Deterministic Vault", root.name)

                val docRefDeferred = async(testDispatcher) {
                    ws.treeRepository.createDocRef("root-det", "doc-det-1", "Deterministic.md")
                }
                scheduler.runCurrent()
                val docRef = docRefDeferred.await()
                assertEquals("doc-det-1", docRef.docId)
                assertTrue(treeEvents.any { it is TreeChangeEvent.DocRefCreated && it.docId == "doc-det-1" })

                // 3. DocumentSessionManager and DocumentRepository execute on injected StandardTestDispatcher
                val docEvents = mutableListOf<DocumentChangeEvent>()
                val docCollector = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    ws.documentRepository.documentEvents.collect { docEvents.add(it) }
                }

                val sessionDeferred = async(testDispatcher) {
                    ws.documentRepository.acquireSession("root-det", "doc-det-1")
                }
                scheduler.runCurrent()
                val handle = sessionDeferred.await()
                assertEquals("Deterministic.md", handle.session.title)

                val insertDeferred = async(testDispatcher) {
                    handle.session.insertText(0, "Hello StandardTestDispatcher")
                }
                scheduler.runCurrent()
                insertDeferred.await()

                assertEquals("Hello StandardTestDispatcher", handle.session.contentState.value.text)
                assertTrue(docEvents.any { it is DocumentChangeEvent.ContentChanged && it.markdownText == "Hello StandardTestDispatcher" })

                // 4. AccessRepository executes on injected StandardTestDispatcher
                val grantDeferred = async(testDispatcher) {
                    ws.accessRepository.grantAccess("root-det", "collaborator-1", AccessRole.Editor)
                }
                scheduler.runCurrent()
                grantDeferred.await()

                val policyFlow = ws.accessRepository.observeAccessPolicy("root-det")
                scheduler.runCurrent()
                assertTrue(policyFlow.value.members.any { it.userId == "collaborator-1" && it.role == AccessRole.Editor })

                val ratchetDeferred = async(testDispatcher) {
                    ws.accessRepository.revokeAccess("root-det", "collaborator-1")
                }
                scheduler.runCurrent()
                val ratchet = ratchetDeferred.await()
                assertNotNull(ratchet)
                assertTrue(ratchet.newEpoch > ratchet.previousEpoch)

                handle.close()
                scheduler.runCurrent()
                treeCollector.cancel()
                docCollector.cancel()
            } finally {
                ws.close()
                scheduler.runCurrent()
            }
        }
    }

    testSuite("FileSystemDurableStore ioDispatcher confinement") {
        test("confines blocking read, writeAtomically, list, and delete operations to injected ioDispatcher.") {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val ioDispatcher = StandardTestDispatcher(scheduler)
            val tempRoot = Path(SystemTemporaryDirectory, "lava-fs-store-test-${Random.nextInt(100_000, 999_999)}")
            val store = FileSystemDurableStore(
                rootDirectory = tempRoot,
                fileSystem = SystemFileSystem,
                ioDispatcher = ioDispatcher,
            )

            try {
                val key = StoreKey("roots/root-1/manifest.json")
                val payload = """{"rootId":"root-1","name":"Test"}""".encodeToByteArray()

                val writeJob = launch(ioDispatcher) {
                    store.writeAtomically(key, payload)
                }
                assertFalse(writeJob.isCompleted, "writeAtomically must dispatch onto ioDispatcher")
                scheduler.runCurrent()
                assertTrue(writeJob.isCompleted)

                val readDeferred = async(ioDispatcher) {
                    store.read(key)
                }
                scheduler.runCurrent()
                val readBytes = readDeferred.await()
                assertNotNull(readBytes)
                assertTrue(payload.contentEquals(readBytes))

                val listDeferred = async(ioDispatcher) {
                    store.list("roots/")
                }
                scheduler.runCurrent()
                val listedKeys = listDeferred.await()
                assertEquals(listOf(key), listedKeys)

                val deleteJob = launch(ioDispatcher) {
                    store.delete(key)
                }
                scheduler.runCurrent()
                assertTrue(deleteJob.isCompleted)

                val afterDeleteDeferred = async(ioDispatcher) {
                    store.read(key)
                }
                scheduler.runCurrent()
                assertEquals(null, afterDeleteDeferred.await())
            } finally {
                store.close()
            }
        }
    }
}
