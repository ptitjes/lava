package io.github.ptitjes.lava.workspace

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.workspace.DockQuadrant
import io.github.ptitjes.lava.core.workspace.EditorTab
import io.github.ptitjes.lava.core.workspace.PaneNode
import io.github.ptitjes.lava.core.workspace.SplitOrientation
import io.github.ptitjes.lava.core.workspace.allLeaves
import io.github.ptitjes.lava.core.workspace.allTabs
import io.github.ptitjes.lava.core.workspace.dockTab
import io.github.ptitjes.lava.core.workspace.findLeaf
import io.github.ptitjes.lava.core.workspace.splitLeaf
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val WorkspaceGeometryTest by testSuite {
    testSuite("Pure BSP geometry docking operations") {
        test("docks tab into empty split leaf without premature pruning.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("Doc1.md"), title = "Doc1")
            val leaf1 = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1), activeTabId = tab1.id)
            val emptyLeaf = PaneNode.Leaf(id = "leaf-2", tabs = emptyList(), activeTabId = null)

            val splitTree =
                leaf1.splitLeaf(
                    targetLeafId = "leaf-1",
                    orientation = SplitOrientation.HORIZONTAL,
                    newLeaf = emptyLeaf,
                )

            assertEquals(2, splitTree.allLeaves().size)
            assertNotNull(splitTree.findLeaf("leaf-2"))

            // Move tab1 into empty leaf-2
            val docked = splitTree.dockTab(tab1, "leaf-2", DockQuadrant.CENTER)

            // leaf-1 became empty and was pruned; leaf-2 contains tab1
            assertEquals(1, docked.allLeaves().size)
            val resultLeaf = assertIs<PaneNode.Leaf>(docked)
            assertEquals("leaf-2", resultLeaf.id)
            assertEquals(1, resultLeaf.tabs.size)
            assertEquals("tab-1", resultLeaf.activeTabId)
        }

        test("docks tab from multi-tab leaf into empty split leaf preserving both leaves.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("Doc1.md"), title = "Doc1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("Doc2.md"), title = "Doc2")
            val leaf1 =
                PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1, tab2), activeTabId = tab1.id)
            val emptyLeaf = PaneNode.Leaf(id = "leaf-2", tabs = emptyList(), activeTabId = null)

            val splitTree =
                leaf1.splitLeaf(
                    targetLeafId = "leaf-1",
                    orientation = SplitOrientation.HORIZONTAL,
                    newLeaf = emptyLeaf,
                )

            val docked = splitTree.dockTab(tab1, "leaf-2", DockQuadrant.CENTER)
            val leaves = docked.allLeaves()
            assertEquals(2, leaves.size)

            val targetLeaf = docked.findLeaf("leaf-2")
            assertNotNull(targetLeaf)
            assertEquals(listOf(tab1), targetLeaf.tabs)
            assertEquals("tab-1", targetLeaf.activeTabId)

            val sourceLeaf = docked.findLeaf("leaf-1")
            assertNotNull(sourceLeaf)
            assertEquals(listOf(tab2), sourceLeaf.tabs)
            assertEquals("tab-2", sourceLeaf.activeTabId)
        }

        test("splits target leaf when docking into LEFT, RIGHT, TOP, or BOTTOM quadrant.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("Doc1.md"), title = "Doc1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("Doc2.md"), title = "Doc2")
            val leaf1 = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1), activeTabId = tab1.id)
            val leaf2 = PaneNode.Leaf(id = "leaf-2", tabs = listOf(tab2), activeTabId = tab2.id)

            val rootSplit =
                PaneNode.Split(
                    orientation = SplitOrientation.VERTICAL,
                    ratio = 0.5f,
                    first = leaf1,
                    second = leaf2,
                )

            // Dock tab1 into RIGHT quadrant of leaf-2
            val docked = rootSplit.dockTab(tab1, "leaf-2", DockQuadrant.RIGHT)

            // leaf-1 became empty and was pruned; leaf-2 is split horizontally into leaf-2 and new leaf
            val leaves = docked.allLeaves()
            assertEquals(2, leaves.size)
            assertTrue(leaves.none { it.id == "leaf-1" })
            assertNotNull(docked.findLeaf("leaf-2"))
            assertEquals(listOf(tab2), docked.findLeaf("leaf-2")?.tabs)

            val newLeaf = leaves.first { it.id != "leaf-2" }
            assertEquals(listOf(tab1), newLeaf.tabs)
            assertEquals("tab-1", newLeaf.activeTabId)
        }

        test("prevents no-op self-split when dropping single-tab leaf onto itself in split quadrant.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("Doc1.md"), title = "Doc1")
            val leaf1 = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1), activeTabId = tab1.id)

            val docked = leaf1.dockTab(tab1, "leaf-1", DockQuadrant.RIGHT)

            val resultLeaf = assertIs<PaneNode.Leaf>(docked)
            assertEquals("leaf-1", resultLeaf.id)
            assertEquals(listOf(tab1), resultLeaf.tabs)
        }

        test("deduplicates tab when docking into target leaf that already has same document.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("Doc1.md"), title = "Doc1")
            val tab1Duplicate =
                EditorTab(id = "tab-1-dup", rootId = RootId("root-1"), docId = DocId("Doc1.md"), title = "Doc1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("Doc2.md"), title = "Doc2")

            val leaf1 =
                PaneNode.Leaf(
                    id = "leaf-1",
                    tabs = listOf(tab1Duplicate, tab2),
                    activeTabId = tab1Duplicate.id,
                )
            val leaf2 = PaneNode.Leaf(id = "leaf-2", tabs = listOf(tab1), activeTabId = tab1.id)

            val split =
                PaneNode.Split(
                    orientation = SplitOrientation.HORIZONTAL,
                    ratio = 0.5f,
                    first = leaf1,
                    second = leaf2,
                )

            // Dock tab1Duplicate from leaf-1 into leaf-2 (CENTER)
            val docked = split.dockTab(tab1Duplicate, "leaf-2", DockQuadrant.CENTER)

            val targetLeaf = docked.findLeaf("leaf-2")
            assertNotNull(targetLeaf)
            assertEquals(1, targetLeaf.tabs.size)
            assertEquals("tab-1", targetLeaf.activeTabId)

            val sourceLeaf = docked.findLeaf("leaf-1")
            assertNotNull(sourceLeaf)
            assertEquals(listOf(tab2), sourceLeaf.tabs)
            assertEquals("tab-2", sourceLeaf.activeTabId)
        }
    }
}
