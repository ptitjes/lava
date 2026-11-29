package io.github.ptitjes.lava.ui.contracts

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val UiContractsTest by testSuite {
    testSuite("AppLifecycle") {
        test("closes registered closeables idempotently.") {
            val lifecycle = AppLifecycle()
            var closed1 = false
            var closed2 = false

            lifecycle.registerCloseable { closed1 = true }
            lifecycle.registerCloseable { closed2 = true }

            assertFalse(closed1)
            assertFalse(closed2)

            lifecycle.close()

            assertTrue(closed1)
            assertTrue(closed2)

            // Calling close again is idempotent
            lifecycle.close()
            assertTrue(closed1)
        }
    }

    testSuite("Tree utilities") {
        test("calculates base name selection range excluding file extension.") {
            assertEquals(0 to 8, calculateBaseNameSelection("document.mdld"))
            assertEquals(0 to 4, calculateBaseNameSelection("file.txt"))
            assertEquals(0 to 6, calculateBaseNameSelection("README"))
        }
    }

    testSuite("CommandPaletteCatalog") {
        test("filters commands by query and returns all defaults when empty.") {
            val filtered = CommandPaletteCatalog.filter("sidebar")
            assertTrue(filtered.any { it.id == "workbench:toggle-sidebar" })

            val all = CommandPaletteCatalog.filter("")
            assertEquals(CommandPaletteCatalog.DEFAULT_COMMANDS.size, all.size)
        }
    }

    testSuite("ContactCard") {
        test("formats fingerprints and round-trips contact card URIs.") {
            val formatted = formatFingerprint("A1B2C3D4E5F6071829")
            assertEquals("A1B2-C3D4-E5F6-0718", formatted)

            val uri =
                generateContactCardUri(
                    userId = "user-123",
                    displayName = "Alice Wonderland",
                    masterPublicKeyHex = "A1B2C3D4",
                    encryptionPublicKeyHex = "E5F6",
                    rendezvousHint = "relay.local",
                )
            assertTrue(uri.startsWith("lava:user?id=user-123"))

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals("user-123", parsed.userId)
            assertEquals("Alice Wonderland", parsed.displayName)
            assertEquals("A1B2C3D4", parsed.masterPublicKeyHex)
            assertEquals("E5F6", parsed.encryptionPublicKeyHex)
            assertEquals("relay.local", parsed.rendezvousHint)
        }
    }

    testSuite("WorkbenchGeometry") {
        test("round-trips workbench geometry through serialization.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Doc 1")
            val tab2 =
                EditorTab(
                    id = "tab-2",
                    rootId = RootId("root-1"),
                    docId = DocId("doc-2"),
                    title = "Doc 2",
                    isPinned = true,
                )
            val leaf = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1, tab2), activeTabId = "tab-1")
            val geometry = WorkbenchGeometry(rootPane = leaf, activeLeafId = "leaf-1", activeTabId = "tab-1")

            val encoded = WorkbenchGeometrySerializer.encode(geometry)
            val decoded = WorkbenchGeometrySerializer.decode(encoded)

            assertEquals(geometry.activeLeafId, decoded.activeLeafId)
            assertEquals(geometry.activeTabId, decoded.activeTabId)
            val decodedLeaf = decoded.rootPane as PaneNode.Leaf
            assertEquals(2, decodedLeaf.tabs.size)
            assertEquals("Doc 1", decodedLeaf.tabs[0].title)
            assertEquals("Doc 2", decodedLeaf.tabs[1].title)
            assertTrue(decodedLeaf.tabs[1].isPinned)
        }

        test("opens tabs, splits leaves, and closes tabs in geometry tree.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Doc 1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Doc 2")
            val rootLeaf = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1), activeTabId = "tab-1")

            // Open tab
            val withTab2 = rootLeaf.openTab(tab2)
            assertEquals(listOf("tab-1", "tab-2"), withTab2.allTabs().map { it.id })

            // Split leaf
            val split =
                withTab2.splitLeaf(
                    leafId = "leaf-1",
                    orientation = SplitOrientation.HORIZONTAL,
                    activeTabId = "tab-2",
                )
            assertTrue(split is PaneNode.Split)
            assertEquals(2, split.allLeaves().size)

            // Close tab
            val afterClose = split.closeTab("tab-2")
            assertNotNull(afterClose)
            assertEquals(listOf("tab-1"), afterClose.allTabs().map { it.id })
        }
    }
}
