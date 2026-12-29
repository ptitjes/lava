package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentMetadata
import io.github.ptitjes.lava.core.document.docMeta
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val TreeWorkspaceHierarchyTest by testSuite {

    testSuite("Roots") {
        test("creates and opens independent root workspaces.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))

            treeStore.createRoot("Personal", rootId = RootId("root-personal"))
            treeStore.createRoot("Team", rootId = RootId("root-team"))

            val roots = treeStore.roots.value
            assertEquals(2, roots.size)
            assertTrue(roots.any { it.rootId == RootId("root-personal") && it.name == "Personal" })
            assertTrue(roots.any { it.rootId == RootId("root-team") && it.name == "Team" })

            treeStore.close()
        }

        test("retains child documents and folders when joining or re-creating an existing root.") {
            val store = InMemoryDurableStore()
            val treeStore1 = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))

            val root1 = treeStore1.createRoot("Shared Workspace", rootId = RootId("root-shared"))
            val folder = treeStore1.createFolder(root1.rootId, "Notes")
            treeStore1.createDocRef(
                rootId = root1.rootId,
                docId = DocId("doc-guide"),
                name = "Guide.md",
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = folder.nodeId,
            )
            treeStore1.close()

            // Joining peer creating/opening the same rootId
            val treeStore2 = LavaTreeStore(store = store, peerId = ReplicaId("peer-2"))
            val joinedRoot = treeStore2.createRoot("Shared Workspace", rootId = RootId("root-shared"))
            val treeFlow = treeStore2.observeTree(joinedRoot.rootId)
            until(5.seconds) { treeFlow.value.size == 2 }

            val topChildren = treeFlow.value.filter { it.parentId == null }
            assertEquals(1, topChildren.size)
            assertEquals("Notes", topChildren[0].name)
            val folderNode = topChildren[0] as TreeNodeItemState.Folder

            val folderChildren = treeFlow.value.filter { it.parentId == folderNode.nodeId }
            assertEquals(1, folderChildren.size)
            assertEquals("Guide.md", folderChildren[0].name)
            val docRefNode = folderChildren[0] as TreeNodeItemState.DocRef
            assertEquals(DocId("doc-guide"), docRefNode.docId)

            treeStore2.close()
        }
    }

    testSuite("Folder hierarchy") {
        test("maintains deterministic ordering across nested folders.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("KnowledgeBase", rootId = RootId("kb"))

            // Create folders at top-level
            val folderZ = treeStore.createFolder(root.rootId, "Zebra", sortOrder = 0.0)
            val folderA = treeStore.createFolder(root.rootId, "Apple", sortOrder = 0.0)
            val folderPriority = treeStore.createFolder(root.rootId, "Pinned Notes", sortOrder = -1.0)

            val treeFlow = treeStore.observeTree(root.rootId)
            until(5.seconds) { treeFlow.value.size == 3 }

            // Pinned Notes (sortOrder = -1.0) should be first
            assertEquals(folderPriority.nodeId, treeFlow.value[0].nodeId)
            assertEquals("Pinned Notes", treeFlow.value[0].name)

            // Apple and Zebra have same sortOrder 0.0, ordered deterministically by name
            assertEquals("Apple", treeFlow.value[1].name)
            assertEquals("Zebra", treeFlow.value[2].name)

            // Create nested subfolders
            val sub1 = treeStore.createFolder(root.rootId, "Sub 1", parentFolderId = folderA.nodeId, sortOrder = 0.0)
            val sub2 = treeStore.createFolder(root.rootId, "Sub 2", parentFolderId = folderA.nodeId, sortOrder = 1.0)

            until(5.seconds) { treeFlow.value.size == 5 }

            val subChildren = treeFlow.value.filter { it.parentId == folderA.nodeId }
            assertEquals(2, subChildren.size)
            assertEquals(sub1.nodeId, subChildren[0].nodeId)
            assertEquals(sub2.nodeId, subChildren[1].nodeId)

            treeStore.close()
        }
    }

    testSuite("Workspace recovery") {
        test("restores roots and hierarchies across restarts with zero data loss.") {
            val store = InMemoryDurableStore()

            // Session 1: Create state
            val treeStore1 = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root1 = treeStore1.createRoot("Workspace", rootId = RootId("ws-1"))
            val docsFolder = treeStore1.createFolder(root1.rootId, "Documents", sortOrder = 1.0)
            val nestedFolder = treeStore1.createFolder(root1.rootId, "Invoices", parentFolderId = docsFolder.nodeId, sortOrder = 0.0)
            val projectsFolder = treeStore1.createFolder(root1.rootId, "Projects", sortOrder = 2.0)
            treeStore1.close()

            // Simulate restart by creating treeStore2 with the same store
            val treeStore2 = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-2"))
            treeStore2.refreshRoots()

            val restoredRoots = treeStore2.roots.value
            assertEquals(1, restoredRoots.size)
            assertEquals(RootId("ws-1"), restoredRoots[0].rootId)

            // Open the root and observe tree
            val treeFlow = treeStore2.observeTree(RootId("ws-1"))
            until(5.seconds) { treeFlow.value.size == 3 }

            val rootChildren = treeFlow.value.filter { it.parentId == null }
            assertEquals(2, rootChildren.size)
            assertEquals("Documents", rootChildren[0].name)
            assertEquals("Projects", rootChildren[1].name)

            val docsChildren = treeFlow.value.filter { it.parentId == docsFolder.nodeId }
            assertEquals(1, docsChildren.size)
            assertEquals(nestedFolder.nodeId, docsChildren[0].nodeId)
            assertEquals("Invoices", docsChildren[0].name)
            assertEquals(docsFolder.nodeId, docsChildren[0].parentId)

            treeStore2.close()
        }
    }

    testSuite("Cycle-safe tree moves") {
        test("prevents moving a parent folder into its own descendant.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val parent = treeStore.createFolder(root.rootId, "Parent", sortOrder = 0.0)
            val child = treeStore.createFolder(root.rootId, "Child", parentFolderId = parent.nodeId, sortOrder = 0.0)
            val grandChild = treeStore.createFolder(root.rootId, "Grandchild", parentFolderId = child.nodeId, sortOrder = 0.0)

            val treeFlow = treeStore.observeTree(root.rootId)
            until(5.seconds) { treeFlow.value.size == 3 }

            // Cannot move parent into child (would create cycle)
            assertFalse(treeStore.moveNode(root.rootId, parent.nodeId, child.nodeId))

            // Cannot move parent into grandchild (would create cycle)
            assertFalse(treeStore.moveNode(root.rootId, parent.nodeId, grandChild.nodeId))

            // Valid move: move grandchild directly under root
            assertTrue(treeStore.moveNode(root.rootId, grandChild.nodeId, root.rootId.value))
            val rootChildren = treeFlow.value.filter { it.parentId == null }
            assertTrue(rootChildren.any { it.nodeId == grandChild.nodeId })

            treeStore.close()
        }
    }

    testSuite("LWW renames") {
        test("renames nodes via metadata without altering tree topology.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Original Name", sortOrder = 0.0)
            val treeFlow = treeStore.observeTree(root.rootId)
            until(5.seconds) { treeFlow.value.isNotEmpty() }

            // Rename the folder
            treeStore.renameNode(root.rootId, folder.nodeId, "Renamed Folder")

            // Verify name changed but topology preserved
            until(5.seconds) { treeFlow.value.find { it.nodeId == folder.nodeId }?.name == "Renamed Folder" }
            val updated = treeFlow.value.find { it.nodeId == folder.nodeId }
            assertNotNull(updated)
            assertEquals("Renamed Folder", updated.name)

            // Multiple sequential renames
            treeStore.renameNode(root.rootId, folder.nodeId, "Final Name")
            until(5.seconds) { treeFlow.value.find { it.nodeId == folder.nodeId }?.name == "Final Name" }
            val final = treeFlow.value.find { it.nodeId == folder.nodeId }
            assertNotNull(final)
            assertEquals("Final Name", final.name)

            treeStore.close()
        }
    }

    testSuite("DocRef leaves") {
        test("creates lightweight DocRef leaves under folders.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val docsFolder = treeStore.createFolder(root.rootId, "Documents", sortOrder = 0.0)

            // Create a DocRef inside the folder
            val docRef = treeStore.createDocRef(
                rootId = root.rootId,
                docId = DocId("doc-abc-123"),
                name = "My Document",
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = docsFolder.nodeId,
            )

            val treeFlow = treeStore.observeTree(root.rootId)
            until(5.seconds) { treeFlow.value.size == 2 }

            val docNode = treeFlow.value.find { it.nodeId == docRef.nodeId } as? TreeNodeItemState.DocRef
            assertNotNull(docNode)
            assertEquals("My Document", docNode.name)
            assertEquals(DocId("doc-abc-123"), docNode.docId)
            assertEquals(docsFolder.nodeId, docNode.parentId)
            assertEquals(DocTypeIds.MarkdownLd, docNode.docTypeId)

            treeStore.close()
        }
    }

    testSuite("Cross-root node moves") {
        test("moves folder across roots while preserving child subtrees.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))

            val sourceRoot = treeStore.createRoot("Source Vault", rootId = RootId("root-src"))
            val targetRoot = treeStore.createRoot("Target Vault", rootId = RootId("root-dst"))

            val sourceFolder = treeStore.createFolder(sourceRoot.rootId, "Projects", sortOrder = 0.0)
            val childFolder = treeStore.createFolder(sourceRoot.rootId, "Lava App", parentFolderId = sourceFolder.nodeId, sortOrder = 0.0)
            val docRef = treeStore.createDocRef(
                rootId = sourceRoot.rootId,
                docId = DocId("doc-lava-arch"),
                name = "Architecture.md",
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = childFolder.nodeId,
            )

            val srcFlow = treeStore.observeTree(sourceRoot.rootId)
            val dstFlow = treeStore.observeTree(targetRoot.rootId)
            until(5.seconds) { srcFlow.value.size == 3 }

            // Move `sourceFolder` across roots from Source to Target
            val moveSuccess = treeStore.moveNodeAcrossRoots(
                sourceRootId = sourceRoot.rootId,
                nodeId = sourceFolder.nodeId,
                targetRootId = targetRoot.rootId,
                targetParentId = null,
            )
            assertTrue(moveSuccess)

            // Source root should now be empty
            until(5.seconds) { srcFlow.value.isEmpty() }
            assertEquals(0, srcFlow.value.size)

            // Target root should contain the moved folder and its full subtree
            until(5.seconds) { dstFlow.value.size == 3 }
            val movedRootFolder = dstFlow.value.find { it.nodeId == sourceFolder.nodeId }
            assertNotNull(movedRootFolder)
            assertEquals("Projects", movedRootFolder.name)

            val movedChildFolder = dstFlow.value.find { it.nodeId == childFolder.nodeId }
            assertNotNull(movedChildFolder)
            assertEquals("Lava App", movedChildFolder.name)
            assertEquals(sourceFolder.nodeId, movedChildFolder.parentId)

            val docInDst = dstFlow.value.find { it.nodeId == docRef.nodeId } as? TreeNodeItemState.DocRef
            assertNotNull(docInDst)
            assertEquals(DocId("doc-lava-arch"), docInDst.docId)
            assertEquals(childFolder.nodeId, docInDst.parentId)

            treeStore.close()
        }
    }

    testSuite("Cross-root and intra-root DocAliases") {
        test("creates cross-root aliases, relinks broken aliases, and manages alias lifecycle.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))

            val rootSrc = treeStore.createRoot("Source Root", rootId = RootId("root-src"))
            val rootDst = treeStore.createRoot("Target Root", rootId = RootId("root-dst"))

            val originalDoc = treeStore.createDocRef(
                rootId = rootSrc.rootId,
                docId = DocId("doc-original-42"),
                name = "Original Article.md",
                docTypeId = DocTypeIds.MarkdownLd,
            )

            // Create cross-root alias pointing to originalDoc
            val alias = treeStore.createCrossRootAlias(
                sourceRootId = rootSrc.rootId,
                nodeId = originalDoc.nodeId,
                targetRootId = rootDst.rootId,
                targetParentId = null,
            )
            assertNotNull(alias)
            assertEquals(DocId("doc-original-42"), alias.docId)
            assertEquals("Original Article.md", alias.name)

            val dstFlow = treeStore.observeTree(rootDst.rootId)
            until(5.seconds) { dstFlow.value.size == 1 }
            val aliasInDst = dstFlow.value[0] as? TreeNodeItemState.DocAlias
            assertNotNull(aliasInDst)
            assertEquals(DocId("doc-original-42"), aliasInDst.docId)

            // Relink the alias to a new document
            val relinked = treeStore.relinkAlias(
                rootId = rootDst.rootId,
                nodeId = alias.nodeId,
                newDocId = DocId("doc-updated-99"),
                newDocTypeId = DocTypeIds.Markdown,
                newName = "Updated Article.md",
            )
            assertTrue(relinked)

            until(5.seconds) {
                (dstFlow.value[0] as? TreeNodeItemState.DocAlias)?.docId == DocId("doc-updated-99") &&
                    dstFlow.value[0].name == "Updated Article.md"
            }
            val updatedAlias = dstFlow.value[0] as TreeNodeItemState.DocAlias
            assertEquals(DocId("doc-updated-99"), updatedAlias.docId)
            assertEquals(DocTypeIds.Markdown, updatedAlias.docTypeId)

            // Delete alias without touching original document
            val deleted = treeStore.deleteNode(rootDst.rootId, alias.nodeId)
            assertTrue(deleted)
            until(5.seconds) { dstFlow.value.isEmpty() }

            treeStore.close()
        }
    }

    testSuite("Document types and renaming") {
        test("persists metadata for text, markdown, and mdld documents and preserves docTypeId on rename.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("Docs Root", rootId = RootId("root-docs"))

            val docTxt =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-txt-1"),
                    name = "Notes",
                    docTypeId = DocTypeIds.Text,
                )
            val docMd =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-md-1"),
                    name = "Guide",
                    docTypeId = DocTypeIds.Markdown,
                )
            val docMdLd =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-mdld-1"),
                    name = "Spec",
                    docTypeId = DocTypeIds.MarkdownLd,
                )

            // Verify metadata persisted in DurableStore
            val txtMeta = store.read(DurableStoreKeys.docMeta(DocId("doc-txt-1")))
            assertNotNull(txtMeta)
            assertEquals(DocTypeIds.TEXT, txtMeta.docTypeId)

            val mdMeta = store.read(DurableStoreKeys.docMeta(DocId("doc-md-1")))
            assertNotNull(mdMeta)
            assertEquals(DocTypeIds.MARKDOWN, mdMeta.docTypeId)

            val mdldMeta = store.read(DurableStoreKeys.docMeta(DocId("doc-mdld-1")))
            assertNotNull(mdldMeta)
            assertEquals(DocTypeIds.MARKDOWN_LD, mdldMeta.docTypeId)

            // Renaming does not alter docTypeId even if the new name has an extension suffix
            val renamed = treeStore.renameNode(root.rootId, docTxt.nodeId, "Notes.md")
            assertTrue(renamed)

            val treeFlow = treeStore.observeTree(root.rootId)
            until(5.seconds) {
                treeFlow.value.find { it.nodeId == docTxt.nodeId }?.name == "Notes.md" &&
                    (treeFlow.value.find { it.nodeId == docTxt.nodeId } as? TreeNodeItemState.DocRef)?.docTypeId == DocTypeIds.Text
            }

            val updatedTxtMeta = store.read(DurableStoreKeys.docMeta(DocId("doc-txt-1")))
            assertNotNull(updatedTxtMeta)
            assertEquals(DocTypeIds.TEXT, updatedTxtMeta.docTypeId)

            treeStore.close()
        }
    }

    testSuite("Deletion events") {
        test("emits NodeDeleted with docId for deleted documents and nested folder doc refs.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("Docs Root", rootId = RootId("root-del"))
            val folder = treeStore.createFolder(root.rootId, "Archive")
            val topDoc =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-top"),
                    name = "Top",
                    docTypeId = DocTypeIds.Markdown,
                )
            val nestedDoc =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-nested"),
                    name = "Nested",
                    docTypeId = DocTypeIds.Markdown,
                    parentFolderId = folder.nodeId,
                )

            val received = mutableListOf<TreeChangeEvent.NodeDeleted>()
            val collector = async {
                treeStore.treeEvents.filterIsInstance<TreeChangeEvent.NodeDeleted>().take(3).toList()
            }
            yield()

            assertTrue(treeStore.deleteNode(root.rootId, topDoc.nodeId))
            assertTrue(treeStore.deleteNode(root.rootId, folder.nodeId))

            received.addAll(collector.await())
            assertTrue(
                received.any {
                    it.rootId == root.rootId &&
                        it.nodeId == topDoc.nodeId &&
                        it.parentId == null &&
                        it.docId == DocId("doc-top")
                },
            )
            assertTrue(
                received.any {
                    it.rootId == root.rootId &&
                        it.nodeId == folder.nodeId &&
                        it.parentId == null &&
                        it.docId == null
                },
            )
            assertTrue(
                received.any {
                    it.rootId == root.rootId &&
                        it.nodeId == nestedDoc.nodeId &&
                        it.parentId == folder.nodeId &&
                        it.docId == DocId("doc-nested")
                },
            )

            treeStore.close()
        }
    }

    testSuite("Trash-inclusive document enumeration") {
        test("docIdsIncludingTrash enumerates directly trashed docs and descendants of trashed folders.") {
            val store = InMemoryDurableStore()
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            val root = treeStore.createRoot("Docs Root", rootId = RootId("root-trash-test"))
            val folder = treeStore.createFolder(root.rootId, "Archive")
            val topDoc =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-top"),
                    name = "Top",
                    docTypeId = DocTypeIds.Markdown,
                )
            val nestedDoc =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-nested"),
                    name = "Nested",
                    docTypeId = DocTypeIds.Markdown,
                    parentFolderId = folder.nodeId,
                )
            val activeDoc =
                treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-active"),
                    name = "Active",
                    docTypeId = DocTypeIds.Markdown,
                )

            // Initially all 3 documents are in both docIds and docIdsIncludingTrash
            assertEquals(
                setOf(DocId("doc-top"), DocId("doc-nested"), DocId("doc-active")),
                treeStore.docIdsForRoot(root.rootId),
            )
            assertEquals(
                setOf(DocId("doc-top"), DocId("doc-nested"), DocId("doc-active")),
                treeStore.docIdsIncludingTrash(root.rootId),
            )

            // Trash topDoc directly and trash folder (which contains nestedDoc)
            assertTrue(treeStore.deleteNode(root.rootId, topDoc.nodeId))
            assertTrue(treeStore.deleteNode(root.rootId, folder.nodeId))

            // docIdsForRoot excludes directly trashed topDoc
            assertEquals(
                setOf(DocId("doc-active"), DocId("doc-nested")),
                treeStore.docIdsForRoot(root.rootId),
            )

            // docIdsIncludingTrash contains all 3 documents (directly trashed doc, nested folder doc, and active doc)
            assertEquals(
                setOf(DocId("doc-top"), DocId("doc-nested"), DocId("doc-active")),
                treeStore.docIdsIncludingTrash(root.rootId),
            )

            treeStore.close()
        }
    }
}
