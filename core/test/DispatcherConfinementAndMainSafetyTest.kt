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
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.tree.DurableStoreKeys
import io.github.ptitjes.lava.core.tree.FileSystemDurableStore
import io.github.ptitjes.lava.core.tree.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.StoreKey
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

    testSuite("Repository-scoped durable mutations and cohesive document replacement") {
        test("completes moveNodeAcrossRoots, revokeAccess, and replaceText atomically when caller Job is cancelled mid-flight.") {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val testDispatcher = StandardTestDispatcher(scheduler)
            var docContentWrites = 0
            val delegateStore = InMemoryDurableStore()
            val store = object : io.github.ptitjes.lava.core.tree.DurableStore by delegateStore {
                override suspend fun writeAtomically(key: StoreKey, bytes: ByteArray) {
                    if (key == DurableStoreKeys.docContent("doc-move-1")) {
                        docContentWrites++
                    }
                    delegateStore.writeAtomically(key, bytes)
                }
            }
            val ws = TestLavaWorkspace(
                store = store,
                peerId = "peer-atomic-mut",
                dispatcher = testDispatcher,
            )

            try {
                scheduler.runCurrent()

                // Setup initial roots and document
                val setupJob = launch(testDispatcher) {
                    ws.treeRepository.createRoot("Source Vault", "root-src")
                    ws.treeRepository.createRoot("Target Vault", "root-dst")
                    ws.treeRepository.createDocRef("root-src", "doc-move-1", "Movable.md")
                    ws.accessRepository.grantAccess("root-src", "collab-revoke", AccessRole.Editor)
                }
                scheduler.runCurrent()
                assertTrue(setupJob.isCompleted)

                val srcTree = ws.treeRepository.observeTree("root-src")
                val dstTree = ws.treeRepository.observeTree("root-dst")
                scheduler.runCurrent()
                val nodeToMove = srcTree.value.first { it.name == "Movable.md" }.nodeId

                // 1. Launch moveNodeAcrossRoots in a caller Job and cancel the caller Job immediately before testDispatcher runs the async work
                val moveCallerJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    ws.treeRepository.moveNodeAcrossRoots(
                        sourceRootId = "root-src",
                        nodeId = nodeToMove,
                        targetRootId = "root-dst",
                        targetParentId = null,
                        sortOrder = 1.0,
                    )
                }
                moveCallerJob.cancel()
                scheduler.runCurrent()

                assertFalse(srcTree.value.any { it.name == "Movable.md" }, "Source root must not retain moved node")
                assertTrue(dstTree.value.any { it.name == "Movable.md" }, "Target root must contain moved node")

                // 2. Launch revokeAccess in a caller Job and cancel the caller Job mid-flight
                val revokeCallerJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    ws.accessRepository.revokeAccess("root-src", "collab-revoke")
                }
                revokeCallerJob.cancel()
                scheduler.runCurrent()

                val policyState = ws.accessRepository.observeAccessPolicy("root-src").value
                assertTrue(policyState.epoch >= 2L, "Epoch must ratchet even if caller Job is cancelled")
                assertTrue(policyState.members.any { it.userId == "collab-revoke" && it.isRevoked }, "Member must be marked revoked")

                // 3. Atomic replaceRange / replaceText within one UndoGroup, one DurableStore write, and one ContentChanged emission
                val docEvents = mutableListOf<DocumentChangeEvent.ContentChanged>()
                val collectorJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    ws.documentRepository.documentEvents.collect { ev ->
                        if (ev is DocumentChangeEvent.ContentChanged && ev.docId == "doc-move-1") {
                            docEvents.add(ev)
                        }
                    }
                }

                val sessionJob = async(testDispatcher) {
                    ws.documentRepository.acquireSession("root-dst", "doc-move-1")
                }
                scheduler.runCurrent()
                val handle = sessionJob.await()

                val initInsertJob = launch(testDispatcher) {
                    ws.documentRepository.insertText("root-dst", "doc-move-1", 0, "Initial content")
                }
                scheduler.runCurrent()
                assertTrue(initInsertJob.isCompleted)
                docEvents.clear()
                docContentWrites = 0

                // Launch replaceText in a caller Job and cancel the caller Job mid-flight
                val replaceCallerJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    ws.documentRepository.replaceText("root-dst", "doc-move-1", "# HeadingReplaced content")
                }
                replaceCallerJob.cancel()
                scheduler.runCurrent()

                assertEquals("# HeadingReplaced content", handle.session.contentState.value.text)
                assertEquals(1, docContentWrites, "replaceText must perform exactly one DurableStore docContent write")
                assertEquals(1, docEvents.size, "replaceText must emit exactly one ContentChanged event")

                // Verify single undo group: one undo restores "Initial content"
                val undoDeferred = async(testDispatcher) {
                    ws.documentRepository.undo("root-dst", "doc-move-1")
                }
                scheduler.runCurrent()
                assertTrue(undoDeferred.await())
                assertEquals("Initial content", handle.session.contentState.value.text)

                handle.close()
                scheduler.runCurrent()
                collectorJob.cancel()
            } finally {
                ws.close()
                scheduler.runCurrent()
            }
        }
    }

    testSuite("Lock-free AtomicReference state and idempotent observe* flows") {
        test("observeTree, observeDocument, and observeAccessPolicy are idempotent and only trigger initial load once per key.") {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val testDispatcher = StandardTestDispatcher(scheduler)
            var manifestReads = 0
            var docReads = 0
            var policyReads = 0
            val delegate = InMemoryDurableStore()
            val countingStore = object : io.github.ptitjes.lava.core.tree.DurableStore by delegate {
                override suspend fun read(key: StoreKey): ByteArray? {
                    if (key == DurableStoreKeys.rootManifest("root-idem")) manifestReads++
                    if (key == DurableStoreKeys.docContent("doc-idem")) docReads++
                    if (key == DurableStoreKeys.rootPolicy("root-idem")) policyReads++
                    return delegate.read(key)
                }
            }

            val ws = TestLavaWorkspace(
                store = countingStore,
                peerId = "peer-idem",
                dispatcher = testDispatcher,
            )

            try {
                scheduler.runCurrent()
                manifestReads = 0
                docReads = 0
                policyReads = 0

                // Call observeTree 5 times for the same rootId
                val treeFlows = (1..5).map { ws.treeRepository.observeTree("root-idem") }
                scheduler.runCurrent()
                assertEquals(1, manifestReads, "observeTree must only trigger one initial load for root-idem")

                // Call observeDocument 5 times for the same docId
                val docFlows = (1..5).map { ws.documentRepository.observeDocument("root-idem", "doc-idem") }
                scheduler.runCurrent()
                assertEquals(1, docReads, "observeDocument must only trigger one initial load for doc-idem")

                // Call observeAccessPolicy 5 times for the same rootId
                val policyFlows = (1..5).map { ws.accessRepository.observeAccessPolicy("root-idem") }
                scheduler.runCurrent()
                assertEquals(1, policyReads, "observeAccessPolicy must only trigger one initial load for root-idem")
            } finally {
                ws.close()
                scheduler.runCurrent()
            }
        }
    }
}
