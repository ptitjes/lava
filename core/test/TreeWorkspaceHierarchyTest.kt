package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import kotlinx.coroutines.delay
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private suspend fun waitUntil(timeoutMs: Long = 5000, condition: suspend () -> Boolean) {
    val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
    while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
        if (condition()) return
        delay(10)
    }
    assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
}

val TreeWorkspaceHierarchyTest by testSuite {

    testSuite("Roots") {
        test("creates and opens independent root workspaces.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")

            treeRepo.createRoot("Personal", rootId = "root-personal")
            treeRepo.createRoot("Team", rootId = "root-team")

            val roots = treeRepo.roots.value
            assertEquals(2, roots.size)
            assertTrue(roots.any { it.rootId == "root-personal" && it.name == "Personal" })
            assertTrue(roots.any { it.rootId == "root-team" && it.name == "Team" })

            treeRepo.close()
        }

        test("retains child documents and folders when joining or re-creating an existing root.") {
            val store = InMemoryDurableStore()
            val treeRepo1 = LavaTreeRepository(store = store, peerId = "peer-1")

            val root1 = treeRepo1.createRoot("Shared Workspace", rootId = "root-shared")
            val folder = treeRepo1.createFolder(root1.rootId, "Notes")
            treeRepo1.createDocRef(
                rootId = root1.rootId,
                docId = "doc-guide",
                name = "Guide.md",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = folder.nodeId,
            )
            treeRepo1.close()

            // Joining peer creating/opening the same rootId
            val treeRepo2 = LavaTreeRepository(store = store, peerId = "peer-2")
            val joinedRoot = treeRepo2.createRoot("Shared Workspace", rootId = "root-shared")
            val treeFlow = treeRepo2.observeTree(joinedRoot.rootId)
            waitUntil { treeFlow.value.size == 2 }

            val topChildren = treeFlow.value.filter { it.parentId == null }
            assertEquals(1, topChildren.size)
            assertEquals("Notes", topChildren[0].name)

            val folderChildren = treeFlow.value.filter { it.parentId == folder.nodeId }
            assertEquals(1, folderChildren.size)
            assertEquals("Guide.md", folderChildren[0].name)
            val docRefNode = folderChildren[0] as TreeNodeItemState.DocRef
            assertEquals("doc-guide", docRefNode.docId)

            treeRepo2.close()
        }
    }

    testSuite("Folder hierarchy") {
        test("maintains deterministic ordering across nested folders.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root = treeRepo.createRoot("KnowledgeBase", rootId = "kb")

            // Create folders at top-level
            val folderZ = treeRepo.createFolder(root.rootId, "Zebra", sortOrder = 0.0)
            val folderA = treeRepo.createFolder(root.rootId, "Apple", sortOrder = 0.0)
            val folderPriority = treeRepo.createFolder(root.rootId, "Pinned Notes", sortOrder = -1.0)

            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.size == 3 }

            // Pinned Notes (sortOrder = -1.0) must come first, followed by Apple (0.0) and Zebra (0.0)
            val rootChildren = treeFlow.value.filter { it.parentId == null }
            assertEquals(3, rootChildren.size)
            assertEquals(listOf(folderPriority.nodeId, folderA.nodeId, folderZ.nodeId), rootChildren.map { it.nodeId })

            // Create nested folders inside Apple
            val sub1 = treeRepo.createFolder(root.rootId, "Sub 2", parentFolderId = folderA.nodeId, sortOrder = 2.0)
            val sub2 = treeRepo.createFolder(root.rootId, "Sub 1", parentFolderId = folderA.nodeId, sortOrder = 1.0)

            val appleChildren = treeFlow.value.filter { it.parentId == folderA.nodeId }
            assertEquals(2, appleChildren.size)
            assertEquals(sub2.nodeId, appleChildren[0].nodeId)
            assertEquals("Sub 1", appleChildren[0].name)
            assertEquals(sub1.nodeId, appleChildren[1].nodeId)
            assertEquals("Sub 2", appleChildren[1].name)

            treeRepo.close()
        }
    }

    testSuite("Workspace recovery") {
        test("restores roots and hierarchies across restarts with zero data loss.") {
            val store = InMemoryDurableStore()

            // Session 1: Create state
            val treeRepo1 = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root1 = treeRepo1.createRoot("Workspace", rootId = "ws-1")
            val docsFolder = treeRepo1.createFolder(root1.rootId, "Documents", sortOrder = 1.0)
            val nestedFolder = treeRepo1.createFolder(root1.rootId, "Invoices", parentFolderId = docsFolder.nodeId, sortOrder = 0.0)
            val projectsFolder = treeRepo1.createFolder(root1.rootId, "Projects", sortOrder = 2.0)
            treeRepo1.close()

            // Simulate restart by creating treeRepo2 with the same store
            val treeRepo2 = LavaTreeRepository(store = store, peerId = "peer-test-2")
            treeRepo2.refreshRoots()

            val restoredRoots = treeRepo2.roots.value
            assertEquals(1, restoredRoots.size)
            assertEquals("ws-1", restoredRoots[0].rootId)
            assertEquals("Workspace", restoredRoots[0].name)

            val treeFlow = treeRepo2.observeTree("ws-1")
            waitUntil { treeFlow.value.size == 3 }

            val topChildren = treeFlow.value.filter { it.parentId == null }
            assertEquals(2, topChildren.size)
            assertEquals(docsFolder.nodeId, topChildren[0].nodeId)
            assertEquals("Documents", topChildren[0].name)
            assertEquals(projectsFolder.nodeId, topChildren[1].nodeId)
            assertEquals("Projects", topChildren[1].name)

            val docsChildren = treeFlow.value.filter { it.parentId == docsFolder.nodeId }
            assertEquals(1, docsChildren.size)
            assertEquals(nestedFolder.nodeId, docsChildren[0].nodeId)
            assertEquals("Invoices", docsChildren[0].name)
            assertEquals(docsFolder.nodeId, docsChildren[0].parentId)

            treeRepo2.close()
        }
    }

    testSuite("Cycle-safe tree moves") {
        test("prevents moving a parent folder into its own descendant.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root = treeRepo.createRoot("Workspace", rootId = "ws-1")

            val parent = treeRepo.createFolder(root.rootId, "Parent", sortOrder = 0.0)
            val child = treeRepo.createFolder(root.rootId, "Child", parentFolderId = parent.nodeId, sortOrder = 0.0)
            val grandChild = treeRepo.createFolder(root.rootId, "Grandchild", parentFolderId = child.nodeId, sortOrder = 0.0)

            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.size == 3 }

            // Cannot move parent into child (would create cycle)
            assertFalse(treeRepo.moveNode(root.rootId, parent.nodeId, child.nodeId))
            // Parent should still be at root level
            assertTrue(treeFlow.value.filter { it.parentId == null }.any { it.nodeId == parent.nodeId })

            // Cannot move parent into grandchild (would create cycle)
            assertFalse(treeRepo.moveNode(root.rootId, parent.nodeId, grandChild.nodeId))

            // Cannot move child into grandchild (would create cycle)
            assertFalse(treeRepo.moveNode(root.rootId, child.nodeId, grandChild.nodeId))

            // Cannot move a node into itself
            assertFalse(treeRepo.moveNode(root.rootId, parent.nodeId, parent.nodeId))

            // Moving grandchild to root should succeed
            assertTrue(treeRepo.moveNode(root.rootId, grandChild.nodeId, root.rootId))
            val rootChildren = treeFlow.value.filter { it.parentId == null }
            assertTrue(rootChildren.any { it.nodeId == grandChild.nodeId })

            treeRepo.close()
        }
    }

    testSuite("LWW renames") {
        test("renames nodes via metadata without altering tree topology.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root = treeRepo.createRoot("Workspace", rootId = "ws-1")

            val folder = treeRepo.createFolder(root.rootId, "Original Name", sortOrder = 0.0)
            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.isNotEmpty() }

            // Rename the folder
            treeRepo.renameNode(root.rootId, folder.nodeId, "Renamed Folder")

            // Verify name changed but topology preserved
            val renamed = treeFlow.value.find { it.nodeId == folder.nodeId }
            assertNotNull(renamed)
            assertEquals("Renamed Folder", renamed.name)
            assertEquals(null, renamed.parentId)

            // Rename again — LWW should apply the latest value
            treeRepo.renameNode(root.rootId, folder.nodeId, "Final Name")
            val final = treeFlow.value.find { it.nodeId == folder.nodeId }
            assertNotNull(final)
            assertEquals("Final Name", final.name)

            treeRepo.close()
        }
    }

    testSuite("DocRef leaves") {
        test("creates lightweight DocRef leaves under folders.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root = treeRepo.createRoot("Workspace", rootId = "ws-1")

            val docsFolder = treeRepo.createFolder(root.rootId, "Documents", sortOrder = 0.0)

            // Create a DocRef inside the folder
            val docRef = treeRepo.createDocRef(
                rootId = root.rootId,
                docId = "doc-abc-123",
                name = "My Document",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = docsFolder.nodeId,
                sortOrder = 0.0,
            )

            assertEquals("My Document", docRef.name)
            assertEquals("doc-abc-123", docRef.docId)
            assertEquals("lava:type:markdown-ld", docRef.docTypeId)
            assertEquals(docsFolder.nodeId, docRef.parentId)

            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.size == 2 }

            // Verify DocRef appears in folder children
            val folderChildren = treeFlow.value.filter { it.parentId == docsFolder.nodeId }
            assertEquals(1, folderChildren.size)
            assertTrue(folderChildren[0] is TreeNodeItemState.DocRef)
            assertEquals("doc-abc-123", (folderChildren[0] as TreeNodeItemState.DocRef).docId)

            treeRepo.close()
        }

        test("DocRef leaves can be moved between folders.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root = treeRepo.createRoot("Workspace", rootId = "ws-1")

            val folderA = treeRepo.createFolder(root.rootId, "Folder A", sortOrder = 0.0)
            val folderB = treeRepo.createFolder(root.rootId, "Folder B", sortOrder = 1.0)

            val docRef = treeRepo.createDocRef(
                rootId = root.rootId,
                docId = "doc-shared-456",
                name = "Shared Doc",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = folderA.nodeId,
            )

            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.size == 3 }

            assertEquals(folderA.nodeId, docRef.parentId)
            assertEquals(1, treeFlow.value.count { it.parentId == folderA.nodeId })
            assertEquals(0, treeFlow.value.count { it.parentId == folderB.nodeId })

            // Move DocRef to Folder B
            assertTrue(treeRepo.moveNode(root.rootId, docRef.nodeId, folderB.nodeId))

            assertEquals(0, treeFlow.value.count { it.parentId == folderA.nodeId })
            assertEquals(1, treeFlow.value.count { it.parentId == folderB.nodeId })
            val movedRef = treeFlow.value.first { it.parentId == folderB.nodeId } as TreeNodeItemState.DocRef
            assertEquals("doc-shared-456", movedRef.docId)

            treeRepo.close()
        }
    }

    testSuite("Sort order preservation") {
        test("maintains fractional sort order for folders and DocRefs.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root = treeRepo.createRoot("Workspace", rootId = "ws-1")

            treeRepo.createFolder(root.rootId, "Zebra", sortOrder = 2.0)
            treeRepo.createDocRef(root.rootId, "doc-alpha", "Alpha Doc", "lava:type:markdown-ld", sortOrder = 0.5)
            treeRepo.createFolder(root.rootId, "Apple", sortOrder = 1.0)
            treeRepo.createDocRef(root.rootId, "doc-beta", "Beta Doc", "lava:type:markdown-ld", sortOrder = 0.0)

            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.size == 4 }

            val children = treeFlow.value.filter { it.parentId == null }
            assertEquals(4, children.size)

            // Expected order: Beta Doc (0.0), Alpha Doc (0.5), Apple (1.0), Zebra (2.0)
            assertEquals("Beta Doc", children[0].name)
            assertEquals("Alpha Doc", children[1].name)
            assertEquals("Apple", children[2].name)
            assertEquals("Zebra", children[3].name)

            treeRepo.close()
        }
    }

    testSuite("End-to-end reorganization and persistence") {
        test("preserves structural integrity after deep reorganization, renaming, and DocRef creation across restarts.") {
            val store = InMemoryDurableStore()

            // Session 1: Build deep hierarchy, create DocRefs, rename, and move
            val treeRepo1 = LavaTreeRepository(store = store, peerId = "peer-test-1")
            val root1 = treeRepo1.createRoot("Workspace", rootId = "ws-1")

            val research = treeRepo1.createFolder(root1.rootId, "Research", sortOrder = 0.0)
            val notes = treeRepo1.createFolder(root1.rootId, "Notes", parentFolderId = research.nodeId, sortOrder = 0.0)
            val archive = treeRepo1.createFolder(root1.rootId, "Archive", sortOrder = 1.0)

            // Create DocRefs
            treeRepo1.createDocRef(
                rootId = root1.rootId,
                docId = "doc-paper-001",
                name = "Research Paper",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = notes.nodeId,
                sortOrder = 0.0,
            )
            treeRepo1.createDocRef(
                rootId = root1.rootId,
                docId = "doc-meeting-002",
                name = "Meeting Notes",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = research.nodeId,
                sortOrder = 0.0,
            )

            // Rename a folder
            treeRepo1.renameNode(root1.rootId, research.nodeId, "Research & Development")

            // Move Notes folder to Archive
            assertTrue(treeRepo1.moveNode(root1.rootId, notes.nodeId, archive.nodeId))

            // Verify cycle prevention still works for the moved Notes folder
            val subNote = treeRepo1.createFolder(root1.rootId, "Sub Notes", parentFolderId = notes.nodeId, sortOrder = 0.0)
            assertFalse(treeRepo1.moveNode(root1.rootId, notes.nodeId, subNote.nodeId))
            treeRepo1.close()

            // Session 2: Restart and verify everything persisted correctly
            val treeRepo2 = LavaTreeRepository(store = store, peerId = "peer-test-2")
            val treeFlow2 = treeRepo2.observeTree("ws-1")
            waitUntil { treeFlow2.value.size == 6 }

            // Top-level: "Research & Development" (renamed), "Archive"
            val topChildren = treeFlow2.value.filter { it.parentId == null }
            assertEquals(2, topChildren.size)
            assertEquals("Research & Development", topChildren[0].name)
            assertEquals("Archive", topChildren[1].name)

            // Research & Development should contain: Meeting Notes DocRef
            val rdChildren = treeFlow2.value.filter { it.parentId == research.nodeId }
            assertEquals(1, rdChildren.size)
            assertTrue(rdChildren[0] is TreeNodeItemState.DocRef)
            assertEquals("doc-meeting-002", (rdChildren[0] as TreeNodeItemState.DocRef).docId)

            // Archive should contain: Notes folder (moved)
            val archiveChildren = treeFlow2.value.filter { it.parentId == archive.nodeId }
            assertEquals(1, archiveChildren.size)
            assertEquals(notes.nodeId, archiveChildren[0].nodeId)
            assertEquals("Notes", archiveChildren[0].name)

            // Notes should contain: Research Paper DocRef + Sub Notes folder
            val notesChildren = treeFlow2.value.filter { it.parentId == notes.nodeId }
            assertEquals(2, notesChildren.size)
            // Sort order: Research Paper (0.0) before Sub Notes (0.0) — tiebroken by name
            assertEquals("Research Paper", notesChildren[0].name)
            assertEquals("Sub Notes", notesChildren[1].name)

            // Verify the DocRef details persisted
            val persistedDocRef = notesChildren[0] as TreeNodeItemState.DocRef
            assertEquals("doc-paper-001", persistedDocRef.docId)
            assertEquals("lava:type:markdown-ld", persistedDocRef.docTypeId)

            treeRepo2.close()
        }
    }
}
