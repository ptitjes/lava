package io.github.ptitjes.lava.ui.contracts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.store.InMemoryDurableStore

val UiContractsTest by testSuite(testConfig = TestConfig.composeUiTest()) {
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
            assertEquals("A1B2-C3D4-E5F6-0718", formatFingerprint("persona:A1B2C3D4E5F6071829"))

            val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
            val persona = personaStore.mint(random = kotlin.random.Random(42))
            val inception = checkNotNull(personaStore.graph(persona.id))
                .statements
                .filterIsInstance<Inception>()
                .first()

            val uri =
                generateContactCardUri(
                    personaId = persona.id,
                    inception = inception,
                    displayName = "Alice Wonderland",
                    rendezvousHint = "relay.local",
                )
            assertTrue(uri.startsWith("lava:user?p=${persona.id.value}"))

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals(persona.id.value, parsed.personaId)
            assertEquals("Alice Wonderland", parsed.displayName)
            assertEquals(inception.wire.toHexString(), parsed.compactInceptionHex)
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

        test("closeOtherTabs and closeAllTabs prune leaves and retain active selection.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Doc 1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Doc 2")
            val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Doc 3")
            val leaf1 = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1, tab2), activeTabId = "tab-1")
            val leaf2 = PaneNode.Leaf(id = "leaf-2", tabs = listOf(tab3), activeTabId = "tab-3")
            val split =
                PaneNode.Split(
                    orientation = SplitOrientation.HORIZONTAL,
                    first = leaf1,
                    second = leaf2,
                )

            val keptOnlyTab2 = split.closeOtherTabs("tab-2")
            assertEquals(listOf("tab-2"), keptOnlyTab2.allTabs().map { it.id })
            assertTrue(keptOnlyTab2 is PaneNode.Leaf)
            assertEquals("tab-2", keptOnlyTab2.activeTabId)

            val closedAll = split.closeAllTabs()
            assertTrue(closedAll.allTabs().isEmpty())
        }

        test("openTab backfills docTypeId and updateTabDocTypeId updates matching tabs.") {
            val initialTab =
                EditorTab(
                    id = "tab-1",
                    rootId = RootId("root-1"),
                    docId = DocId("doc-1"),
                    title = "Notes",
                    docTypeId = null,
                )
            val leaf = PaneNode.Leaf(id = "leaf-1", tabs = listOf(initialTab), activeTabId = "tab-1")

            val reopened =
                leaf.openTab(
                    EditorTab(
                        id = "tab-2",
                        rootId = RootId("root-1"),
                        docId = DocId("doc-1"),
                        title = "Notes",
                        docTypeId = "lava:type:markdown",
                    ),
                )
            assertEquals("lava:type:markdown", reopened.allTabs().single().docTypeId)

            val preserved =
                reopened.openTab(
                    EditorTab(
                        id = "tab-3",
                        rootId = RootId("root-1"),
                        docId = DocId("doc-1"),
                        title = "Notes",
                        docTypeId = null,
                    ),
                )
            assertEquals("lava:type:markdown", preserved.allTabs().single().docTypeId)

            val updated =
                preserved.updateTabDocTypeId(
                    RootId("root-1"),
                    DocId("doc-1"),
                    "lava:type:markdown-ld",
                )
            assertEquals("lava:type:markdown-ld", updated.allTabs().single().docTypeId)
        }
    }

    testSuite("DefaultWorkbenchShellHost OverlayHost") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("presents compact overlays as full-screen modals with Back and Close headers.") {
            var dismissed = false
            setContent {
                LavaTheme {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        DefaultWorkbenchShellHost.OverlayHost(
                            overlay = WorkbenchOverlay.QuickSwitcher,
                            onDismiss = { dismissed = true },
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                LavaText("Search Content")
                            }
                        }
                    }
                }
            }

            onNodeWithText("Quick Switcher").assertExists()
            onNodeWithText("Back").assertExists()
            onNodeWithContentDescription("Close").assertExists()
            onNodeWithText("Search Content").assertExists()

            onNodeWithText("Back").performClick()
            assertTrue(dismissed)
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("presents animated compact Settings overlay without host header.") {
            setContent {
                LavaTheme {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        DefaultWorkbenchShellHost.OverlayHost(
                            overlay = WorkbenchOverlay.Settings,
                            onDismiss = {},
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                LavaText("Settings Content")
                            }
                        }
                    }
                }
            }

            waitForIdle()
            onNodeWithText("Settings Content").assertExists()
            onNodeWithText("Back").assertDoesNotExist()
        }
    }
}
