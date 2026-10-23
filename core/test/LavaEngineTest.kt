package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val LavaEngineTest by testSuite {

    testSuite("Roots") {
        test("creates and opens independent root workspaces.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")

            val personalRoot = engine.createRoot("Personal", rootId = "root-personal")
            val teamRoot = engine.createRoot("Team", rootId = "root-team")

            val roots = engine.listRoots()
            assertEquals(2, roots.size)
            assertTrue(roots.any { it.rootId == "root-personal" && it.name == "Personal" })
            assertTrue(roots.any { it.rootId == "root-team" && it.name == "Team" })

            val openedPersonal = engine.openRoot("root-personal")
            assertNotNull(openedPersonal)
            assertEquals("Personal", openedPersonal.name)

            val openedTeam = engine.openRoot("root-team")
            assertNotNull(openedTeam)
            assertEquals("Team", openedTeam.name)
        }

        test("retains child documents and folders when joining or re-creating an existing root.") {
            val store = InMemoryDurableStore()
            val engine1 = LavaEngine(store = store, peerId = "peer-1")

            val root1 = engine1.createRoot("Shared Workspace", rootId = "root-shared")
            val folder = root1.createFolder("Notes")
            val docRef = root1.createDocRef("Guide.md", docId = "doc-guide", docTypeId = "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            // Joining peer creating/opening the same rootId
            val engine2 = LavaEngine(store = store, peerId = "peer-2")
            val joinedRoot = engine2.createRoot("Shared Workspace", rootId = "root-shared")

            val topChildren = joinedRoot.listChildren()
            assertEquals(1, topChildren.size)
            assertEquals("Notes", topChildren[0].name)

            val folderChildren = joinedRoot.listChildren(folder.nodeId)
            assertEquals(1, folderChildren.size)
            assertEquals("Guide.md", folderChildren[0].name)
            val docRefNode = folderChildren[0] as LavaTreeNode.DocRefNode
            assertEquals("doc-guide", docRefNode.docId)
        }
    }

    testSuite("Folder hierarchy") {
        test("maintains deterministic ordering across nested folders.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val root = engine.createRoot("KnowledgeBase", rootId = "kb")

            // Create folders at top-level
            val folderZ = root.createFolder("Zebra", sortOrder = 0.0)
            val folderA = root.createFolder("Apple", sortOrder = 0.0)
            val folderPriority = root.createFolder("Pinned Notes", sortOrder = -1.0)

            // Pinned Notes (sortOrder = -1.0) must come first, followed by Apple (0.0) and Zebra (0.0)
            val rootChildren = root.listChildren()
            assertEquals(3, rootChildren.size)
            assertEquals(listOf(folderPriority.nodeId, folderA.nodeId, folderZ.nodeId), rootChildren.map { it.nodeId })

            // Create nested folders inside Apple
            val sub1 = root.createFolder("Sub 2", parentFolderId = folderA.nodeId, sortOrder = 2.0)
            val sub2 = root.createFolder("Sub 1", parentFolderId = folderA.nodeId, sortOrder = 1.0)

            val appleChildren = root.listChildren(folderA.nodeId)
            assertEquals(2, appleChildren.size)
            assertEquals(sub2.nodeId, appleChildren[0].nodeId)
            assertEquals("Sub 1", appleChildren[0].name)
            assertEquals(sub1.nodeId, appleChildren[1].nodeId)
            assertEquals("Sub 2", appleChildren[1].name)
        }
    }

    testSuite("Engine recovery") {
        test("restores roots and hierarchies across restarts with zero data loss.") {
            val store = InMemoryDurableStore()

            // Session 1: Create state
            val engine1 = LavaEngine(store = store, peerId = "peer-test-1")
            val root1 = engine1.createRoot("Workspace", rootId = "ws-1")
            val docsFolder = root1.createFolder("Documents", sortOrder = 1.0)
            val nestedFolder = root1.createFolder("Invoices", parentFolderId = docsFolder.nodeId, sortOrder = 0.0)
            val projectsFolder = root1.createFolder("Projects", sortOrder = 2.0)

            // Close engine (store retains data)
            // Simulate restart by creating engine2 with the same store
            val engine2 = LavaEngine(store = store, peerId = "peer-test-2")

            val restoredRoots = engine2.listRoots()
            assertEquals(1, restoredRoots.size)
            assertEquals("ws-1", restoredRoots[0].rootId)
            assertEquals("Workspace", restoredRoots[0].name)

            val restoredRoot = engine2.openRoot("ws-1")
            assertNotNull(restoredRoot)

            val topChildren = restoredRoot.listChildren()
            assertEquals(2, topChildren.size)
            assertEquals(docsFolder.nodeId, topChildren[0].nodeId)
            assertEquals("Documents", topChildren[0].name)
            assertEquals(projectsFolder.nodeId, topChildren[1].nodeId)
            assertEquals("Projects", topChildren[1].name)

            val docsChildren = restoredRoot.listChildren(docsFolder.nodeId)
            assertEquals(1, docsChildren.size)
            assertEquals(nestedFolder.nodeId, docsChildren[0].nodeId)
            assertEquals("Invoices", docsChildren[0].name)
            assertEquals(docsFolder.nodeId, docsChildren[0].parentId)
        }
    }

    testSuite("Cycle-safe tree moves") {
        test("prevents moving a parent folder into its own descendant.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val parent = root.createFolder("Parent", sortOrder = 0.0)
            val child = root.createFolder("Child", parentFolderId = parent.nodeId, sortOrder = 0.0)
            val grandChild = root.createFolder("Grandchild", parentFolderId = child.nodeId, sortOrder = 0.0)

            // Cannot move parent into child (would create cycle)
            assertFalse(root.move(parent.nodeId, child.nodeId))
            // Parent should still be at root level
            assertTrue(root.listChildren().any { it.nodeId == parent.nodeId })

            // Cannot move parent into grandchild (would create cycle)
            assertFalse(root.move(parent.nodeId, grandChild.nodeId))

            // Cannot move child into grandchild (would create cycle)
            assertFalse(root.move(child.nodeId, grandChild.nodeId))

            // Cannot move a node into itself
            assertFalse(root.move(parent.nodeId, parent.nodeId))

            // Moving grandchild to root should succeed
            assertTrue(root.move(grandChild.nodeId, null))
            val rootChildren = root.listChildren()
            assertTrue(rootChildren.any { it.nodeId == grandChild.nodeId })
        }
    }

    testSuite("LWW renames") {
        test("renames nodes via metadata without altering tree topology.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Original Name", sortOrder = 0.0)
            val originalParent = root.parentOfOrNull(folder.nodeId)

            // Rename the folder
            root.rename(folder.nodeId, "Renamed Folder")

            // Verify name changed but topology preserved
            val children = root.listChildren()
            val renamed = children.find { it.nodeId == folder.nodeId }
            assertNotNull(renamed)
            assertEquals("Renamed Folder", renamed.name)
            assertEquals(originalParent, root.parentOfOrNull(folder.nodeId))

            // Rename again — LWW should apply the latest value
            root.rename(folder.nodeId, "Final Name")
            val finalChildren = root.listChildren()
            val final = finalChildren.find { it.nodeId == folder.nodeId }
            assertNotNull(final)
            assertEquals("Final Name", final.name)
        }
    }

    testSuite("DocRef leaves") {
        test("creates lightweight DocRef leaves under folders.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val docsFolder = root.createFolder("Documents", sortOrder = 0.0)

            // Create a DocRef inside the folder
            val docRef = root.createDocRef(
                name = "My Document",
                docId = "doc-abc-123",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = docsFolder.nodeId,
                sortOrder = 0.0,
            )

            assertEquals("My Document", docRef.name)
            assertEquals("doc-abc-123", docRef.docId)
            assertEquals("lava:type:markdown-ld", docRef.docTypeId)
            assertEquals(docsFolder.nodeId, docRef.parentId)

            // Verify DocRef appears in folder children
            val folderChildren = root.listChildren(docsFolder.nodeId)
            assertEquals(1, folderChildren.size)
            assertTrue(folderChildren[0] is LavaTreeNode.DocRefNode)
            assertEquals("doc-abc-123", (folderChildren[0] as LavaTreeNode.DocRefNode).docId)
        }

        test("DocRef leaves can be moved between folders.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folderA = root.createFolder("Folder A", sortOrder = 0.0)
            val folderB = root.createFolder("Folder B", sortOrder = 1.0)

            val docRef = root.createDocRef(
                name = "Shared Doc",
                docId = "doc-shared-456",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = folderA.nodeId,
            )

            assertEquals(folderA.nodeId, docRef.parentId)
            assertEquals(1, root.listChildren(folderA.nodeId).size)
            assertEquals(0, root.listChildren(folderB.nodeId).size)

            // Move DocRef to Folder B
            assertTrue(root.move(docRef.nodeId, folderB.nodeId))

            assertEquals(0, root.listChildren(folderA.nodeId).size)
            assertEquals(1, root.listChildren(folderB.nodeId).size)
            val movedRef = root.listChildren(folderB.nodeId)[0] as LavaTreeNode.DocRefNode
            assertEquals("doc-shared-456", movedRef.docId)
        }
    }

    testSuite("Sort order preservation") {
        test("maintains fractional sort order for folders and DocRefs.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folderZ = root.createFolder("Zebra", sortOrder = 2.0)
            val docRefA = root.createDocRef("Alpha Doc", "doc-alpha", "lava:type:markdown-ld", sortOrder = 0.5)
            val folderA = root.createFolder("Apple", sortOrder = 1.0)
            val docRefB = root.createDocRef("Beta Doc", "doc-beta", "lava:type:markdown-ld", sortOrder = 0.0)

            val children = root.listChildren()
            assertEquals(4, children.size)

            // Expected order: Beta Doc (0.0), Alpha Doc (0.5), Apple (1.0), Zebra (2.0)
            assertEquals("Beta Doc", children[0].name)
            assertEquals("Alpha Doc", children[1].name)
            assertEquals("Apple", children[2].name)
            assertEquals("Zebra", children[3].name)
        }
    }

    testSuite("End-to-end reorganization and persistence") {
        test("preserves structural integrity after deep reorganization, renaming, and DocRef creation across restarts.") {
            val store = InMemoryDurableStore()

            // Session 1: Build deep hierarchy, create DocRefs, rename, and move
            val engine1 = LavaEngine(store = store, peerId = "peer-test-1")
            val root1 = engine1.createRoot("Workspace", rootId = "ws-1")

            val research = root1.createFolder("Research", sortOrder = 0.0)
            val notes = root1.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)
            val archive = root1.createFolder("Archive", sortOrder = 1.0)

            // Create DocRefs
            val docRef1 = root1.createDocRef(
                name = "Research Paper",
                docId = "doc-paper-001",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = notes.nodeId,
                sortOrder = 0.0,
            )
            val docRef2 = root1.createDocRef(
                name = "Meeting Notes",
                docId = "doc-meeting-002",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = research.nodeId,
                sortOrder = 0.0,
            )

            // Rename a folder
            root1.rename(research.nodeId, "Research & Development")

            // Move Notes folder to Archive
            assertTrue(root1.move(notes.nodeId, archive.nodeId))

            // Verify DocRef cannot be moved into its own descendant (trivial — DocRef has no children)
            // But verify cycle prevention still works for the moved Notes folder
            val subNote = root1.createFolder("Sub Notes", parentFolderId = notes.nodeId, sortOrder = 0.0)
            assertFalse(root1.move(notes.nodeId, subNote.nodeId))

            // Session 2: Restart and verify everything persisted correctly
            val engine2 = LavaEngine(store = store, peerId = "peer-test-2")
            val root2 = engine2.openRoot("ws-1")
            assertNotNull(root2)

            // Top-level: "Research & Development" (renamed), "Archive"
            val topChildren = root2.listChildren()
            assertEquals(2, topChildren.size)
            assertEquals("Research & Development", topChildren[0].name)
            assertEquals("Archive", topChildren[1].name)

            // Research & Development should contain: Meeting Notes DocRef
            val rdChildren = root2.listChildren(research.nodeId)
            assertEquals(1, rdChildren.size)
            assertTrue(rdChildren[0] is LavaTreeNode.DocRefNode)
            assertEquals("doc-meeting-002", (rdChildren[0] as LavaTreeNode.DocRefNode).docId)

            // Archive should contain: Notes folder (moved)
            val archiveChildren = root2.listChildren(archive.nodeId)
            assertEquals(1, archiveChildren.size)
            assertEquals(notes.nodeId, archiveChildren[0].nodeId)
            assertEquals("Notes", archiveChildren[0].name)

            // Notes should contain: Research Paper DocRef + Sub Notes folder
            val notesChildren = root2.listChildren(notes.nodeId)
            assertEquals(2, notesChildren.size)
            // Sort order: Research Paper (0.0) before Sub Notes (0.0) — tiebroken by name
            assertEquals("Research Paper", notesChildren[0].name)
            assertEquals("Sub Notes", notesChildren[1].name)

            // Verify the DocRef details persisted
            val persistedDocRef = notesChildren[0] as LavaTreeNode.DocRefNode
            assertEquals("doc-paper-001", persistedDocRef.docId)
            assertEquals("lava:type:markdown-ld", persistedDocRef.docTypeId)
        }
    }
}

// Helper extension to get parent id (null for root-level nodes)
private fun LavaRoot.parentOfOrNull(nodeId: String): String? {
    val parent = tree.parentOf(nodeId)
    return parent?.takeIf { it != ReplicatedTree.ROOT_ID }
}
