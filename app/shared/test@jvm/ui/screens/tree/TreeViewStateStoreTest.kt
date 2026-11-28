package io.github.ptitjes.lava.ui.screens.tree

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val TreeViewStateStoreTest by testSuite {
    testSuite("SQLite expansion-state persistence") {
        test("persists expanded nodes across restarts.") {
            val tempDir = File(System.getProperty("java.io.tmpdir"), "lava_tree_view_state_${System.nanoTime()}")
            tempDir.mkdirs()
            try {
                val dbFile = File(tempDir, "projection.db")
                val rootId = RootId("root-research")
                val folderNodeId = "folder-articles"

                // Session 1: Persist expansion state to SQLite
                val driver1 = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                val store1 = LavaTreeViewStateStore(driver = driver1)
                try {
                    store1.setNodeExpanded(rootId, folderNodeId, true)
                    val expandedBefore = store1.getExpandedNodes(rootId)
                    assertTrue(expandedBefore.contains(folderNodeId))
                } finally {
                    store1.close()
                    driver1.close()
                }

                // Session 2: Reopen from disk and verify expansion state survived restart
                val driver2 = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                val store2 = LavaTreeViewStateStore(driver = driver2)
                try {
                    val expandedAfter = store2.getExpandedNodes(rootId)
                    assertTrue(expandedAfter.contains(folderNodeId))

                    store2.setNodeExpanded(rootId, folderNodeId, false)
                    val collapsedAfter = store2.getExpandedNodes(rootId)
                    assertFalse(collapsedAfter.contains(folderNodeId))
                } finally {
                    store2.close()
                    driver2.close()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
