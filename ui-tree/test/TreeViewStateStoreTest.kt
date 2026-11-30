package io.github.ptitjes.lava.ui.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val TreeViewStateStoreTest by testSuite {
    testSuite("SQLite expansion-state persistence") {
        test("persists expanded nodes across restarts.") {
            val tempDb = TestDatabaseFactory.openTempFileDatabase("lava_tree_view_state_")
            try {
                val rootId = RootId("root-research")
                val folderNodeId = "folder-articles"

                // Session 1: Persist expansion state to SQLite
                val store1 = LavaTreeViewStateStore(database = tempDb.database)
                try {
                    store1.setNodeExpanded(rootId, folderNodeId, true)
                    val expandedBefore = store1.getExpandedNodes(rootId)
                    assertTrue(expandedBefore.contains(folderNodeId))
                } finally {
                    store1.close()
                }

                // Session 2: Reopen from disk and verify expansion state survived restart
                val db2 = tempDb.reopenDatabase()
                val store2 = LavaTreeViewStateStore(database = db2)
                try {
                    val expandedAfter = store2.getExpandedNodes(rootId)
                    assertTrue(expandedAfter.contains(folderNodeId))

                    store2.setNodeExpanded(rootId, folderNodeId, false)
                    val collapsedAfter = store2.getExpandedNodes(rootId)
                    assertFalse(collapsedAfter.contains(folderNodeId))
                } finally {
                    store2.close()
                }
            } finally {
                tempDb.cleanup()
            }
        }
    }
}
