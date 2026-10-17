package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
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
}
