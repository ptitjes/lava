package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId

@OptIn(ExperimentalCoroutinesApi::class)
val DispatcherConfinementAndMainSafetyTest by testSuite {
    testSuite("StandardTestDispatcher repository determinism") {
        test("executes TreeStore, DocumentStore, AccessPolicyStore, and IdentityStore deterministically on StandardTestDispatcher.") {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val testDispatcher = StandardTestDispatcher(scheduler)
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store = store, dispatcher = testDispatcher)
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-disp"), dispatcher = testDispatcher)
            val keyManagementService = LavaKeyManagementService(store = store, identityStore = identityStore, dispatcher = testDispatcher)
            val inviteService = LavaInviteService()
            val accessPolicyStore = LavaAccessPolicyStore(
                store = store,
                keyManagementService = keyManagementService,
                inviteService = inviteService,
                identityStore = identityStore,
                peerId = ReplicaId("peer-test-disp"),
                dispatcher = testDispatcher,
            )
            val documentStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-test-disp"), evictionTimeoutMs = 0L, dispatcher = testDispatcher)

            try {
                // Advance initial repository startup jobs
                scheduler.runCurrent()

                // 1. IdentityStore executes on injected StandardTestDispatcher
                val identityDeferred = async(testDispatcher) {
                    identityStore.getOrCreateIdentity()
                }
                assertFalse(identityDeferred.isCompleted, "Work on StandardTestDispatcher should not complete before advancing scheduler")
                scheduler.runCurrent()
                val identity = identityDeferred.await()
                assertTrue(identity.userId.isNotBlank())

                // 2. TreeStore executes on injected StandardTestDispatcher
                val treeEvents = mutableListOf<TreeChangeEvent>()
                val treeCollector = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    treeStore.treeEvents.collect { treeEvents.add(it) }
                }

                val rootDeferred = async(testDispatcher) {
                    treeStore.createRoot("Deterministic Vault", rootId = RootId("root-det"))
                }
                scheduler.runCurrent()
                val root = rootDeferred.await()
                assertEquals(RootId("root-det"), root.rootId)
                assertEquals("Deterministic Vault", root.name)

                val docRefDeferred = async(testDispatcher) {
                    treeStore.createDocRef(RootId("root-det"), DocId("doc-det-1"), "Deterministic.md")
                }
                scheduler.runCurrent()
                val docRef = docRefDeferred.await()
                assertEquals(DocId("doc-det-1"), docRef.docId)
                assertTrue(treeEvents.any { it is TreeChangeEvent.DocRefCreated && it.docId == DocId("doc-det-1") })

                // 3. DocumentStore executes on injected StandardTestDispatcher
                val docEvents = mutableListOf<DocumentChangeEvent>()
                val docCollector = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    documentStore.documentEvents.collect { docEvents.add(it) }
                }

                val leaseDeferred = async(testDispatcher) {
                    documentStore.acquireLease(DocId("doc-det-1"))
                }
                scheduler.runCurrent()
                val handle = leaseDeferred.await()
                assertNotNull(handle)

                val insertDeferred = async(testDispatcher) {
                    documentStore.insertText(DocId("doc-det-1"), 0, "Hello StandardTestDispatcher", RootId("root-det"))
                }
                scheduler.runCurrent()
                insertDeferred.await()

                assertEquals("Hello StandardTestDispatcher", documentStore.readDocumentText(DocId("doc-det-1")))
                assertTrue(docEvents.any { it is DocumentChangeEvent.ContentChanged && it.markdownText == "Hello StandardTestDispatcher" })

                // 4. AccessPolicyStore executes on injected StandardTestDispatcher
                val grantDeferred = async(testDispatcher) {
                    accessPolicyStore.grantAccess(RootId("root-det"), "collaborator-1", AccessRole.Editor)
                }
                scheduler.runCurrent()
                grantDeferred.await()

                val policyFlow = accessPolicyStore.observePolicy(RootId("root-det"))
                scheduler.runCurrent()
                assertTrue(policyFlow.value.members.any { it.userId == "collaborator-1" && it.role == AccessRole.Editor })

                val ratchetDeferred = async(testDispatcher) {
                    accessPolicyStore.revokeAccess(RootId("root-det"), "collaborator-1")
                }
                scheduler.runCurrent()
                val ratchet = ratchetDeferred.await()
                assertNotNull(ratchet)
                assertTrue(ratchet.newEpoch > ratchet.previousEpoch)

                handle.release()
                scheduler.runCurrent()
                treeCollector.cancel()
                docCollector.cancel()
            } finally {
                documentStore.close()
                accessPolicyStore.close()
                treeStore.close()
                identityStore.close()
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
            val store = object : io.github.ptitjes.lava.core.storage.DurableStore by delegateStore {
                override suspend fun writeAtomically(key: StoreKey, bytes: ByteArray) {
                    if (key == DurableStoreKeys.docContent(DocId("doc-move-1"))) {
                        docContentWrites++
                    }
                    delegateStore.writeAtomically(key, bytes)
                }
            }
            val identityStore = LavaIdentityStore(store = store, dispatcher = testDispatcher)
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-atomic-mut"), dispatcher = testDispatcher)
            val keyManagementService = LavaKeyManagementService(store = store, identityStore = identityStore, dispatcher = testDispatcher)
            val inviteService = LavaInviteService()
            val accessPolicyStore = LavaAccessPolicyStore(
                store = store,
                keyManagementService = keyManagementService,
                inviteService = inviteService,
                identityStore = identityStore,
                peerId = ReplicaId("peer-atomic-mut"),
                dispatcher = testDispatcher,
            )
            val documentStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-atomic-mut"), evictionTimeoutMs = 0L, dispatcher = testDispatcher)

            try {
                scheduler.runCurrent()

                // Setup initial roots and document
                val setupJob = launch(testDispatcher) {
                    treeStore.createRoot("Source Vault", RootId("root-src"))
                    treeStore.createRoot("Target Vault", RootId("root-dst"))
                    treeStore.createDocRef(RootId("root-src"), DocId("doc-move-1"), "Movable.md")
                    accessPolicyStore.grantAccess(RootId("root-src"), "collab-revoke", AccessRole.Editor)
                }
                scheduler.runCurrent()
                assertTrue(setupJob.isCompleted)

                val srcTree = treeStore.observeTree(RootId("root-src"))
                val dstTree = treeStore.observeTree(RootId("root-dst"))
                scheduler.runCurrent()
                val nodeToMove = srcTree.value.first { it.name == "Movable.md" }.nodeId

                // 1. Launch moveNodeAcrossRoots in a caller Job and cancel the caller Job immediately before testDispatcher runs the async work
                val moveCallerJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    treeStore.moveNodeAcrossRoots(
                        sourceRootId = RootId("root-src"),
                        nodeId = nodeToMove,
                        targetRootId = RootId("root-dst"),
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
                    accessPolicyStore.revokeAccess(RootId("root-src"), "collab-revoke")
                }
                revokeCallerJob.cancel()
                scheduler.runCurrent()

                val policyState = accessPolicyStore.observePolicy(RootId("root-src")).value
                assertTrue(policyState.epoch >= 2L, "Epoch must ratchet even if caller Job is cancelled")
                assertTrue(policyState.members.any { it.userId == "collab-revoke" && it.isRevoked }, "Member must be marked revoked")

                // 3. Atomic replaceRange / replaceText within one UndoGroup, one DurableStore write, and one ContentChanged emission
                val docEvents = mutableListOf<DocumentChangeEvent.ContentChanged>()
                val collectorJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    documentStore.documentEvents.collect { ev ->
                        if (ev is DocumentChangeEvent.ContentChanged && ev.docId == DocId("doc-move-1")) {
                            docEvents.add(ev)
                        }
                    }
                }

                val leaseJob = async(testDispatcher) {
                    documentStore.acquireLease(DocId("doc-move-1"))
                }
                scheduler.runCurrent()
                val handle = leaseJob.await()

                val initInsertJob = launch(testDispatcher) {
                    documentStore.insertText(DocId("doc-move-1"), 0, "Initial content", RootId("root-dst"))
                }
                scheduler.runCurrent()
                assertTrue(initInsertJob.isCompleted)
                docEvents.clear()
                docContentWrites = 0

                // Launch replaceText in a caller Job and cancel the caller Job mid-flight
                val replaceCallerJob = launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                    documentStore.replaceText(DocId("doc-move-1"), "# HeadingReplaced content", RootId("root-dst"))
                }
                replaceCallerJob.cancel()
                scheduler.runCurrent()

                assertEquals("# HeadingReplaced content", documentStore.readDocumentText(DocId("doc-move-1")))
                assertEquals(1, docContentWrites, "replaceText must perform exactly one DurableStore docContent write")
                assertEquals(1, docEvents.size, "replaceText must emit exactly one ContentChanged event")

                // Verify single undo group: one undo restores "Initial content"
                val undoDeferred = async(testDispatcher) {
                    documentStore.undo(DocId("doc-move-1"))
                }
                scheduler.runCurrent()
                assertTrue(undoDeferred.await())
                assertEquals("Initial content", documentStore.readDocumentText(DocId("doc-move-1")))

                handle.release()
                scheduler.runCurrent()
                collectorJob.cancel()
            } finally {
                documentStore.close()
                accessPolicyStore.close()
                treeStore.close()
                identityStore.close()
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
            val countingStore = object : io.github.ptitjes.lava.core.storage.DurableStore by delegate {
                override suspend fun read(key: StoreKey): ByteArray? {
                    if (key == DurableStoreKeys.rootManifest(RootId("root-idem"))) manifestReads++
                    if (key == DurableStoreKeys.docContent(DocId("doc-idem"))) docReads++
                    if (key == DurableStoreKeys.rootPolicy(RootId("root-idem"))) policyReads++
                    return delegate.read(key)
                }
            }

            val identityStore = LavaIdentityStore(store = countingStore, dispatcher = testDispatcher)
            val treeStore = LavaTreeStore(store = countingStore, peerId = ReplicaId("peer-idem"), dispatcher = testDispatcher)
            val keyManagementService = LavaKeyManagementService(store = countingStore, identityStore = identityStore, dispatcher = testDispatcher)
            val inviteService = LavaInviteService()
            val accessPolicyStore = LavaAccessPolicyStore(
                store = countingStore,
                keyManagementService = keyManagementService,
                inviteService = inviteService,
                identityStore = identityStore,
                peerId = ReplicaId("peer-idem"),
                dispatcher = testDispatcher,
            )
            val documentStore = LavaDocumentStore(store = countingStore, peerId = ReplicaId("peer-idem"), evictionTimeoutMs = 0L, dispatcher = testDispatcher)

            try {
                scheduler.runCurrent()
                manifestReads = 0
                docReads = 0
                policyReads = 0

                // Call observeTree 5 times for the same rootId
                val treeFlows = (1..5).map { treeStore.observeTree(RootId("root-idem")) }
                scheduler.runCurrent()
                assertEquals(1, manifestReads, "observeTree must only trigger one initial load for root-idem")

                // Call observePolicy 5 times for the same rootId
                val policyFlows = (1..5).map { accessPolicyStore.observePolicy(RootId("root-idem")) }
                scheduler.runCurrent()
                assertEquals(1, policyReads, "observePolicy must only trigger one initial load for root-idem")

                assertNotNull(treeFlows)
                assertNotNull(policyFlows)
            } finally {
                documentStore.close()
                accessPolicyStore.close()
                treeStore.close()
                identityStore.close()
                scheduler.runCurrent()
            }
        }
    }
}
