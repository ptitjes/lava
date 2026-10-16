package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.sync.NetworkSyncState
import io.github.ptitjes.lava.core.sync.PeerMetricsState
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val WorkbenchCircuitTest by testSuite {

    test("bootstraps default workspace without documents when workspace is empty") {
        val presenter = WorkbenchPresenter(
            treeStore = mockTreeStore(),
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
            val state = awaitItem()
            assertNotNull(state)
            assertNull(state.activeDocId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    test("manages deep-link navigation history stack with back and forward") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "root-1")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
        )

        presenter.test {
                var state = awaitItem()
                while (state.activeDocId != "doc-1") {
                    state = awaitItem()
                }
                assertEquals("root-1", state.activeRootId)
                assertEquals("doc-1", state.activeDocId)
                assertFalse(state.canGoBack)
                assertFalse(state.canGoForward)

                // Select second document (doc-2)
                state.eventSink(WorkbenchScreen.Event.SelectDocument(rootId = "root-1", docId = "doc-2"))
                state = awaitItem()
                while (state.activeDocId != "doc-2" || !state.canGoBack) {
                    state = awaitItem()
                }
                assertEquals("doc-2", state.activeDocId)
                assertTrue(state.canGoBack)
                assertFalse(state.canGoForward)

                // Select third document (doc-3#heading-a)
                state.eventSink(WorkbenchScreen.Event.SelectDocument(rootId = "root-1", docId = "doc-3", initialFragment = "heading-a"))
                state = awaitItem()
                while (state.activeDocId != "doc-3") {
                    state = awaitItem()
                }
                assertEquals("doc-3", state.activeDocId)
                assertTrue(state.canGoBack)

                // Navigate back to doc-2
                state.eventSink(WorkbenchScreen.Event.NavigateBack)
                state = awaitItem()
                while (state.activeDocId != "doc-2" || !state.canGoForward) {
                    state = awaitItem()
                }
                assertEquals("doc-2", state.activeDocId)
                assertTrue(state.canGoBack)
                assertTrue(state.canGoForward)

                // Navigate back to doc-1
                state.eventSink(WorkbenchScreen.Event.NavigateBack)
                state = awaitItem()
                while (state.activeDocId != "doc-1") {
                    state = awaitItem()
                }
                assertEquals("doc-1", state.activeDocId)
                assertFalse(state.canGoBack)
                assertTrue(state.canGoForward)

                // Navigate forward to doc-2
                state.eventSink(WorkbenchScreen.Event.NavigateForward)
                state = awaitItem()
                while (state.activeDocId != "doc-2") {
                    state = awaitItem()
                }
                assertEquals("doc-2", state.activeDocId)
                assertTrue(state.canGoBack)
                assertTrue(state.canGoForward)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("toggles activity bar items, primary sidebar, and secondary inspector panel") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "root-1")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
                var state = awaitItem()
                while (state.activeActivity != ActivityItem.EXPLORER) {
                    state = awaitItem()
                }
                assertEquals(ActivityItem.EXPLORER, state.activeActivity)
                assertTrue(state.isSidebarVisible)
                assertFalse(state.isInspectorVisible)

                // Switch activity to Search
                state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SEARCH))
                state = awaitItem()
                while (state.activeActivity != ActivityItem.SEARCH) {
                    state = awaitItem()
                }
                assertEquals(ActivityItem.SEARCH, state.activeActivity)
                assertTrue(state.isSidebarVisible)

                // Clicking active activity toggles sidebar off
                state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SEARCH))
                state = awaitItem()
                while (state.isSidebarVisible) {
                    state = awaitItem()
                }
                assertFalse(state.isSidebarVisible)

                // Toggle sidebar back on
                state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                state = awaitItem()
                while (!state.isSidebarVisible) {
                    state = awaitItem()
                }
                assertTrue(state.isSidebarVisible)

                // Toggle inspector panel on
                state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                state = awaitItem()
                while (!state.isInspectorVisible) {
                    state = awaitItem()
                }
                assertTrue(state.isInspectorVisible)

                // Switch inspector tab to Backlinks
                state.eventSink(WorkbenchScreen.Event.SelectInspectorTab(InspectorTab.BACKLINKS))
                state = awaitItem()
                while (state.activeInspectorTab != InspectorTab.BACKLINKS) {
                    state = awaitItem()
                }
                assertEquals(InspectorTab.BACKLINKS, state.activeInspectorTab)
                assertTrue(state.isInspectorVisible)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("handles modal Quick Switcher, diagnostics drawer, cursor position and word count") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "root-1")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
                var state = awaitItem()
                assertFalse(state.isQuickSwitcherOpen)
                assertFalse(state.isDiagnosticsDrawerOpen)

                // Trigger quick switcher
                state.eventSink(WorkbenchScreen.Event.TriggerQuickSwitcher)
                state = awaitItem()
                while (!state.isQuickSwitcherOpen) {
                    state = awaitItem()
                }
                assertTrue(state.isQuickSwitcherOpen)

                // Dismiss quick switcher
                state.eventSink(WorkbenchScreen.Event.DismissQuickSwitcher)
                state = awaitItem()
                while (state.isQuickSwitcherOpen) {
                    state = awaitItem()
                }
                assertFalse(state.isQuickSwitcherOpen)

                // Toggle diagnostics drawer
                state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
                state = awaitItem()
                while (!state.isDiagnosticsDrawerOpen) {
                    state = awaitItem()
                }
                assertTrue(state.isDiagnosticsDrawerOpen)

                // Update cursor position and word count
                state.eventSink(WorkbenchScreen.Event.UpdateCursorPosition(CursorPosition(line = 12, column = 4, offset = 142)))
                state = awaitItem()
                while (state.cursorPosition == null) {
                    state = awaitItem()
                }
                assertEquals(CursorPosition(line = 12, column = 4, offset = 142), state.cursorPosition)

                state.eventSink(WorkbenchScreen.Event.UpdateWordCount(450))
                state = awaitItem()
                while (state.wordCount != 450) {
                    state = awaitItem()
                }
                assertEquals(450, state.wordCount)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("supports interactive splitter resizing for sidebar and inspector") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "root-1")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
                var state = awaitItem()

                // Resize sidebar
                state.eventSink(WorkbenchScreen.Event.SetSidebarWidth(320f))
                state = awaitItem()
                while (state.sidebarWidthDp != 320f) {
                    state = awaitItem()
                }
                assertEquals(320f, state.sidebarWidthDp)

                // Resize inspector
                state.eventSink(WorkbenchScreen.Event.SetInspectorWidth(360f))
                state = awaitItem()
                while (state.inspectorWidthDp != 360f) {
                    state = awaitItem()
                }
                assertEquals(360f, state.inspectorWidthDp)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("opens and dismisses share root dialog overlay") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "root-1")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
                var state = awaitItem()
                assertEquals(null, state.activeShareRootId)

                // Open share root
                state.eventSink(WorkbenchScreen.Event.OpenShareRoot("vault-1"))
                state = awaitItem()
                while (state.activeShareRootId != "vault-1") {
                    state = awaitItem()
                }
                assertEquals("vault-1", state.activeShareRootId)

                // Dismiss share root
                state.eventSink(WorkbenchScreen.Event.DismissShareRoot)
                state = awaitItem()
                while (state.activeShareRootId != null) {
                    state = awaitItem()
                }
                assertEquals(null, state.activeShareRootId)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("opens and dismisses settings dialog overlay") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "root-1")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
            var state = awaitItem()
            assertFalse(state.isSettingsOpen)

            // Open settings
            state.eventSink(WorkbenchScreen.Event.OpenSettings)
            state = awaitItem()
            while (!state.isSettingsOpen) {
                state = awaitItem()
            }
            assertTrue(state.isSettingsOpen)
            assertEquals(WorkbenchOverlay.Settings, state.overlay)

            // Dismiss settings
            state.eventSink(WorkbenchScreen.Event.DismissOverlay)
            state = awaitItem()
            while (state.isSettingsOpen) {
                state = awaitItem()
            }
            assertFalse(state.isSettingsOpen)
            assertEquals(null, state.overlay)

            cancelAndIgnoreRemainingEvents()
        }
    }

    test("renders full workbench UI shell in Compose") {
        runComposeUiTest {
            val state = WorkbenchScreen.State(
                activeRootId = "root-main",
                activeDocId = "Welcome.md",
                activeDocumentTitle = "Welcome to Lava",
                isSidebarVisible = true,
                isInspectorVisible = true,
                activeActivity = ActivityItem.EXPLORER,
                activeInspectorTab = InspectorTab.METADATA,
            )

            setContent {
                LavaTheme {
                    WorkbenchUi(
                        state = state,
                        childContent = { _, _, _ -> },
                    )
                }
            }
        }
    }

    test("NavigationHistoryState updates coordinates and stack flags atomically.") {
        val history = NavigationHistoryState(
            initialRootId = "root-1",
            initialDocId = "doc-1",
            initialHeading = "intro",
        )
        assertEquals("root-1", history.activeRootId)
        assertEquals("doc-1", history.activeDocId)
        assertEquals("intro", history.activeHeading)
        assertFalse(history.canGoBack)
        assertFalse(history.canGoForward)

        history.recordNavigation("root-1", "doc-2")
        assertEquals("doc-2", history.activeDocId)
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)

        history.recordNavigation("root-1", "doc-3", "section-1")
        assertEquals("doc-3", history.activeDocId)
        assertEquals("section-1", history.activeHeading)
        assertTrue(history.canGoBack)

        val backPos = history.goBack()
        assertEquals(DocId("doc-2"), backPos?.docId)
        assertEquals("doc-2", history.activeDocId)
        assertNull(history.activeHeading)
        assertTrue(history.canGoBack)
        assertTrue(history.canGoForward)

        val forwardPos = history.goForward()
        assertEquals(DocId("doc-3"), forwardPos?.docId)
        assertEquals("doc-3", history.activeDocId)
        assertEquals("section-1", history.activeHeading)
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)

        history.updateActiveHeading("section-2")
        assertEquals("section-2", history.activeHeading)
        assertTrue(history.canGoBack)

        history.clear()
        assertNull(history.activeRootId)
        assertNull(history.activeDocId)
        assertFalse(history.canGoBack)
        assertFalse(history.canGoForward)
    }

    test("DefaultWorkbenchBootstrapper bootstraps empty workspace without documents.") {
        val treeStore = mockTreeStore()
        val bootstrapper = DefaultWorkbenchBootstrapper(treeStore)

        // When workspace is empty, it creates MainWorkspace root but returns null coords
        val initialCoords = bootstrapper.bootstrapIfNeeded(null, null)
        assertNull(initialCoords)

        treeStore.refreshRoots()
        val roots = treeStore.roots.value
        assertEquals(1, roots.size)
        assertEquals(RootId("MainWorkspace"), roots[0].rootId)

        val treeNodes = treeStore.observeTree(RootId("MainWorkspace")).value
        assertTrue(treeNodes.none { it is TreeNodeItemState.DocRef })

        // When already bootstrapped and coordinates provided
        val subsequentCoords = bootstrapper.bootstrapIfNeeded("MainWorkspace", "doc-1")
        assertNull(subsequentCoords)

        // When roots exist with a document and activeDocId is null
        treeStore.createDocRef(RootId("MainWorkspace"), DocId("doc-1"), "doc-1")
        val resolvedCoords = bootstrapper.bootstrapIfNeeded("MainWorkspace", null)
        assertNotNull(resolvedCoords)
        assertEquals("MainWorkspace", resolvedCoords.rootId)
        assertEquals("doc-1", resolvedCoords.docId)
    }

    test("BreadcrumbStateProducer produces breadcrumb segments with root, document, and heading.") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("workspace-1"), "workspace-1")),
            initialTrees = mapOf(
                RootId("workspace-1") to listOf(
                    TreeNodeItemState.DocRef(
                        nodeId = "node-doc-alpha",
                        rootId = RootId("workspace-1"),
                        parentId = null,
                        sortOrder = 0.0,
                        docId = DocId("doc-alpha"),
                        name = "Document Alpha",
                        docTypeId = DocTypeId("markdown"),
                    )
                )
            ),
        )

        data class TestBreadcrumbState(val segments: List<BreadcrumbSegment>) : com.slack.circuit.runtime.CircuitUiState

        val producer = BreadcrumbStateProducer(treeStore)
        val testPresenter = object : Presenter<TestBreadcrumbState> {
            @Composable
            override fun present(): TestBreadcrumbState = TestBreadcrumbState(
                segments = producer(
                    activeRootId = "workspace-1",
                    activeDocId = "doc-alpha",
                    activeDocumentTitle = "Document Alpha",
                    activeHeading = "Architecture Overview",
                )
            )
        }

        testPresenter.test {
            var state = awaitItem()
            while (state.segments.size < 3) {
                state = awaitItem()
            }
            val segments = state.segments
            assertEquals(3, segments.size)
            assertEquals(BreadcrumbKind.ROOT, segments[0].kind)
            assertEquals("workspace-1", segments[0].title)
            assertEquals(BreadcrumbKind.DOCUMENT, segments[1].kind)
            assertEquals("Document Alpha", segments[1].title)
            assertEquals(BreadcrumbKind.HEADING, segments[2].kind)
            assertEquals("Architecture Overview", segments[2].title)

            cancelAndIgnoreRemainingEvents()
        }
    }

    test("SecondaryInspectorPresenter lazily observes knowledge-graph flows and populates live collaborator roster.") {
        val inspectorPresenter = SecondaryInspectorPresenter(
            searchQueryService = mockSearchQueryService(
                outgoingReferences = listOf(
                    io.github.ptitjes.lava.core.tree.OutgoingReferenceState(
                        kind = io.github.ptitjes.lava.core.tree.OutgoingReferenceKind.DOCUMENT,
                        label = "TargetDoc",
                        target = "TargetDoc",
                    )
                )
            ),
            collaboratorPresenceProducer =
                object : CollaboratorPresenceStateProducer {
                    @Composable
                    override fun produce(
                        docId: DocId,
                        rope: TextRope<*>?,
                        onRevealBlock: ((BlockId) -> Unit)?,
                        getCurrentSelection: (() -> EditorSelection)?,
                    ): CollaboratorPresenceStateProducer.State =
                        CollaboratorPresenceStateProducer.State(
                            collaborators = listOf(
                                CollaboratorRosterItem(
                                    peerId = ReplicaId("peer-carol"),
                                    displayName = "Carol",
                                    colorSlot = 0,
                                )
                            )
                        )
                },
        )

        val isInspectorVisibleFlow = MutableStateFlow(false)
        val testPresenter = object : Presenter<SecondaryInspectorPresenter.State> {
            @Composable
            override fun present(): SecondaryInspectorPresenter.State {
                val isInspectorVisible by isInspectorVisibleFlow.collectAsRetainedState(initial = false)
                return inspectorPresenter(
                    currentDocId = "doc-1",
                    currentDocTitle = "Document One",
                    currentDocText = "Hello [TargetDoc](TargetDoc) reference",
                    isInspectorVisible = isInspectorVisible,
                    isBacklinksActive = false,
                )
            }
        }

        testPresenter.test {
                var state = awaitItem()

                // Inspector is closed: knowledge-graph query flows and presence observation are empty
                assertTrue(state.collaborators.isEmpty())
                assertTrue(state.incomingBacklinks.isEmpty())
                assertTrue(state.outgoingReferences.isEmpty())
                assertTrue(state.semanticAssertions.isEmpty())
                assertTrue(state.unlinkedMentions.isEmpty())

                // Toggle inspector tab
                state.eventSink(SecondaryInspectorPresenter.Event.SelectTab(InspectorTab.ROSTER))
                state = awaitItem()
                while (state.activeTab != InspectorTab.ROSTER) {
                    state = awaitItem()
                }
                assertEquals(InspectorTab.ROSTER, state.activeTab)

                // Toggle collapsible section
                state.eventSink(SecondaryInspectorPresenter.Event.ToggleSection(InspectorSection.INCOMING_BACKLINKS))
                state = awaitItem()
                while (state.expandedSections.contains(InspectorSection.INCOMING_BACKLINKS)) {
                    state = awaitItem()
                }
                assertFalse(state.expandedSections.contains(InspectorSection.INCOMING_BACKLINKS))

                // Open inspector to activate knowledge-graph flows and presence observation
                isInspectorVisibleFlow.value = true
                state = awaitItem()
                while (state.outgoingReferences.isEmpty() || state.collaborators.isEmpty()) {
                    state = awaitItem()
                }
                assertEquals(1, state.outgoingReferences.size)
                assertEquals("TargetDoc", state.outgoingReferences.first().target)
                assertEquals(1, state.collaborators.size)
                assertEquals(ReplicaId("peer-carol"), state.collaborators.first().peerId)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("handles sealed WorkbenchOverlay transitions and breadcrumb navigation.") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("vault-main"), "vault-main")),
            initialTrees = mapOf(
                RootId("vault-main") to listOf(
                    TreeNodeItemState.DocRef(
                        nodeId = "node-doc-main",
                        rootId = RootId("vault-main"),
                        parentId = null,
                        sortOrder = 0.0,
                        docId = DocId("doc-main"),
                        name = "doc-main",
                        docTypeId = DocTypeId("markdown"),
                    )
                )
            ),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(initialRootId = "vault-main", initialDocId = "doc-main"),
        )

        presenter.test {
                var state = awaitItem()
                while (state.activeDocId != "doc-main") {
                    state = awaitItem()
                }
                assertNull(state.overlay)

                // Show QuickSwitcher via sealed ShowOverlay event
                state.eventSink(WorkbenchScreen.Event.ShowOverlay(WorkbenchOverlay.QuickSwitcher))
                state = awaitItem()
                while (state.overlay != WorkbenchOverlay.QuickSwitcher) {
                    state = awaitItem()
                }
                assertEquals(WorkbenchOverlay.QuickSwitcher, state.overlay)
                assertTrue(state.isQuickSwitcherOpen)

                // Dismiss overlay
                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                state = awaitItem()
                while (state.overlay != null) {
                    state = awaitItem()
                }
                assertNull(state.overlay)
                assertFalse(state.isQuickSwitcherOpen)

                // Show DiagnosticsDrawer via sealed ShowOverlay event
                state.eventSink(WorkbenchScreen.Event.ShowOverlay(WorkbenchOverlay.DiagnosticsDrawer))
                state = awaitItem()
                while (state.overlay != WorkbenchOverlay.DiagnosticsDrawer) {
                    state = awaitItem()
                }
                assertEquals(WorkbenchOverlay.DiagnosticsDrawer, state.overlay)
                assertTrue(state.isDiagnosticsDrawerOpen)

                // Dismiss via SetDiagnosticsDrawerOpen(false)
                state.eventSink(WorkbenchScreen.Event.SetDiagnosticsDrawerOpen(false))
                state = awaitItem()
                while (state.isDiagnosticsDrawerOpen) {
                    state = awaitItem()
                }
                assertFalse(state.isDiagnosticsDrawerOpen)

                // Navigate to breadcrumb
                state.eventSink(
                    WorkbenchScreen.Event.NavigateToBreadcrumb(
                        BreadcrumbSegment(
                            id = "seg-1",
                            title = "Section Heading",
                            kind = BreadcrumbKind.HEADING,
                            rootId = "vault-main",
                            docId = "doc-main",
                            fragment = "section-overview",
                        )
                    )
                )
                state = awaitItem()
                while (state.activeHeading != "section-overview") {
                    state = awaitItem()
                }
                assertEquals("section-overview", state.activeHeading)

                cancelAndIgnoreRemainingEvents()
        }
    }

    test("renders without embedded top bar when embedsTopBarInWindowContent is false") {
        runComposeUiTest {
            val desktopSlotHost =
                object : WorkbenchShellHost {
                    override val embedsTopBarInWindowContent: Boolean = false
                    override val supportsNativeDetachedWindows: Boolean = true

                    @Composable
                    override fun OverlayHost(
                        overlay: WorkbenchOverlay?,
                        onDismiss: () -> Unit,
                        content: @Composable (WorkbenchOverlay) -> Unit,
                    ) {
                        if (overlay != null) {
                            content(overlay)
                        }
                    }
                }

            setContent {
                LavaTheme {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = "doc-1",
                                activeDocumentTitle = "Desktop Slot Doc",
                            ),
                        shellHost = desktopSlotHost,
                        childContent = { _, _, _ -> },
                    )
                }
            }

            // Embedded top bar search trigger should not be rendered in Desktop-slot mode
            onNode(androidx.compose.ui.test.hasText("Quick Switcher (⌘K)")).assertDoesNotExist()
        }
    }

    test("renders compact mobile shell with bottom navigation bar and DrawerCard sheets below 600dp") {
        runComposeUiTest {
            setContent {
                LavaTheme {
                    androidx.compose.foundation.layout.Box(
                        modifier =
                            androidx.compose.ui.Modifier.size(
                                width = 420.dp,
                                height = 800.dp,
                            ),
                    ) {
                        WorkbenchUi(
                            state =
                                WorkbenchScreen.State(
                                    activeRootId = "vault-1",
                                    activeDocId = "doc-1",
                                    activeDocumentTitle = "Mobile Doc",
                                ),
                            childContent = { screen, _, _ ->
                                androidx.compose.foundation.layout.Box(
                                    modifier =
                                        androidx.compose.ui.Modifier.semantics {
                                            contentDescription = "screen:${screen::class.simpleName}"
                                        },
                                )
                            },
                        )
                    }
                }
            }

            onNode(androidx.compose.ui.test.hasContentDescription("EXPLORER")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("EDITOR")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("SEARCH")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("KEYRING")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("SETTINGS")).assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasContentDescription("Settings")).assertExists()
        }
    }

    test("clicking Settings button in top bar triggers OpenSettings event") {
        runComposeUiTest {
            var openSettingsFired = false
            setContent {
                LavaTheme {
                    WorkbenchTopBarContent(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = "doc-1",
                                eventSink = { event ->
                                    if (event is WorkbenchScreen.Event.OpenSettings) {
                                        openSettingsFired = true
                                    }
                                },
                            ),
                    )
                }
            }

            onNode(androidx.compose.ui.test.hasContentDescription("Settings")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("Settings")).performClick()
            assertTrue(openSettingsFired)
        }
    }

    test("shows usage tour prompt after onboarding and activates tour hook on start") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("personal"), "Personal")),
        )
        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(showUsageTourPrompt = true),
        )

        presenter.test {
            var state = awaitItem()
            while (!state.isUsageTourPromptVisible) {
                state = awaitItem()
            }
            assertTrue(state.isUsageTourPromptVisible)
            assertFalse(state.isUsageTourActive)

            state.eventSink(WorkbenchScreen.Event.StartUsageTour)
            state = awaitItem()
            while (state.isUsageTourPromptVisible || !state.isUsageTourActive) {
                state = awaitItem()
            }
            assertFalse(state.isUsageTourPromptVisible)
            assertTrue(state.isUsageTourActive)
            cancelAndIgnoreRemainingEvents()
        }
    }

    test("skips usage tour prompt cleanly without activating tour") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("personal"), "Personal")),
        )
        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(showUsageTourPrompt = true),
        )

        presenter.test {
            var state = awaitItem()
            while (!state.isUsageTourPromptVisible) {
                state = awaitItem()
            }

            state.eventSink(WorkbenchScreen.Event.SkipUsageTour)
            state = awaitItem()
            while (state.isUsageTourPromptVisible) {
                state = awaitItem()
            }
            assertFalse(state.isUsageTourPromptVisible)
            assertFalse(state.isUsageTourActive)
            cancelAndIgnoreRemainingEvents()
        }
    }

    test("does not show usage tour prompt on returning launches") {
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("personal"), "Personal")),
        )
        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(),
        )

        presenter.test {
            val state = awaitItem()
            assertFalse(state.isUsageTourPromptVisible)
            assertFalse(state.isUsageTourActive)
            cancelAndIgnoreRemainingEvents()
        }
    }

    test("renders usage tour prompt with Start Usage Tour and Skip actions in Compose") {
        val events = mutableListOf<WorkbenchScreen.Event>()
        runComposeUiTest {
            setContent {
                LavaTheme {
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier.size(width = 1024.dp, height = 768.dp),
                    ) {
                        WorkbenchUi(
                            state = WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                isUsageTourPromptVisible = true,
                                eventSink = { events.add(it) },
                            ),
                            childContent = { _, _, _ -> },
                        )
                    }
                }
            }

            waitForIdle()
            onNode(androidx.compose.ui.test.hasText("Start Usage Tour")).assertExists()
            onNode(androidx.compose.ui.test.hasText("Skip")).assertExists()
            onNode(androidx.compose.ui.test.hasText("Start Usage Tour")).performClick()
            onNode(androidx.compose.ui.test.hasText("Skip")).performClick()
            waitForIdle()
            assertTrue(events.contains(WorkbenchScreen.Event.StartUsageTour))
            assertTrue(events.contains(WorkbenchScreen.Event.SkipUsageTour))
        }
    }
}

private fun mockTreeStore(
    initialRoots: List<RootItemState> = emptyList(),
    initialTrees: Map<RootId, List<TreeNodeItemState>> = emptyMap(),
): TreeStore {
    val rootsFlow = MutableStateFlow(initialRoots)
    val treeFlows = initialTrees.mapValues { MutableStateFlow(it.value) }.toMutableMap()
    return mock {
        every { roots } returns rootsFlow
        every { observeTree(any()) } calls { (rootId: RootId) ->
            treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        }
        everySuspend { docIdsForRoot(any()) } calls { (rootId: RootId) ->
            treeFlows[rootId]?.value?.filterIsInstance<TreeNodeItemState.DocRef>()?.map { it.docId }?.toSet() ?: emptySet()
        }
        everySuspend { refreshRoots() } returns Unit
        everySuspend { setRootShared(any(), any()) } returns Unit
        everySuspend { createRoot(any(), any()) } calls { (name: String, rootId: RootId) ->
            val root = RootItemState(rootId, name)
            rootsFlow.value = rootsFlow.value + root
            if (!treeFlows.containsKey(rootId)) {
                treeFlows[rootId] = MutableStateFlow(emptyList())
            }
            root
        }
        everySuspend { createDocRef(any(), any(), any(), any()) } calls { (rootId: RootId, docId: DocId, name: String, _: Any?) ->
            val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
            val docRef = TreeNodeItemState.DocRef(
                nodeId = "node-${docId.value}",
                rootId = rootId,
                parentId = null,
                sortOrder = flow.value.size.toDouble(),
                docId = docId,
                name = name,
                docTypeId = DocTypeId("markdown"),
            )
            flow.value = flow.value + docRef
            docRef
        }
    }
}

private fun mockDocumentStore(): DocumentStore = mock {
    every { observeDocument(any(), any()) } returns emptyFlow()
}

private fun mockSearchQueryService(
    outgoingReferences: List<io.github.ptitjes.lava.core.tree.OutgoingReferenceState> = emptyList(),
): SearchQueryService = mock {
    every { observeBacklinks(any<String>()) } returns MutableStateFlow(emptyList())
    every { observeIncomingBacklinkGroups(any()) } returns MutableStateFlow(emptyList())
    every { observeOutgoingReferences(any(), any()) } returns MutableStateFlow(outgoingReferences)
    every { observeSemanticAssertionGroups(any(), any()) } returns MutableStateFlow(emptyList())
    every { observeUnlinkedMentions(any(), any()) } returns MutableStateFlow(emptyList())
}

private fun mockNetworkDiagnosticsService(): NetworkDiagnosticsService = mock {
    every { syncState } returns MutableStateFlow(NetworkSyncState())
    every { peerMetrics } returns MutableStateFlow(emptyMap<ReplicaId, PeerMetricsState>())
}

private fun mockPresenceService(
    initialPresence: Map<ReplicaId, PeerPresence> = emptyMap(),
): PresenceService = mock {
    every { localPeerId } returns ReplicaId("local")
    every { observePresence(any()) } returns MutableStateFlow(initialPresence)
    every { observePresenceState(any()) } returns MutableStateFlow(
        io.github.ptitjes.lava.core.sync.PresenceState(
            docId = DocId("doc-1"),
            localPeerId = ReplicaId("local"),
            remoteCarets = initialPresence.values.map {
                io.github.ptitjes.lava.core.sync.PresenceCaret(
                    peerId = it.peerId,
                    displayName = it.peerId.value,
                    offset = 10,
                )
            },
        )
    )
}
