package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.buildTocTree
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.PersonaAnomalyKind
import io.github.ptitjes.lava.core.identity.PersonaAnomalyRecord
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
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
import io.github.ptitjes.lava.core.tree.TreeChangeEvent
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.ActivityItem
import io.github.ptitjes.lava.ui.contracts.BreadcrumbKind
import io.github.ptitjes.lava.ui.contracts.BreadcrumbSegment
import io.github.ptitjes.lava.ui.contracts.BreadcrumbSibling
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.CursorPosition
import io.github.ptitjes.lava.ui.contracts.DocumentModeRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentOutlineRegistry
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.InMemoryWorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.contracts.InspectorSection
import io.github.ptitjes.lava.ui.contracts.InspectorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.PersonaAnomalyBannerItem
import io.github.ptitjes.lava.ui.contracts.SecondaryInspectorEvent
import io.github.ptitjes.lava.ui.contracts.SecondaryInspectorState
import io.github.ptitjes.lava.ui.contracts.SyncStatus
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
import io.github.ptitjes.lava.ui.contracts.WorkbenchOverlay
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchShellHost
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val WorkbenchCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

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

    composeUiTest("renders full workbench UI shell in Compose") {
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
        val testPresenter = object : Presenter<SecondaryInspectorState> {
            @Composable
            override fun present(): SecondaryInspectorState {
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
                state.eventSink(SecondaryInspectorEvent.SelectTab(InspectorTab.ROSTER))
                state = awaitItem()
                while (state.activeTab != InspectorTab.ROSTER) {
                    state = awaitItem()
                }
                assertEquals(InspectorTab.ROSTER, state.activeTab)

                // Toggle collapsible section
                state.eventSink(SecondaryInspectorEvent.ToggleSection(InspectorSection.INCOMING_BACKLINKS))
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

    composeUiTest("renders without embedded top bar when embedsTopBarInWindowContent is false") {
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

    composeUiTest("renders compact mobile shell with compact top bar below 600dp") {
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
                                    openDocumentCount = 3,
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

            onNode(androidx.compose.ui.test.hasContentDescription("Toggle Navigation Drawer")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("Quick Switcher")).assertExists()
            onNode(androidx.compose.ui.test.hasText("3")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("Document menu")).assertExists()
            onNode(androidx.compose.ui.test.hasContentDescription("Settings")).assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasContentDescription("Toggle Inspector")).assertDoesNotExist()

            // Bottom navigation bar should not exist
            onNode(androidx.compose.ui.test.hasContentDescription("EDITOR")).assertDoesNotExist()

            // Open left navigation drawer
            onNode(androidx.compose.ui.test.hasContentDescription("Toggle Navigation Drawer")).performClick()
            onNode(androidx.compose.ui.test.hasText("Files")).assertExists()
            onNode(androidx.compose.ui.test.hasText("Contacts")).assertExists()
            onNode(androidx.compose.ui.test.hasText("Search")).assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasText("Peers")).assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasContentDescription("Close sidebar")).assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasText("Backlinks")).assertDoesNotExist()
    }

    composeUiTest("compact shell auto-closes navigation drawer when document is selected") {
            var selectedDocId: String? = null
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
                                    eventSink = { event ->
                                        if (event is WorkbenchScreen.Event.SelectDocument) {
                                            selectedDocId = event.docId
                                        }
                                    },
                                ),
                            childContent = { screen, _, onNavEvent ->
                                if (screen is io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen) {
                                    androidx.compose.foundation.layout.Box(
                                        modifier =
                                            androidx.compose.ui.Modifier.clickable {
                                                onNavEvent(
                                                    com.slack.circuit.foundation.NavEvent.GoTo(
                                                        io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen(
                                                            rootId = io.github.ptitjes.lava.core.foundation.RootId("vault-1"),
                                                            docId = io.github.ptitjes.lava.core.foundation.DocId("doc-2"),
                                                        ),
                                                    ),
                                                )
                                            }.semantics {
                                                contentDescription = "mock-tree-item"
                                            },
                                    ) {
                                        io.github.ptitjes.lava.ui.kit.LavaText("Select Doc 2")
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // Open drawer
            onNode(androidx.compose.ui.test.hasContentDescription("Toggle Navigation Drawer")).performClick()
            onNode(androidx.compose.ui.test.hasContentDescription("mock-tree-item")).assertExists()

            // Click document item
            onNode(androidx.compose.ui.test.hasContentDescription("mock-tree-item")).performClick()
            assertEquals("doc-2", selectedDocId)

            // Drawer should now be closed
            onNode(androidx.compose.ui.test.hasContentDescription("mock-tree-item")).assertDoesNotExist()
    }

    composeUiTest("compact shell passes active document coordinates to TreeNavigatorScreen") {
        var capturedTreeScreen: io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen? = null
        setContent {
            LavaTheme {
                Box(modifier = Modifier.size(width = 420.dp, height = 800.dp)) {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = "doc-active",
                                activeDocumentTitle = "Active Doc",
                            ),
                        childContent = { screen, _, _ ->
                            if (screen is io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen) {
                                capturedTreeScreen = screen
                                io.github.ptitjes.lava.ui.kit.LavaText("Tree")
                            }
                        },
                    )
                }
            }
        }

        onNode(hasContentDescription("Toggle Navigation Drawer")).performClick()
        waitForIdle()

        assertEquals(
            io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen(
                initialRootId = "vault-1",
                activeRootId = "vault-1",
                activeDocId = "doc-active",
            ),
            capturedTreeScreen,
        )
    }

    composeUiTest("compact shell keeps island toolbars visible when editor content fits viewport") {
        setContent {
            LavaTheme {
                Box(modifier = Modifier.size(width = 420.dp, height = 800.dp)) {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = "doc-short",
                                activeDocumentTitle = "Short Doc",
                            ),
                        childContent = { _, _, _ ->
                            LazyColumn(
                                modifier =
                                    Modifier.fillMaxSize().semantics {
                                        contentDescription = "editor-scroll-list"
                                    },
                            ) {
                                items(2) { index ->
                                    Box(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                        io.github.ptitjes.lava.ui.kit.LavaText("Line $index")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()

        onNode(hasContentDescription("editor-scroll-list")).performTouchInput { swipeUp() }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()

        onNode(hasContentDescription("editor-scroll-list")).performTouchInput { swipeDown() }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()
    }

    composeUiTest("compact shell keeps island toolbars visible on small or slow drags") {
        setContent {
            LavaTheme {
                Box(modifier = Modifier.size(width = 420.dp, height = 800.dp)) {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = "doc-long",
                                activeDocumentTitle = "Long Doc",
                            ),
                        childContent = { _, _, _ ->
                            LazyColumn(
                                modifier =
                                    Modifier.fillMaxSize().semantics {
                                        contentDescription = "editor-scroll-list"
                                    },
                            ) {
                                items(50) { index ->
                                    Box(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                        io.github.ptitjes.lava.ui.kit.LavaText("Line $index")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()

        // Small drag upward (20dp total).
        onNode(hasContentDescription("editor-scroll-list")).performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(centerX, centerY),
                end = androidx.compose.ui.geometry.Offset(centerX, centerY - 20f),
                durationMillis = 100L,
            )
        }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()

        // Long slow drag upward (160dp over 1600ms = 100 dp/s).
        onNode(hasContentDescription("editor-scroll-list")).performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(centerX, centerY),
                end = androidx.compose.ui.geometry.Offset(centerX, centerY - 160f),
                durationMillis = 1_600L,
            )
        }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()
    }

    composeUiTest("compact shell hides island toolbars on downward scroll and shows on upward scroll") {
        setContent {
            LavaTheme {
                Box(modifier = Modifier.size(width = 420.dp, height = 800.dp)) {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = "doc-long",
                                activeDocumentTitle = "Long Doc",
                            ),
                        childContent = { _, _, _ ->
                            LazyColumn(
                                modifier =
                                    Modifier.fillMaxSize().semantics {
                                        contentDescription = "editor-scroll-list"
                                    },
                            ) {
                                items(50) { index ->
                                    Box(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                        io.github.ptitjes.lava.ui.kit.LavaText("Line $index")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()

        onNode(hasContentDescription("editor-scroll-list")).performTouchInput { swipeUp() }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertDoesNotExist()
        onNode(hasContentDescription("Quick Switcher")).assertDoesNotExist()

        onNode(hasContentDescription("editor-scroll-list")).performTouchInput { swipeDown() }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()
    }

    composeUiTest("compact shell restores island toolbars when active document changes") {
        var activeDocId by mutableStateOf("doc-1")
        setContent {
            LavaTheme {
                Box(modifier = Modifier.size(width = 420.dp, height = 800.dp)) {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                activeDocId = activeDocId,
                                activeDocumentTitle = activeDocId,
                            ),
                        childContent = { _, _, _ ->
                            LazyColumn(
                                modifier =
                                    Modifier.fillMaxSize().semantics {
                                        contentDescription = "editor-scroll-list"
                                    },
                            ) {
                                items(50) { index ->
                                    Box(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                        io.github.ptitjes.lava.ui.kit.LavaText("Line $index")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        onNode(hasContentDescription("editor-scroll-list")).performTouchInput { swipeUp() }
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertDoesNotExist()
        onNode(hasContentDescription("Quick Switcher")).assertDoesNotExist()

        activeDocId = "doc-2"
        waitForIdle()

        onNode(hasContentDescription("Toggle Navigation Drawer")).assertExists()
        onNode(hasContentDescription("Quick Switcher")).assertExists()
    }

    composeUiTest("compact shell renders inspector panel as right drawer when isInspectorVisible is true") {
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
                                    isInspectorVisible = true,
                                ),
                            childContent = { _, _, _ -> },
                        )
                    }
                }
            }

            onNode(androidx.compose.ui.test.hasText("Info")).assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasText("Outline")).assertExists()
            onNode(androidx.compose.ui.test.hasText("Peers")).assertExists()
            onNode(androidx.compose.ui.test.hasText("Links")).assertExists()
    }

    composeUiTest("clicking Settings button in top bar triggers OpenSettings event") {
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

    composeUiTest("renders usage tour prompt with Start Usage Tour and Skip actions in Compose") {
        val events = mutableListOf<WorkbenchScreen.Event>()
        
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

    test("surfaces persona anomalies from IdentityStore, navigates to DeviceManagement, and acknowledges anomaly") {
        val anomaliesFlow =
            MutableStateFlow(
                listOf(
                    PersonaAnomalyRecord(
                        id = "fork-1",
                        personaId = "persona:alice",
                        kind = PersonaAnomalyKind.FORK,
                        deviceDidKey = "did:key:zRogue",
                        proposerDidKey = "did:key:zRogue",
                        statementHashHex = "aaaa1111",
                        secondStatementHashHex = "bbbb2222",
                        detectedAtMillis = 1234L,
                    ),
                ),
            )
        val identityStore =
            mock<IdentityStore> {
                every { identityState } returns MutableStateFlow<UserIdentityState?>(null)
                every { personaAnomalies } returns anomaliesFlow
                everySuspend { acknowledgePersonaAnomaly(any()) } calls { (id: String) ->
                    anomaliesFlow.value = anomaliesFlow.value.filterNot { it.id == id }
                }
            }

        val presenter =
            WorkbenchPresenter(
                treeStore =
                    mockTreeStore(
                        initialRoots = listOf(RootItemState(RootId("personal"), "Personal")),
                    ),
                documentStore = mockDocumentStore(),
                searchQueryService = mockSearchQueryService(),
                networkDiagnosticsService = mockNetworkDiagnosticsService(),
                screen = WorkbenchScreen(),
                identityStore = identityStore,
            )

        presenter.test {
            var state = awaitItem()
            while (state.personaAnomalies.isEmpty()) {
                state = awaitItem()
            }
            assertEquals(1, state.personaAnomalies.size)
            assertEquals("fork-1", state.personaAnomalies.first().id)
            assertEquals(PersonaAnomalyKind.FORK, state.personaAnomalies.first().kind)

            state.eventSink(WorkbenchScreen.Event.OpenDeviceManagement)
            state = awaitItem()
            while (state.overlay !is WorkbenchOverlay.DeviceManagement) {
                state = awaitItem()
            }
            assertTrue(state.isDeviceManagementOpen)

            state.eventSink(WorkbenchScreen.Event.AcknowledgePersonaAnomaly("fork-1"))
            state = awaitItem()
            while (state.personaAnomalies.isNotEmpty()) {
                state = awaitItem()
            }
            assertTrue(state.personaAnomalies.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("renders persistent persona security alert banner and routes DeviceManagement overlay") {
        val events = mutableListOf<WorkbenchScreen.Event>()
        var renderedOverlayScreen: com.slack.circuit.runtime.screen.Screen? = null
        var overlay by mutableStateOf<WorkbenchOverlay?>(null)
        val anomaly =
            PersonaAnomalyBannerItem(
                id = "fork-ui-1",
                kind = PersonaAnomalyKind.FORK,
                deviceDidKey = "did:key:zForkedDevice",
                proposerDidKey = "did:key:zForkedDevice",
                statementHashHex = "abcd1234",
                secondStatementHashHex = "ef567890",
                detectedAtMillis = 5000L,
            )

        setContent {
            LavaTheme {
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier.size(width = 1024.dp, height = 768.dp),
                ) {
                    WorkbenchUi(
                        state =
                            WorkbenchScreen.State(
                                activeRootId = "vault-1",
                                personaAnomalies = listOf(anomaly),
                                overlay = overlay,
                                eventSink = { event ->
                                    events.add(event)
                                    if (event is WorkbenchScreen.Event.OpenDeviceManagement) {
                                        overlay = WorkbenchOverlay.DeviceManagement
                                    }
                                },
                            ),
                        childContent = { screen, _, _ ->
                            if (screen is io.github.ptitjes.lava.ui.contracts.DevicePairingScreen) {
                                renderedOverlayScreen = screen
                            }
                        },
                    )
                }
            }
        }

        waitForIdle()
        onNode(
                androidx.compose.ui.test.hasText(
                    "Security Alert: Conflicting Persona Chain Fork Detected",
                ),
            )
            .assertExists()
        onNode(androidx.compose.ui.test.hasText("Acknowledge")).performClick()
        onNode(androidx.compose.ui.test.hasText("Inspect & Revoke")).performClick()
        waitForIdle()

        assertTrue(events.contains(WorkbenchScreen.Event.AcknowledgePersonaAnomaly("fork-ui-1")))
        assertTrue(events.contains(WorkbenchScreen.Event.OpenDeviceManagement))
        assertEquals(
            io.github.ptitjes.lava.ui.contracts.DevicePairingScreen(
                initialMode = io.github.ptitjes.lava.ui.contracts.DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
            ),
            renderedOverlayScreen,
        )
    }

    test("SecondaryInspectorPresenter observes latest CommitAttribution from SyncCoordinator when open.") {
        val docId = DocId("doc-attr")
        val attribution = io.github.ptitjes.lava.core.sync.CommitAttribution(
            rootId = RootId("root-1"),
            key = io.github.ptitjes.lava.core.sync.RootSyncKey.Doc(docId, DocTypeId("markdown")),
            originReplicaId = ReplicaId("peer-agent"),
            authorPersonaId = "persona:agent-edit",
            authorDisplayName = "EditBot",
            signerDeviceDidKey = "did:key:z6MkAgentDevice1234567890",
            isSigned = true,
            actingForPersonaId = "persona:alice",
            actingForDisplayName = "Alice",
            delegationId = "del-1",
            timestampMillis = 1234L,
        )
        val syncCoordinator = mock<io.github.ptitjes.lava.core.sync.SyncCoordinator> {
            every { observeLatestCommitAttribution(docId) } returns MutableStateFlow(attribution)
        }
        val inspectorPresenter = SecondaryInspectorPresenter(
            searchQueryService = mockSearchQueryService(),
            collaboratorPresenceProducer =
                object : CollaboratorPresenceStateProducer {
                    @Composable
                    override fun produce(
                        docId: DocId,
                        rope: TextRope<*>?,
                        onRevealBlock: ((BlockId) -> Unit)?,
                        getCurrentSelection: (() -> EditorSelection)?,
                    ): CollaboratorPresenceStateProducer.State = CollaboratorPresenceStateProducer.State()
                },
            syncCoordinator = syncCoordinator,
        )

        val testPresenter = object : Presenter<SecondaryInspectorState> {
            @Composable
            override fun present(): SecondaryInspectorState =
                inspectorPresenter(
                    currentDocId = docId.value,
                    currentDocTitle = "Attributed Doc",
                    currentDocText = "Hello",
                    isInspectorVisible = true,
                )
        }

        testPresenter.test {
            var state = awaitItem()
            while (state.latestCommitAttribution == null) {
                state = awaitItem()
            }
            assertEquals(attribution, state.latestCommitAttribution)
            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("SecondaryInspectorPanel surfaces acting-for badge in ROSTER and latest signed commit attribution in METADATA.") {
        val agentItem = CollaboratorRosterItem(
            peerId = ReplicaId("peer-agent"),
            displayName = "EditBot",
            colorSlot = 1,
            personaId = "persona:agent-edit",
            actingForPersonaId = "persona:alice",
            actingForDisplayName = "Alice",
        )
        val attribution = io.github.ptitjes.lava.core.sync.CommitAttribution(
            rootId = RootId("root-1"),
            key = io.github.ptitjes.lava.core.sync.RootSyncKey.Doc(DocId("doc-1"), DocTypeId("markdown")),
            originReplicaId = ReplicaId("peer-agent"),
            authorPersonaId = "persona:agent-edit",
            authorDisplayName = "EditBot",
            signerDeviceDidKey = "did:key:z6MkAgentDevice1234567890",
            isSigned = true,
            actingForPersonaId = "persona:alice",
            actingForDisplayName = "Alice",
            delegationId = "del-1",
            timestampMillis = 1234L,
        )
        var tab by mutableStateOf(InspectorTab.ROSTER)

        setContent {
            LavaTheme {
                SecondaryInspectorPanel(
                    state = WorkbenchScreen.State(
                        activeRootId = "root-1",
                        activeDocId = "doc-1",
                        activeDocumentTitle = "Notes.md",
                        isInspectorVisible = true,
                        inspectorState = SecondaryInspectorState(
                            activeTab = tab,
                            collaborators = listOf(agentItem),
                            latestCommitAttribution = attribution,
                        ),
                    ),
                )
            }
        }

        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("EditBot")).assertExists()
        onNode(androidx.compose.ui.test.hasText("acting for Alice")).assertExists()

        tab = InspectorTab.METADATA
        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("LATEST COMMIT ATTRIBUTION")).assertExists()
        onNode(androidx.compose.ui.test.hasText("EditBot (persona:agent-edit)")).assertExists()
        onNode(androidx.compose.ui.test.hasText("acting for Alice")).assertExists()
        onNode(androidx.compose.ui.test.hasText("Verified · did:key:z6MkAgen...")).assertExists()
    }

    composeUiTest("OpenedDocumentsOverviewSheet renders open tabs and responds to selection, pinning, close, and global actions") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Document 1.md", isPinned = true)
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Document 2.md", isPreview = true)
        val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Document 3.md")

        var selectedTab: EditorTab? = null
        var closedTab: EditorTab? = null
        var toggledPinTab: EditorTab? = null
        var closedAllCalled = false
        var newDocumentCalled = false
        var dismissedCalled = false

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = listOf(tab2, tab1, tab3),
                    activeTabId = "tab-1",
                    onSelectTab = { selectedTab = it },
                    onCloseTab = { closedTab = it },
                    onTogglePinTab = { toggledPinTab = it },
                    onCloseAllTabs = { closedAllCalled = true },
                    onNewDocument = { newDocumentCalled = true },
                    onDismiss = { dismissedCalled = true },
                )
            }
        }

        waitForIdle()

        // Pinned tab should be displayed, and overview header should show total count
        onNode(androidx.compose.ui.test.hasText("Opened Documents (3)")).assertExists()
        onNode(androidx.compose.ui.test.hasText("Document 1.md")).assertExists()
        onNode(androidx.compose.ui.test.hasText("Document 2.md")).assertExists()
        onNode(androidx.compose.ui.test.hasText("Preview")).assertExists()
        onNode(androidx.compose.ui.test.hasText("Document 3.md")).assertExists()

        // Test New Document header icon button
        onNode(androidx.compose.ui.test.hasContentDescription("New Document")).performClick()
        assertTrue(newDocumentCalled)

        // Pin button is in place of the removed close button; Group button is removed
        onNode(androidx.compose.ui.test.hasText("Group")).assertDoesNotExist()
        onNode(androidx.compose.ui.test.hasContentDescription("Close Document 1.md")).assertDoesNotExist()
        onNode(androidx.compose.ui.test.hasContentDescription("Close Document 2.md")).assertDoesNotExist()

        // Test Pin/Unpin action buttons
        onNode(androidx.compose.ui.test.hasContentDescription("Unpin Document 1.md")).performClick()
        assertEquals("tab-1", toggledPinTab?.id)
        onNode(androidx.compose.ui.test.hasContentDescription("Pin Document 2.md")).performClick()
        assertEquals("tab-2", toggledPinTab?.id)

        // Test Close All header icon button
        onNode(androidx.compose.ui.test.hasContentDescription("Close All")).performClick()
        assertTrue(closedAllCalled)

        // Test New Group header icon button exists
        onNode(androidx.compose.ui.test.hasContentDescription("New Group")).assertExists()

        // Test row selection
        onNode(androidx.compose.ui.test.hasText("Document 2.md")).performClick()
        assertEquals("tab-2", selectedTab?.id)
    }

    composeUiTest("OpenedDocumentsOverviewSheet renders document content thumbnails and omits group close button") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Notes.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Specs.md")
        val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Loose.md")
        val group = DocumentTabGroup(id = "group-1", name = "Research", tabIds = listOf("tab-1", "tab-2"))
        val thumbnailCache = ThumbnailDocumentCache()

        setContent {
            LavaTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalThumbnailCache provides thumbnailCache,
                ) {
                    OpenedDocumentsOverviewSheet(
                        tabs = listOf(tab1, tab2, tab3),
                        activeTabId = "tab-3",
                        documentPreviews = mapOf(
                            "doc-1" to "# Overview\nFirst grouped note",
                            "doc-2" to "API contract details",
                            "doc-3" to "# Architecture\n- Event sourcing\n\nBody summary line",
                        ),
                        tabGroups = listOf(group),
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }
        }

        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("Research")).assertExists()
        onNode(androidx.compose.ui.test.hasContentDescription("Ungroup Research")).assertDoesNotExist()
        assertTrue(
            thumbnailCache.bitmapCache.count >= 3,
            "Expected cached thumbnail bitmaps for visible cards and mini-tiles, got ${thumbnailCache.bitmapCache.count}",
        )
        val doc1Texts = thumbnailCache.getEntry("doc-1")?.blocks?.map { it.block.plainText }.orEmpty()
        val doc3Texts = thumbnailCache.getEntry("doc-3")?.blocks?.map { it.block.plainText }.orEmpty()
        assertTrue("First grouped note" in doc1Texts, "Expected 'First grouped note' in doc-1, got $doc1Texts")
        assertTrue("Architecture" in doc3Texts, "Expected 'Architecture' in doc-3, got $doc3Texts")
        assertTrue("Event sourcing" in doc3Texts, "Expected 'Event sourcing' in doc-3, got $doc3Texts")
        assertTrue("Body summary line" in doc3Texts, "Expected 'Body summary line' in doc-3, got $doc3Texts")

        val groupCardBounds = onNode(androidx.compose.ui.test.hasText("Research")).getUnclippedBoundsInRoot()
        val docCardBounds = onNode(androidx.compose.ui.test.hasText("Loose.md")).getUnclippedBoundsInRoot()
        val groupCardHeight = groupCardBounds.bottom - groupCardBounds.top
        val docCardHeight = docCardBounds.bottom - docCardBounds.top
        assertEquals(
            docCardHeight,
            groupCardHeight,
            "Group card height ($groupCardHeight) must match document card height ($docCardHeight)",
        )

        val groupHeaderBounds = onNode(
            androidx.compose.ui.test.hasText("Research"),
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        val docHeaderBounds = onNode(
            androidx.compose.ui.test.hasText("Loose.md"),
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        val groupHeaderCenterY = (groupHeaderBounds.top + groupHeaderBounds.bottom) / 2f
        val docHeaderCenterY = (docHeaderBounds.top + docHeaderBounds.bottom) / 2f
        assertEquals(
            docHeaderCenterY.value,
            groupHeaderCenterY.value,
            0.5f,
            "Group header vertical center ($groupHeaderCenterY) must match document header ($docHeaderCenterY)",
        )
    }

    composeUiTest("OpenedDocumentsOverviewSheet removes documents and groups when swiped left or right") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Alpha.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Beta.md")
        val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Gamma.md")
        val closedIds = mutableListOf<String>()

        var tabs by mutableStateOf(listOf(tab1, tab2, tab3))
        var groups by mutableStateOf(listOf(DocumentTabGroup(id = "group-1", name = "Sprint", tabIds = listOf("tab-1"))))

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = tabs,
                    activeTabId = "tab-2",
                    tabGroups = groups,
                    onTabGroupsChange = { groups = it },
                    onSelectTab = {},
                    onCloseTab = { tab ->
                        closedIds.add(tab.id)
                        tabs = tabs.filterNot { it.id == tab.id }
                    },
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        // Swipe ungrouped doc left
        onNode(androidx.compose.ui.test.hasText("Beta.md")).performTouchInput { swipeLeft() }
        waitForIdle()
        assertTrue("tab-2" in closedIds, "Expected Beta.md (tab-2) to be closed on swipe left")

        // Swipe ungrouped doc right
        onNode(androidx.compose.ui.test.hasText("Gamma.md")).performTouchInput { swipeRight() }
        waitForIdle()
        assertTrue("tab-3" in closedIds, "Expected Gamma.md (tab-3) to be closed on swipe right")

        // Swipe group card left removes its tabs and drops the group
        onNode(androidx.compose.ui.test.hasText("Sprint")).performTouchInput { swipeLeft() }
        waitForIdle()
        assertTrue("tab-1" in closedIds, "Expected grouped doc Alpha.md (tab-1) to be closed on group swipe")
        assertTrue(groups.isEmpty(), "Expected Sprint group to be removed on group swipe")
    }

    composeUiTest("OpenedDocumentsOverviewSheet groups documents via long-press drag and name dialog") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "First.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Second.md")
        var groups by mutableStateOf<List<DocumentTabGroup>>(emptyList())

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = listOf(tab1, tab2),
                    activeTabId = "tab-1",
                    tabGroups = groups,
                    onTabGroupsChange = { groups = it },
                    onSelectTab = {},
                    onCloseTab = {},
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        dragCardOntoCard(sourceTitle = "First.md", targetTitle = "Second.md")
        onNode(hasText("Create Group")).assertExists()
        onNode(hasText("Group 1")).performTextClearance()
        onNode(hasText("Group name")).performTextInput("Reading List")
        onNode(hasText("Create")).performClick()
        waitForIdle()

        assertEquals(1, groups.size)
        assertEquals("Reading List", groups.first().name)
        assertEquals(setOf("tab-1", "tab-2"), groups.first().tabIds.toSet())
        onNode(hasText("Reading List")).assertExists()
    }

    testSuite("Group creation color picker") {
        composeUiTest("selects a preset color when creating a group by drag.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "First.md")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Second.md")
            var groups by mutableStateOf<List<DocumentTabGroup>>(emptyList())

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = listOf(tab1, tab2),
                        activeTabId = "tab-1",
                        tabGroups = groups,
                        onTabGroupsChange = { groups = it },
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            dragCardOntoCard(sourceTitle = "First.md", targetTitle = "Second.md")
            // Custom picker stays collapsed by default so the dialog fits compact mobile screens
            onNode(hasContentDescription("Color hue")).assertDoesNotExist()
            onNode(hasContentDescription("Teal")).performClick()
            onNode(hasText("Create")).performClick()
            waitForIdle()

            assertEquals(1, groups.size)
            assertEquals(GroupColorSelection.Preset(2), groups.first().color)
        }

        composeUiTest("expands, collapses, and accepts a custom hex color.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "First.md")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Second.md")
            var groups by mutableStateOf<List<DocumentTabGroup>>(emptyList())

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = listOf(tab1, tab2),
                        activeTabId = "tab-1",
                        tabGroups = groups,
                        onTabGroupsChange = { groups = it },
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            dragCardOntoCard(sourceTitle = "First.md", targetTitle = "Second.md")
            onNode(hasContentDescription("Color hue")).assertDoesNotExist()

            // Expand, collapse, then re-expand custom picker
            onNode(hasContentDescription("Custom color")).performClick()
            waitForIdle()
            onNode(hasContentDescription("Color hue")).assertExists()
            onNode(hasContentDescription("Color saturation and brightness")).assertExists()

            onNode(hasContentDescription("Custom color")).performClick()
            waitForIdle()
            onNode(hasContentDescription("Color hue")).assertDoesNotExist()

            onNode(hasContentDescription("Custom color")).performClick()
            waitForIdle()
            onNode(hasContentDescription("Hex color")).performTextClearance()
            onNode(hasContentDescription("Hex color")).performTextInput("#1A237E")
            waitForIdle()
            onNode(hasText("Create")).performClick()
            waitForIdle()

            assertEquals(1, groups.size)
            assertEquals(GroupColorSelection.Custom(0xFF1A237EL), groups.first().color)
        }

        composeUiTest("opens from the New Group header button and creates a group with the chosen color.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "First.md")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Second.md")
            var groups by mutableStateOf<List<DocumentTabGroup>>(emptyList())

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = listOf(tab1, tab2),
                        activeTabId = "tab-1",
                        tabGroups = groups,
                        onTabGroupsChange = { groups = it },
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            onNode(hasContentDescription("New Group")).performClick()
            waitForIdle()
            onNode(hasText("Create Group")).assertExists()
            onNode(hasText("Group 1")).performTextClearance()
            onNode(hasText("Group name")).performTextInput("Pinned")
            onNode(hasContentDescription("Indigo")).performClick()
            onNode(hasText("Create")).performClick()
            waitForIdle()

            assertEquals(1, groups.size)
            assertEquals("Pinned", groups.first().name)
            assertEquals(listOf("tab-1"), groups.first().tabIds)
            assertEquals(GroupColorSelection.Preset(1), groups.first().color)
        }

        composeUiTest("updates custom color via hue slider and SV plane with mobile touch targets.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "First.md")
            var groups by mutableStateOf<List<DocumentTabGroup>>(emptyList())

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = listOf(tab1),
                        activeTabId = "tab-1",
                        tabGroups = groups,
                        onTabGroupsChange = { groups = it },
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            onNode(hasContentDescription("New Group")).performClick()
            waitForIdle()

            val swatchBounds = onNode(hasContentDescription("Pink")).getUnclippedBoundsInRoot()
            assertTrue(
                (swatchBounds.bottom - swatchBounds.top) >= 44.dp,
                "Expected swatch touch target height >= 44.dp, got ${swatchBounds.bottom - swatchBounds.top}",
            )

            onNode(hasContentDescription("Custom color")).performClick()
            waitForIdle()

            val hueBounds = onNode(hasContentDescription("Color hue")).getUnclippedBoundsInRoot()
            assertTrue(
                (hueBounds.bottom - hueBounds.top) >= 44.dp,
                "Expected hue slider touch target height >= 44.dp, got ${hueBounds.bottom - hueBounds.top}",
            )

            onNode(hasContentDescription("Color hue")).performTouchInput {
                click(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.5f))
            }
            onNode(hasContentDescription("Color saturation and brightness")).performTouchInput {
                click(androidx.compose.ui.geometry.Offset(width * 0.8f, height * 0.25f))
            }
            waitForIdle()
            onNode(hasText("Create")).performClick()
            waitForIdle()

            assertEquals(1, groups.size)
            assertTrue(
                groups.first().color is GroupColorSelection.Custom,
                "Expected custom color after dragging hue and SV plane, got ${groups.first().color}",
            )
        }

        composeUiTest("stays scrollable and submittable on a compact phone viewport.") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "First.md")
            var groups by mutableStateOf<List<DocumentTabGroup>>(emptyList())

            setContent {
                LavaTheme {
                    Box(modifier = Modifier.size(width = 360.dp, height = 560.dp)) {
                        OpenedDocumentsOverviewSheet(
                            tabs = listOf(tab1),
                            activeTabId = "tab-1",
                            tabGroups = groups,
                            onTabGroupsChange = { groups = it },
                            onSelectTab = {},
                            onCloseTab = {},
                            onTogglePinTab = {},
                            onCloseAllTabs = {},
                            onNewDocument = {},
                            onDismiss = {},
                        )
                    }
                }
            }

            waitForIdle()
            onNode(hasContentDescription("New Group")).performClick()
            waitForIdle()
            onNode(hasContentDescription("Custom color")).performClick()
            waitForIdle()
            onNode(hasText("Create")).performScrollTo().performClick()
            waitForIdle()

            assertEquals(1, groups.size)
        }
    }

    composeUiTest("OpenedDocumentsOverviewSheet adds a dragged document card to an existing group") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Notes.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Loose.md")
        var groups by mutableStateOf(
            listOf(DocumentTabGroup(id = "group-1", name = "Research", tabIds = listOf("tab-1"))),
        )

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = listOf(tab1, tab2),
                    activeTabId = "tab-2",
                    tabGroups = groups,
                    onTabGroupsChange = { groups = it },
                    onSelectTab = {},
                    onCloseTab = {},
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        val looseBounds = onNode(androidx.compose.ui.test.hasText("Loose.md")).getUnclippedBoundsInRoot()
        val groupBounds = onNode(androidx.compose.ui.test.hasText("Research")).getUnclippedBoundsInRoot()
        val deltaX = with(density) { (((groupBounds.left + groupBounds.right) / 2f) - ((looseBounds.left + looseBounds.right) / 2f)).toPx() }
        val deltaY = with(density) { (((groupBounds.top + groupBounds.bottom) / 2f) - ((looseBounds.top + looseBounds.bottom) / 2f)).toPx() }

        onNode(androidx.compose.ui.test.hasText("Loose.md")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveTo(androidx.compose.ui.geometry.Offset(center.x + deltaX * 0.5f, center.y + deltaY * 0.5f))
            moveTo(androidx.compose.ui.geometry.Offset(center.x + deltaX, center.y + deltaY))
            up()
        }

        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("Create Group")).assertDoesNotExist()
        assertEquals(1, groups.size)
        assertEquals(listOf("tab-1", "tab-2"), groups.first().tabIds)
    }

    composeUiTest("OpenedDocumentsOverviewSheet shows 2dp insertion bar in matching margins and reorders cards") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Notes.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Alpha.md")
        val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Beta.md")
        var groups by mutableStateOf(
            listOf(DocumentTabGroup(id = "group-1", name = "Research", tabIds = listOf("tab-1"))),
        )
        var order by mutableStateOf<List<String>>(emptyList())

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = listOf(tab1, tab2, tab3),
                    activeTabId = "tab-2",
                    tabGroups = groups,
                    onTabGroupsChange = { groups = it },
                    itemOrder = order,
                    onItemOrderChange = { order = it },
                    onSelectTab = {},
                    onCloseTab = {},
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        // Bring the second row fully into view so drag start coordinates match unclipped bounds.
        onNode(androidx.compose.ui.test.hasText("Beta.md")).performScrollTo()
        waitForIdle()

        val researchBounds = onNode(androidx.compose.ui.test.hasText("Research")).getUnclippedBoundsInRoot()
        val alphaBounds = onNode(androidx.compose.ui.test.hasText("Alpha.md")).getUnclippedBoundsInRoot()
        val betaBounds = onNode(androidx.compose.ui.test.hasText("Beta.md")).getUnclippedBoundsInRoot()

        // Horizontal gap between thumbnails matches sheet horizontal padding (spacing.xl = 16.dp).
        val innerGap = alphaBounds.left - researchBounds.right
        assertEquals(16f, innerGap.value, 1f, "Expected 16dp gap between thumbnails, got $innerGap")

        // Drag Beta.md to left of Research and verify vertical 2dp insertion bar centered in left margin.
        val betaCenterX = (betaBounds.left + betaBounds.right) / 2f
        val betaCenterY = (betaBounds.top + betaBounds.bottom) / 2f
        val targetLeftX = researchBounds.left - 8.dp
        val targetY = researchBounds.bottom - 40.dp
        val leftDeltaX = with(density) { (targetLeftX - betaCenterX).toPx() }
        val leftDeltaY = with(density) { (targetY - betaCenterY).toPx() }

        onNode(androidx.compose.ui.test.hasText("Beta.md")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveTo(androidx.compose.ui.geometry.Offset(center.x + leftDeltaX, center.y + leftDeltaY))
        }
        waitForIdle()

        val leftBarBounds = onNode(androidx.compose.ui.test.hasContentDescription("Insertion bar")).getUnclippedBoundsInRoot()
        val leftBarWidth = leftBarBounds.right - leftBarBounds.left
        val leftBarCenterX = (leftBarBounds.left + leftBarBounds.right) / 2f
        assertEquals(2f, leftBarWidth.value, 0.5f, "Expected 2dp wide insertion bar, got $leftBarWidth")
        assertEquals(
            (researchBounds.left - 8.dp).value,
            leftBarCenterX.value,
            1f,
            "Expected insertion bar centered in left 16dp margin",
        )

        onNode(androidx.compose.ui.test.hasText("Beta.md")).performTouchInput { up() }
        waitForIdle()

        assertEquals(listOf("tab:tab-3", "group:group-1", "tab:tab-2"), order)

        // Now drag Alpha.md into the middle gap between Beta.md and Research.
        val betaAfter = onNode(androidx.compose.ui.test.hasText("Beta.md")).getUnclippedBoundsInRoot()
        val researchAfter = onNode(androidx.compose.ui.test.hasText("Research")).getUnclippedBoundsInRoot()
        val alphaAfter = onNode(androidx.compose.ui.test.hasText("Alpha.md")).getUnclippedBoundsInRoot()
        val middleGapX = (betaAfter.right + researchAfter.left) / 2f
        val middleY = betaAfter.bottom - 40.dp
        val midDeltaX = with(density) { (middleGapX - ((alphaAfter.left + alphaAfter.right) / 2f)).toPx() }
        val midDeltaY = with(density) { (middleY - ((alphaAfter.top + alphaAfter.bottom) / 2f)).toPx() }

        onNode(androidx.compose.ui.test.hasText("Alpha.md")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveTo(androidx.compose.ui.geometry.Offset(center.x + midDeltaX, center.y + midDeltaY))
        }
        waitForIdle()

        val midBarBounds = onNode(androidx.compose.ui.test.hasContentDescription("Insertion bar")).getUnclippedBoundsInRoot()
        val midBarCenterX = (midBarBounds.left + midBarBounds.right) / 2f
        assertEquals(
            middleGapX.value,
            midBarCenterX.value,
            1f,
            "Expected insertion bar centered in middle 16dp gap",
        )

        onNode(androidx.compose.ui.test.hasText("Alpha.md")).performTouchInput { up() }
        waitForIdle()

        assertEquals(listOf("tab:tab-3", "tab:tab-2", "group:group-1"), order)

        // Finally drag Beta.md (index 0, col 0) to the outer right margin of Alpha.md (index 1, col 1).
        onNode(androidx.compose.ui.test.hasText("Beta.md")).performScrollTo()
        waitForIdle()
        val betaFinal = onNode(androidx.compose.ui.test.hasText("Beta.md")).getUnclippedBoundsInRoot()
        val alphaFinal = onNode(androidx.compose.ui.test.hasText("Alpha.md")).getUnclippedBoundsInRoot()
        val rightMarginX = alphaFinal.right + 8.dp
        val rightY = (alphaFinal.top + alphaFinal.bottom) / 2f
        val rightDeltaX = with(density) { (rightMarginX - ((betaFinal.left + betaFinal.right) / 2f)).toPx() }
        val rightDeltaY = with(density) { (rightY - ((betaFinal.top + betaFinal.bottom) / 2f)).toPx() }

        onNode(androidx.compose.ui.test.hasText("Beta.md")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveTo(androidx.compose.ui.geometry.Offset(center.x + rightDeltaX, center.y + rightDeltaY))
        }
        waitForIdle()

        val rightBarBounds = onNode(androidx.compose.ui.test.hasContentDescription("Insertion bar")).getUnclippedBoundsInRoot()
        val rightBarCenterX = (rightBarBounds.left + rightBarBounds.right) / 2f
        assertEquals(
            rightMarginX.value,
            rightBarCenterX.value,
            1f,
            "Expected insertion bar centered in right 16dp margin",
        )

        onNode(androidx.compose.ui.test.hasText("Beta.md")).performTouchInput { up() }
        waitForIdle()

        assertEquals(listOf("tab:tab-2", "tab:tab-3", "group:group-1"), order)
    }

    composeUiTest("OpenedDocumentsOverviewSheet reorders documents inside an expanded group") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "One.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Two.md")
        val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Three.md")
        var groups by mutableStateOf(
            listOf(DocumentTabGroup(id = "group-1", name = "Sprint", tabIds = listOf("tab-1", "tab-2", "tab-3"))),
        )

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = listOf(tab1, tab2, tab3),
                    activeTabId = "tab-1",
                    tabGroups = groups,
                    onTabGroupsChange = { groups = it },
                    onSelectTab = {},
                    onCloseTab = {},
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("Sprint")).performClick()
        waitForIdle()

        val oneBounds = onNode(androidx.compose.ui.test.hasText("One.md")).getUnclippedBoundsInRoot()
        val threeBounds = onNode(androidx.compose.ui.test.hasText("Three.md")).getUnclippedBoundsInRoot()
        val targetX = oneBounds.left - 8.dp
        val targetY = (oneBounds.top + oneBounds.bottom) / 2f
        val deltaX = with(density) { (targetX - ((threeBounds.left + threeBounds.right) / 2f)).toPx() }
        val deltaY = with(density) { (targetY - ((threeBounds.top + threeBounds.bottom) / 2f)).toPx() }

        onNode(androidx.compose.ui.test.hasText("Three.md")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveTo(androidx.compose.ui.geometry.Offset(center.x + deltaX, center.y + deltaY))
        }
        waitForIdle()
        onNode(androidx.compose.ui.test.hasContentDescription("Insertion bar")).assertExists()

        onNode(androidx.compose.ui.test.hasText("Three.md")).performTouchInput { up() }
        waitForIdle()

        assertEquals(listOf("tab-3", "tab-1", "tab-2"), groups.single().tabIds)
    }

    composeUiTest("OpenedDocumentsOverviewSheet locks bottom sheet while dragging a document card") {
        val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "One.md")
        val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Two.md")
        val tab3 = EditorTab(id = "tab-3", rootId = RootId("root-1"), docId = DocId("doc-3"), title = "Three.md")
        var dismissed = false

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = listOf(tab1, tab2, tab3),
                    activeTabId = "tab-1",
                    onSelectTab = {},
                    onCloseTab = {},
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onDismiss = { dismissed = true },
                )
            }
        }

        waitForIdle()
        val initialHeaderBounds = onNode(androidx.compose.ui.test.hasText("Opened Documents (3)")).getUnclippedBoundsInRoot()

        // Start a long-press drag on One.md and move it around (including far downward).
        onNode(androidx.compose.ui.test.hasText("One.md")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 300f))
        }
        waitForIdle()

        // While dragging a card with pointer 0, attempting to drag the sheet header down with
        // pointer 1 must neither move nor dismiss it.
        onNode(androidx.compose.ui.test.hasText("Opened Documents (3)")).performTouchInput {
            down(pointerId = 1, position = center)
            moveTo(pointerId = 1, position = androidx.compose.ui.geometry.Offset(center.x, center.y + 150f))
            moveTo(pointerId = 1, position = androidx.compose.ui.geometry.Offset(center.x, center.y + 300f))
            moveTo(pointerId = 1, position = androidx.compose.ui.geometry.Offset(center.x, center.y + 400f))
            up(pointerId = 1)
        }
        waitForIdle()

        val duringDragHeaderBounds = onNode(androidx.compose.ui.test.hasText("Opened Documents (3)")).getUnclippedBoundsInRoot()
        assertEquals(
            initialHeaderBounds.top.value,
            duringDragHeaderBounds.top.value,
            0.5f,
            "Bottom sheet must not move while dragging a document card",
        )
        assertTrue(!dismissed, "Bottom sheet must not dismiss while dragging a document card")

        // Release the dragged card; sheet gestures should be unlocked again.
        onNode(androidx.compose.ui.test.hasText("One.md")).performTouchInput { up() }
        waitForIdle()

        onNode(androidx.compose.ui.test.hasText("Opened Documents (3)")).performTouchInput {
            swipeDown(startY = center.y, endY = center.y + 500f)
        }
        waitForIdle()

        assertTrue(dismissed, "Bottom sheet should dismiss via swipe down after card drag ends")
    }

    test("WorkbenchPresenter populates tabContentPreviews for open documents") {
        val coordinator = InMemoryWorkbenchWindowCoordinator()
        coordinator.openTab(RootId("root-1"), DocId("doc-1"), "Document 1.md")
        coordinator.openTab(RootId("root-1"), DocId("doc-2"), "Document 2.md")

        val presenter = WorkbenchPresenter(
            treeStore = mockTreeStore(initialRoots = listOf(RootItemState(RootId("root-1"), "Personal"))),
            documentStore = mockDocumentStore(
                documentTexts = mapOf(
                    DocId("doc-1") to "# Doc One\nHello world",
                    DocId("doc-2") to "# Doc Two\nSecond preview",
                ),
            ),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            coordinator = coordinator,
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
        )

        presenter.test {
            var state = awaitItem()
            while (state.tabContentPreviews.size < 2) {
                state = awaitItem()
            }
            assertEquals("# Doc One\nHello world", state.tabContentPreviews["doc-1"])
            assertEquals("# Doc Two\nSecond preview", state.tabContentPreviews["doc-2"])
            cancelAndIgnoreRemainingEvents()
        }
    }

    test("WorkbenchPresenter uses serialized markdown for selected and hot open documents") {
        val doc1 = DocId("doc-1")
        val doc2 = DocId("doc-2")
        val root1 = RootId("root-1")
        val hotDoc1 = io.github.ptitjes.lava.core.text.MdRichText(replicaId = "peer-a").apply {
            io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.parse("peer-a", "# Doc One\n- Item one").also {
                piece(it.currentState)
            }
        }
        val hotDoc2 = io.github.ptitjes.lava.core.text.MdRichText(replicaId = "peer-a").apply {
            io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.parse("peer-a", "# Doc Two\n- Item two").also {
                piece(it.currentState)
            }
        }
        val doc1Serialized = MutableStateFlow("# Doc One\n- Item one")
        val doc1State = MutableStateFlow(
            io.github.ptitjes.lava.core.document.DocumentState(
                docId = doc1,
                rootId = root1,
                title = "Document 1.md",
                text = "Doc One\nItem one",
                lamportClock = 1L,
                isLoaded = true,
            ),
        )
        val documentStore = mock<DocumentStore> {
            every { observeDocument(doc1, any()) } returns doc1State
            every { observeDocument(doc2, any()) } returns emptyFlow()
            every { peekDocument(doc1) } returns hotDoc1
            every { peekDocument(doc2) } returns hotDoc2
            everySuspend { readDocumentText(doc1) } calls { doc1Serialized.value }
            everySuspend { readDocumentText(doc2) } returns "# Doc Two\n- Item two"
        }
        val coordinator = InMemoryWorkbenchWindowCoordinator()
        coordinator.openTab(root1, doc1, "Document 1.md")
        coordinator.openTab(root1, doc2, "Document 2.md")

        val presenter = WorkbenchPresenter(
            treeStore = mockTreeStore(initialRoots = listOf(RootItemState(root1, "Personal"))),
            documentStore = documentStore,
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            coordinator = coordinator,
            screen = WorkbenchScreen(initialRootId = root1.value, initialDocId = doc1.value),
        )

        presenter.test {
            var state = awaitItem()
            while (state.tabContentPreviews.size < 2) {
                state = awaitItem()
            }
            assertEquals("# Doc One\n- Item one", state.tabContentPreviews["doc-1"])
            assertEquals("# Doc Two\n- Item two", state.tabContentPreviews["doc-2"])

            // Editing the selected document refreshes its preview with serialized markdown
            doc1Serialized.value = "# Doc One\n- Updated item"
            doc1State.value = doc1State.value.copy(
                text = "Doc One\nUpdated item",
                lamportClock = 2L,
            )
            while (state.tabContentPreviews["doc-1"] != "# Doc One\n- Updated item") {
                state = awaitItem()
            }
            assertEquals("# Doc One\n- Updated item", state.tabContentPreviews["doc-1"])

            // Switching to another open tab preserves the edited document's preview
            state.eventSink(WorkbenchScreen.Event.SelectDocument(root1.value, doc2.value))
            while (state.activeDocId != doc2.value) {
                state = awaitItem()
            }
            assertEquals("# Doc One\n- Updated item", state.tabContentPreviews["doc-1"])
            assertEquals("# Doc Two\n- Item two", state.tabContentPreviews["doc-2"])

            // Editing doc-1 back to blank and switching immediately still flushes the change
            state.eventSink(WorkbenchScreen.Event.SelectDocument(root1.value, doc1.value))
            while (state.activeDocId != doc1.value) {
                state = awaitItem()
            }
            doc1Serialized.value = ""
            doc1State.value = doc1State.value.copy(
                text = "",
                lamportClock = 3L,
            )
            state.eventSink(WorkbenchScreen.Event.SelectDocument(root1.value, doc2.value))
            while (state.activeDocId != doc2.value || "doc-1" in state.tabContentPreviews) {
                state = awaitItem()
            }
            assertNull(state.tabContentPreviews["doc-1"])
            cancelAndIgnoreRemainingEvents()
        }
    }

    test("WorkbenchPresenter preserves full preview content beyond 600 characters") {
        val longDoc = (1..40).joinToString("\n\n") { i ->
            "Paragraph $i with <mark data-color=\"pink\">important detail number $i</mark> for thumbnail."
        }
        assertTrue(longDoc.length > 600, "Fixture must exceed the old 600-character preview cap")
        val coordinator = InMemoryWorkbenchWindowCoordinator()
        coordinator.openTab(RootId("root-1"), DocId("doc-long"), "Long.md")

        val presenter = WorkbenchPresenter(
            treeStore = mockTreeStore(initialRoots = listOf(RootItemState(RootId("root-1"), "Personal"))),
            documentStore = mockDocumentStore(
                documentTexts = mapOf(DocId("doc-long") to longDoc),
            ),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            coordinator = coordinator,
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-long"),
        )

        presenter.test {
            var state = awaitItem()
            while ("doc-long" !in state.tabContentPreviews) {
                state = awaitItem()
            }
            assertEquals(longDoc, state.tabContentPreviews["doc-long"])
            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("OpenedDocumentsOverviewSheet thumbnails render all content, color highlights, and wrapped text") {
        val tab1 = EditorTab(
            id = "tab-1",
            rootId = RootId("root-1"),
            docId = DocId("doc-1"),
            title = "Highlights.md",
            docTypeId = io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN,
        )
        val tab2 = EditorTab(
            id = "tab-2",
            rootId = RootId("root-1"),
            docId = DocId("doc-2"),
            title = "GroupedLong.md",
            docTypeId = io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN,
        )
        val group = DocumentTabGroup(id = "group-1", name = "Notes", tabIds = listOf("tab-2"))

        val longWrappedParagraph =
            "This is a deliberately long paragraph that should wrap across multiple lines inside the square thumbnail card instead of being truncated with an ellipsis."
        val highlightedLine =
            "Highlights: <mark data-color=\"yellow\">Urgent</mark> and <mark data-color=\"green\">Done</mark> and <mark data-color=\"blue\">Info</mark>"
        val trailingLines = (1..20).joinToString("\n\n") { "Section line $it" }
        val doc1Content = "# Full Note\n\n$longWrappedParagraph\n\n$highlightedLine\n\n$trailingLines"
        val doc2Content = (1..12).joinToString("\n\n") { "Mini tile line $it" }
        val thumbnailCache = ThumbnailDocumentCache()
        lateinit var themeColors: io.github.ptitjes.lava.ui.theme.LavaColors
        lateinit var themeTypography: io.github.ptitjes.lava.ui.theme.LavaTypography
        lateinit var textMeasurer: androidx.compose.ui.text.TextMeasurer
        lateinit var density: androidx.compose.ui.unit.Density
        lateinit var layoutDirection: androidx.compose.ui.unit.LayoutDirection

        setContent {
            LavaTheme {
                themeColors = LavaTheme.colors
                themeTypography = LavaTheme.typography
                textMeasurer =
                    androidx.compose.ui.text.rememberTextMeasurer(
                        cacheSize = DEFAULT_THUMBNAIL_TEXT_MEASURER_CACHE_SIZE,
                    )
                density = androidx.compose.ui.platform.LocalDensity.current
                layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalThumbnailCache provides thumbnailCache,
                    LocalThumbnailTextMeasurer provides textMeasurer,
                ) {
                    OpenedDocumentsOverviewSheet(
                        tabs = listOf(tab1, tab2),
                        activeTabId = "tab-1",
                        documentPreviews = mapOf(
                            "doc-1" to doc1Content,
                            "doc-2" to doc2Content,
                        ),
                        tabGroups = listOf(group),
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }
        }

        waitForIdle()

        assertTrue(
            thumbnailCache.bitmapCache.count >= 2,
            "Expected cached thumbnail bitmaps for both cards, got ${thumbnailCache.bitmapCache.count}",
        )

        // Raw <mark> tags must be parsed out rather than displayed verbatim
        onNode(androidx.compose.ui.test.hasText("<mark", substring = true)).assertDoesNotExist()
        val doc1Entry = assertNotNull(thumbnailCache.getEntry("doc-1"))
        val doc2Entry = assertNotNull(thumbnailCache.getEntry("doc-2"))
        assertTrue(doc1Entry.blocks.none { "<mark" in it.block.plainText })

        // All lines inside the bounded thumbnail prefix are preserved (beyond prior 16/8-line caps)
        assertTrue(doc1Entry.blocks.any { it.block.plainText == "Section line 20" })
        assertTrue(doc2Entry.blocks.any { it.block.plainText == "Mini tile line 12" })

        val regularCardSize = assertNotNull(thumbnailCache.bitmapCache.getLastCardSize(compact = false))
        assertNotNull(thumbnailCache.bitmapCache.getLastCardSize(compact = true))
        val rendered =
            renderThumbnailBitmap(
                blocks = doc1Entry.blocks,
                palette = thumbnailCache.getStylePalette(themeColors, themeTypography, compact = false),
                textMeasurer = textMeasurer,
                widthPx = regularCardSize.widthPx,
                heightPx = regularCardSize.heightPx,
                density = density,
                layoutDirection = layoutDirection,
                collectLayouts = true,
            )

        // Color highlights are applied as AnnotatedString SpanStyle backgrounds
        val highlightResult =
            rendered.textLayouts.firstOrNull { it.layoutInput.text.text.startsWith("Highlights:") }
        assertNotNull(highlightResult, "Expected TextLayoutResult for highlighted line")
        val renderedText = highlightResult.layoutInput.text
        assertEquals("Highlights: Urgent and Done and Info", renderedText.text)
        val spanBackgrounds = renderedText.spanStyles.map { span ->
            renderedText.text.substring(span.start, span.end) to span.item.background
        }
        assertTrue(
            ("Urgent" to themeColors.highlightYellow) in spanBackgrounds,
            "Expected yellow highlight on 'Urgent', got $spanBackgrounds",
        )
        assertTrue(
            ("Done" to themeColors.highlightGreen) in spanBackgrounds,
            "Expected green highlight on 'Done', got $spanBackgrounds",
        )
        assertTrue(
            ("Info" to themeColors.highlightBlue) in spanBackgrounds,
            "Expected blue highlight on 'Info', got $spanBackgrounds",
        )

        // Long paragraph wraps onto multiple lines instead of single-line ellipsis
        val wrapResult =
            rendered.textLayouts.firstOrNull { it.layoutInput.text.text == longWrappedParagraph }
        assertNotNull(wrapResult, "Expected TextLayoutResult for wrapped paragraph")
        assertTrue(
            wrapResult.lineCount > 1,
            "Expected long thumbnail paragraph to wrap across multiple lines, got ${wrapResult.lineCount}",
        )
        assertFalse(
            wrapResult.isLineEllipsized(0),
            "Expected thumbnail paragraph not to be ellipsized",
        )
    }

    composeUiTest("OpenedDocumentsOverviewSheet reuses cached thumbnail bitmaps across consecutive open and close cycles") {
        val tab1 = EditorTab(
            id = "tab-1",
            rootId = RootId("root-1"),
            docId = DocId("doc-1"),
            title = "First.md",
            docTypeId = io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN,
        )
        val tab2 = EditorTab(
            id = "tab-2",
            rootId = RootId("root-1"),
            docId = DocId("doc-2"),
            title = "Second.md",
            docTypeId = io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN,
        )
        val previews = mapOf(
            "doc-1" to "# First\n\nParagraph with **bold** text",
            "doc-2" to "# Second\n\n- Bullet item",
        )
        val thumbnailCache = ThumbnailDocumentCache()
        var isOpen by mutableStateOf(true)
        lateinit var textMeasurer: androidx.compose.ui.text.TextMeasurer
        lateinit var density: androidx.compose.ui.unit.Density
        lateinit var layoutDirection: androidx.compose.ui.unit.LayoutDirection

        setContent {
            LavaTheme {
                textMeasurer =
                    androidx.compose.ui.text.rememberTextMeasurer(
                        cacheSize = DEFAULT_THUMBNAIL_TEXT_MEASURER_CACHE_SIZE,
                    )
                density = androidx.compose.ui.platform.LocalDensity.current
                layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
                if (isOpen) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalThumbnailCache provides thumbnailCache,
                        LocalThumbnailTextMeasurer provides textMeasurer,
                    ) {
                        OpenedDocumentsOverviewSheet(
                            tabs = listOf(tab1, tab2),
                            activeTabId = "tab-1",
                            documentPreviews = previews,
                            onSelectTab = {},
                            onCloseTab = {},
                            onTogglePinTab = {},
                            onCloseAllTabs = {},
                            onNewDocument = {},
                            onDismiss = { isOpen = false },
                        )
                    }
                }
            }
        }

        waitForIdle()
        val cardSize = assertNotNull(thumbnailCache.bitmapCache.getLastCardSize(compact = false))
        val doc1PreparedFirst = assertNotNull(thumbnailCache.getEntry("doc-1"))
        val doc2PreparedFirst = assertNotNull(thumbnailCache.getEntry("doc-2"))
        val key1 =
            ThumbnailBitmapKey(
                docId = "doc-1",
                spec =
                    ThumbnailBitmapSpec(
                        prepared = doc1PreparedFirst,
                        widthPx = cardSize.widthPx,
                        heightPx = cardSize.heightPx,
                        density = density.density,
                        fontScale = density.fontScale,
                        layoutDirection = layoutDirection,
                        compact = false,
                    ),
            )
        val key2 =
            ThumbnailBitmapKey(
                docId = "doc-2",
                spec =
                    ThumbnailBitmapSpec(
                        prepared = doc2PreparedFirst,
                        widthPx = cardSize.widthPx,
                        heightPx = cardSize.heightPx,
                        density = density.density,
                        fontScale = density.fontScale,
                        layoutDirection = layoutDirection,
                        compact = false,
                    ),
            )
        val bmp1First = assertNotNull(thumbnailCache.bitmapCache.get(key1))
        val bmp2First = assertNotNull(thumbnailCache.bitmapCache.get(key2))
        val countAfterFirstOpen = thumbnailCache.bitmapCache.count

        isOpen = false
        waitForIdle()
        isOpen = true
        waitForIdle()

        assertEquals(countAfterFirstOpen, thumbnailCache.bitmapCache.count)
        kotlin.test.assertSame(doc1PreparedFirst, thumbnailCache.getEntry("doc-1"))
        kotlin.test.assertSame(doc2PreparedFirst, thumbnailCache.getEntry("doc-2"))
        kotlin.test.assertSame(bmp1First, thumbnailCache.bitmapCache.get(key1))
        kotlin.test.assertSame(bmp2First, thumbnailCache.bitmapCache.get(key2))
    }

    composeUiTest("OpenedDocumentsOverviewSheet shows activeDocumentTitle fallback instead of raw docId and opens New Document picker sheet") {
        val fakeAdapter = object : io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter {
            override val docTypeId: String = "lava.doc.markdown"
            override val displayName: String = "Markdown document"
            override val defaultUntitledName: String = "Untitled"
            override val menuItemTestTag: String = "menu_item_new_markdown"
            override fun createStageController(
                docId: String,
                document: io.github.ptitjes.lava.core.text.Document<*, *, *>?,
                fallbackText: String,
            ): io.github.ptitjes.lava.ui.contracts.StageEditorController =
                error("Not used in test")
            @androidx.compose.runtime.Composable
            override fun observeTocSnapshot(
                stageController: io.github.ptitjes.lava.ui.contracts.StageEditorController,
            ): io.github.ptitjes.lava.ui.contracts.TocSnapshot =
                io.github.ptitjes.lava.ui.contracts.TocSnapshot()
            @androidx.compose.runtime.Composable
            override fun RenderStage(
                stageController: io.github.ptitjes.lava.ui.contracts.StageEditorController,
                listState: androidx.compose.foundation.lazy.LazyListState,
                layoutRegistry: io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry,
                viewportOverlayContent: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
                trailingToolbarActions: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
                modifier: androidx.compose.ui.Modifier,
            ) {}
            @androidx.compose.runtime.Composable
            override fun RenderIcon(
                tint: androidx.compose.ui.graphics.Color,
                modifier: androidx.compose.ui.Modifier,
            ) {}
        }

        var createdTitle: String? = null
        var createdDocTypeId: String? = null

        setContent {
            LavaTheme {
                OpenedDocumentsOverviewSheet(
                    tabs = emptyList(),
                    activeTabId = null,
                    activeRootId = "root-1",
                    activeDocId = "doc-raw-id",
                    activeDocumentTitle = "My Readable Note.md",
                    stageAdapters = listOf(fakeAdapter),
                    onSelectTab = {},
                    onCloseTab = {},
                    onTogglePinTab = {},
                    onCloseAllTabs = {},
                    onNewDocument = {},
                    onCreateDocument = { title, docTypeId ->
                        createdTitle = title
                        createdDocTypeId = docTypeId
                    },
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("My Readable Note.md")).assertExists()
        onNode(androidx.compose.ui.test.hasText("doc-raw-id")).assertDoesNotExist()

        onNode(androidx.compose.ui.test.hasContentDescription("New Document")).performClick()
        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("Markdown document")).performClick()
        assertEquals("Untitled", createdTitle)
        assertEquals("lava.doc.markdown", createdDocTypeId)
    }

    test("WorkbenchPresenter manages open tabs and dispatches CloseOtherTabs, CloseAllTabs, and CreateNewDocument") {
        val coordinator = InMemoryWorkbenchWindowCoordinator()
        coordinator.openTab(RootId("root-1"), DocId("doc-1"), "Document 1.md")
        coordinator.openTab(RootId("root-1"), DocId("doc-2"), "Document 2.md")
        coordinator.openTab(RootId("root-1"), DocId("doc-3"), "Document 3.md")

        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "Personal")),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            coordinator = coordinator,
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
        )

        presenter.test {
            var state = awaitItem()
            while (state.openTabs.size < 3) {
                state = awaitItem()
            }
            assertEquals(3, state.openDocumentCount)
            assertEquals(3, state.openTabs.size)

            val tab2 = state.openTabs.first { it.docId.value == "doc-2" }

            // Close other tabs
            state.eventSink(WorkbenchScreen.Event.CloseOtherTabs(tab2.id))
            while (state.openTabs.size != 1) {
                state = awaitItem()
            }
            assertEquals(1, state.openTabs.size)
            assertEquals("doc-2", state.openTabs.first().docId.value)

            // Close all tabs
            state.eventSink(WorkbenchScreen.Event.CloseAllTabs)
            while (state.openTabs.isNotEmpty()) {
                state = awaitItem()
            }
            assertEquals(0, state.openTabs.size)

            // Create new document
            state.eventSink(WorkbenchScreen.Event.CreateNewDocument)
            while (state.openTabs.isEmpty()) {
                state = awaitItem()
            }
            assertEquals(1, state.openTabs.size)
            assertTrue(state.openTabs.first().docId.value.startsWith("doc-"))

            cancelAndIgnoreRemainingEvents()
        }
    }

    test("WorkbenchPresenter resolves tab titles, supports pinning fallback tabs, and closes detached windows on CloseAllTabs") {
        val coordinator = InMemoryWorkbenchWindowCoordinator()
        val treeStore = mockTreeStore(
            initialRoots = listOf(RootItemState(RootId("root-1"), "Personal")),
            initialTrees = mapOf(
                RootId("root-1") to listOf(
                    TreeNodeItemState.DocRef(
                        nodeId = "node-doc-1",
                        rootId = RootId("root-1"),
                        parentId = null,
                        sortOrder = 0.0,
                        docId = DocId("doc-1"),
                        name = "Architecture Notes.md",
                        docTypeId = DocTypeId("markdown"),
                    ),
                    TreeNodeItemState.DocRef(
                        nodeId = "node-doc-2",
                        rootId = RootId("root-1"),
                        parentId = null,
                        sortOrder = 1.0,
                        docId = DocId("doc-2"),
                        name = "Meeting Summary.md",
                        docTypeId = DocTypeId("markdown"),
                    ),
                ),
            ),
        )

        val presenter = WorkbenchPresenter(
            treeStore = treeStore,
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            coordinator = coordinator,
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
        )

        presenter.test {
            var state = awaitItem()

            // Pinning when openTabs is empty should open the active doc as a pinned tab with resolved title
            state.eventSink(WorkbenchScreen.Event.PinTab("tab-active"))
            while (state.openTabs.isEmpty()) {
                state = awaitItem()
            }
            assertEquals("Architecture Notes.md", state.openTabs.first().title)
            assertTrue(state.openTabs.first().isPinned)

            // Selecting another document opens it with resolved name instead of docId
            state.eventSink(WorkbenchScreen.Event.SelectDocument(rootId = "root-1", docId = "doc-2"))
            while (state.openTabs.size < 2) {
                state = awaitItem()
            }
            val doc2Tab = state.openTabs.first { it.docId.value == "doc-2" }
            assertEquals("Meeting Summary.md", doc2Tab.title)

            // Tear off doc-2 into a detached window, then CloseAllTabs must close EVERYTHING
            coordinator.tearOffTab(doc2Tab.id)
            while (coordinator.geometry.value.detachedWindows.isEmpty()) {
                state = awaitItem()
            }
            state.eventSink(WorkbenchScreen.Event.CloseAllTabs)
            while (state.openTabs.isNotEmpty() || state.activeDocId != null) {
                state = awaitItem()
            }
            assertEquals(0, state.openTabs.size)
            assertEquals(0, coordinator.geometry.value.detachedWindows.size)
            assertEquals(0, state.openDocumentCount)

            // CreateDocument creates with requested title and docTypeId
            state.eventSink(
                WorkbenchScreen.Event.CreateDocument(
                    title = "Untitled.mdld",
                    docTypeId = "lava.doc.markdown-ld",
                ),
            )
            while (state.openTabs.isEmpty()) {
                state = awaitItem()
            }
            assertEquals("Untitled.mdld", state.openTabs.first().title)

            cancelAndIgnoreRemainingEvents()
        }
    }

    test("WorkbenchPresenter exposes live collaborators while inspector is closed.") {
        val presenter = WorkbenchPresenter(
            treeStore = mockTreeStore(
                initialRoots = listOf(RootItemState(RootId("root-1"), "Workspace")),
                initialTrees = mapOf(
                    RootId("root-1") to listOf(
                        TreeNodeItemState.DocRef(
                            nodeId = "node-doc-1",
                            rootId = RootId("root-1"),
                            parentId = null,
                            sortOrder = 0.0,
                            docId = DocId("doc-1"),
                            name = "Shared Doc",
                            docTypeId = DocTypeId("markdown"),
                        )
                    )
                ),
            ),
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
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
                                    peerId = ReplicaId("peer-alice"),
                                    displayName = "Alice",
                                    colorSlot = 0,
                                )
                            )
                        )
                },
        )

        presenter.test {
            var state = awaitItem()
            while (state.collaborators.isEmpty()) {
                state = awaitItem()
            }
            assertFalse(state.isInspectorVisible)
            assertEquals(1, state.collaborators.size)
            assertEquals("Alice", state.collaborators.first().displayName)
            assertEquals(1, state.collaboratorCount)

            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("CompactTopOverlayIslands renders floating collaborator avatars nearly matching island diameter.") {
        var presenceOpened = false
        val collaborators =
            listOf(
                CollaboratorRosterItem(
                    peerId = ReplicaId("peer-alice"),
                    displayName = "Alice",
                    colorSlot = 0,
                ),
                CollaboratorRosterItem(
                    peerId = ReplicaId("peer-bob"),
                    displayName = "Bob",
                    colorSlot = 1,
                ),
            )
        setContent {
            LavaTheme {
                CompactTopOverlayIslands(
                    state =
                        WorkbenchScreen.State(
                            collaborators = collaborators,
                            localUsername = "Owner",
                        ),
                    onToggleDrawer = {},
                    onOpenPresenceSheet = { presenceOpened = true },
                )
            }
        }

        val menuBounds = onNode(hasContentDescription("Document menu")).getUnclippedBoundsInRoot()
        val stackNode = onNode(hasContentDescription("Active collaborators (2)"))
        val stackBounds = stackNode.getUnclippedBoundsInRoot()
        val menuDiameter = menuBounds.right - menuBounds.left
        // Two 36.dp avatars overlapping by 12.dp -> 60.dp width (no enclosing pill padding).
        val expectedStackWidth = 60.dp
        val tolerance = 1.dp

        assertTrue(
            kotlin.math.abs((stackBounds.right - stackBounds.left - expectedStackWidth).value) <= tolerance.value,
            "Expected floating avatar stack width ~$expectedStackWidth, got ${stackBounds.right - stackBounds.left}",
        )
        assertTrue(
            kotlin.math.abs((menuDiameter - 40.dp).value) <= tolerance.value,
            "Expected three-dots island diameter ~40.dp, got $menuDiameter",
        )

        stackNode.performClick()
        assertTrue(presenceOpened)
    }

    test("visibleTopIslandCollaborators includes another device of the same local user and excludes disconnected peers.") {
        val otherDeviceSameUser =
            CollaboratorRosterItem(
                peerId = ReplicaId("peer-phone"),
                displayName = "Didier",
                colorSlot = 0,
                lifecycleState = PresenceLifecycleState.Active,
            )
        val disconnectedPeer =
            CollaboratorRosterItem(
                peerId = ReplicaId("peer-offline"),
                displayName = "Alice",
                colorSlot = 1,
                lifecycleState = PresenceLifecycleState.Disconnected,
            )
        val visible =
            visibleTopIslandCollaborators(
                collaborators = listOf(otherDeviceSameUser, disconnectedPeer),
                localUsername = "Didier",
            )
        assertEquals(listOf(otherDeviceSameUser), visible)
    }

    test("WorkbenchPresenter forwards presence density and incognito events while inspector is closed.") {
        val densityFlow = MutableStateFlow(PresenceDensity.FullAwareness)
        val incognitoFlow = MutableStateFlow(false)
        val presenter = WorkbenchPresenter(
            treeStore = mockTreeStore(
                initialRoots = listOf(RootItemState(RootId("root-1"), "Workspace")),
                initialTrees = mapOf(
                    RootId("root-1") to listOf(
                        TreeNodeItemState.DocRef(
                            nodeId = "node-doc-1",
                            rootId = RootId("root-1"),
                            parentId = null,
                            sortOrder = 0.0,
                            docId = DocId("doc-1"),
                            name = "Shared Doc",
                            docTypeId = DocTypeId("markdown"),
                        )
                    )
                ),
            ),
            documentStore = mockDocumentStore(),
            searchQueryService = mockSearchQueryService(),
            networkDiagnosticsService = mockNetworkDiagnosticsService(),
            screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
            collaboratorPresenceProducer =
                object : CollaboratorPresenceStateProducer {
                    @Composable
                    override fun produce(
                        docId: DocId,
                        rope: TextRope<*>?,
                        onRevealBlock: ((BlockId) -> Unit)?,
                        getCurrentSelection: (() -> EditorSelection)?,
                    ): CollaboratorPresenceStateProducer.State {
                        val density by densityFlow.collectAsRetainedState()
                        val incognito by incognitoFlow.collectAsRetainedState()
                        return CollaboratorPresenceStateProducer.State(
                            presenceDensity = density,
                            isIncognito = incognito,
                            onSetPresenceDensity = { densityFlow.value = it },
                            onToggleIncognito = { incognitoFlow.value = it },
                        )
                    }
                },
        )

        presenter.test {
            var state = awaitItem()
            assertEquals(PresenceDensity.FullAwareness, state.presenceDensity)
            assertFalse(state.isIncognito)

            state.eventSink(WorkbenchScreen.Event.SetPresenceDensity(PresenceDensity.SubtleGutter))
            while (state.presenceDensity != PresenceDensity.SubtleGutter) {
                state = awaitItem()
            }
            assertEquals(PresenceDensity.SubtleGutter, densityFlow.value)

            state.eventSink(WorkbenchScreen.Event.SetPresenceDensity(PresenceDensity.DistractionFree))
            while (state.presenceDensity != PresenceDensity.DistractionFree) {
                state = awaitItem()
            }
            assertEquals(PresenceDensity.DistractionFree, densityFlow.value)

            state.eventSink(WorkbenchScreen.Event.ToggleIncognito(true))
            while (!state.isIncognito) {
                state = awaitItem()
            }
            assertTrue(incognitoFlow.value)

            state.eventSink(WorkbenchScreen.Event.ToggleIncognito(false))
            while (state.isIncognito) {
                state = awaitItem()
            }
            assertFalse(incognitoFlow.value)

            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("CollaboratorPresenceSheet renders segmented remote presence control and invokes callbacks.") {
        val densitySelections = mutableListOf<PresenceDensity>()
        val broadcastToggles = mutableListOf<Boolean>()
        var currentDensity by mutableStateOf(PresenceDensity.FullAwareness)
        var broadcastEnabled by mutableStateOf(true)

        setContent {
            LavaTheme {
                CollaboratorPresenceSheet(
                    collaborators = emptyList(),
                    isLocalPresenceBroadcastEnabled = broadcastEnabled,
                    remotePresenceDensity = currentDensity,
                    onToggleLocalPresenceBroadcast = {
                        broadcastEnabled = it
                        broadcastToggles.add(it)
                    },
                    onSelectRemotePresenceDensity = {
                        currentDensity = it
                        densitySelections.add(it)
                    },
                    onRevealCursor = {},
                    onFollowCollaborator = {},
                    onStopFollowingCollaborator = {},
                    onDismiss = {},
                )
            }
        }

        onNodeWithText("Subtle").performClick()
        waitForIdle()
        assertEquals(PresenceDensity.SubtleGutter, currentDensity)

        onNodeWithText("Hidden").performClick()
        waitForIdle()
        assertEquals(PresenceDensity.DistractionFree, currentDensity)

        onNodeWithText("Full").performClick()
        waitForIdle()
        assertEquals(PresenceDensity.FullAwareness, currentDensity)
        assertEquals(
            listOf(
                PresenceDensity.SubtleGutter,
                PresenceDensity.DistractionFree,
                PresenceDensity.FullAwareness,
            ),
            densitySelections,
        )

        onNode(androidx.compose.ui.test.hasClickAction().and(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Switch))).performClick()
        waitForIdle()
        assertFalse(broadcastEnabled)
        assertEquals(listOf(false), broadcastToggles)
    }

    composeUiTest("DocumentContextMenuSheet renders as a modal bottom sheet and dispatches actions") {
        val activeTab =
            EditorTab(
                id = "tab-1",
                rootId = RootId("root-1"),
                docId = DocId("doc-1"),
                title = "Notes.md",
            )
        val events = mutableListOf<WorkbenchScreen.Event>()
        var toggledReadingView = false
        var renamedCount = 0
        var movedCount = 0
        var exportedCount = 0
        var dismissedCount = 0

        setContent {
            LavaTheme {
                DocumentContextMenuSheet(
                    state =
                        WorkbenchScreen.State(
                            activeTabId = activeTab.id,
                            activeDocumentTitle = activeTab.title,
                            openTabs = listOf(activeTab),
                            eventSink = { events.add(it) },
                        ),
                    isReadingView = false,
                    onToggleReadingView = { toggledReadingView = true },
                    onDismiss = { dismissedCount++ },
                    onRenameDocument = { renamedCount++ },
                    onMoveDocument = { movedCount++ },
                    onExportDocument = { exportedCount++ },
                )
            }
        }

        waitForIdle()
        onNode(
                hasContentDescription("Document Actions")
                    .and(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog()))
            )
            .assertExists()
        onNode(androidx.compose.ui.test.hasText("Notes.md")).assertExists()

        onNode(androidx.compose.ui.test.hasText("Reading view")).performClick()
        assertTrue(toggledReadingView)
        assertEquals(1, dismissedCount)

        onNode(androidx.compose.ui.test.hasText("Inspector")).performClick()
        assertTrue(events.contains(WorkbenchScreen.Event.ToggleInspector))

        onNode(androidx.compose.ui.test.hasText("Pin")).performClick()
        assertTrue(events.contains(WorkbenchScreen.Event.PinTab(activeTab.id)))

        onNode(androidx.compose.ui.test.hasText("Rename")).performClick()
        assertEquals(1, renamedCount)

        onNode(androidx.compose.ui.test.hasText("Move to...")).performClick()
        assertEquals(1, movedCount)

        onNode(androidx.compose.ui.test.hasText("Export")).performClick()
        assertEquals(1, exportedCount)

        onNode(androidx.compose.ui.test.hasText("Settings")).performClick()
        assertTrue(events.contains(WorkbenchScreen.Event.OpenSettings))

        onNode(androidx.compose.ui.test.hasText("Close")).performClick()
        assertTrue(events.contains(WorkbenchScreen.Event.CloseTab(activeTab.id)))
    }

    composeUiTest("DocumentContextMenuSheet shows toggled labels when reading and pinned") {
        val pinnedTab =
            EditorTab(
                id = "tab-1",
                rootId = RootId("root-1"),
                docId = DocId("doc-1"),
                title = "Pinned.md",
                isPinned = true,
            )
        val events = mutableListOf<WorkbenchScreen.Event>()

        setContent {
            LavaTheme {
                DocumentContextMenuSheet(
                    state =
                        WorkbenchScreen.State(
                            activeTabId = pinnedTab.id,
                            activeDocumentTitle = pinnedTab.title,
                            openTabs = listOf(pinnedTab),
                            isInspectorVisible = true,
                            eventSink = { events.add(it) },
                        ),
                    isReadingView = true,
                    onToggleReadingView = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        onNode(androidx.compose.ui.test.hasText("Editing view")).assertExists()
        onNode(androidx.compose.ui.test.hasText("Unpin")).performClick()
        assertTrue(events.contains(WorkbenchScreen.Event.UnpinTab(pinnedTab.id)))
    }

    composeUiTest("CollaboratorPresenceSheet renders as a modal bottom sheet and dispatches controls") {
        val alice =
            CollaboratorRosterItem(
                peerId = ReplicaId("alice"),
                displayName = "Alice",
                colorSlot = 0,
                lifecycleState = io.github.ptitjes.lava.core.presence.PresenceLifecycleState.Active,
            )
        var broadcastEnabled: Boolean? = null
        var selectedDensity: io.github.ptitjes.lava.core.presence.PresenceDensity? = null
        var revealedPeer: ReplicaId? = null
        var followedPeer: ReplicaId? = null

        setContent {
            LavaTheme {
                CollaboratorPresenceSheet(
                    collaborators = listOf(alice),
                    isLocalPresenceBroadcastEnabled = true,
                    remotePresenceDensity = io.github.ptitjes.lava.core.presence.PresenceDensity.FullAwareness,
                    onToggleLocalPresenceBroadcast = { broadcastEnabled = it },
                    onSelectRemotePresenceDensity = { selectedDensity = it },
                    onRevealCursor = { revealedPeer = it },
                    onFollowCollaborator = { followedPeer = it },
                    onStopFollowingCollaborator = {},
                    onDismiss = {},
                )
            }
        }

        waitForIdle()
        onNode(
                hasContentDescription("Presence and Collaborators")
                    .and(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog()))
            )
            .assertExists()
        onNode(androidx.compose.ui.test.hasText("Presence & collaborators")).assertExists()

        onNode(androidx.compose.ui.test.hasText("Subtle")).performClick()
        assertEquals(io.github.ptitjes.lava.core.presence.PresenceDensity.SubtleGutter, selectedDensity)

        onNode(androidx.compose.ui.test.hasText("Reveal")).performClick()
        assertEquals(alice.peerId, revealedPeer)

        onNode(androidx.compose.ui.test.hasText("Follow")).performClick()
        assertEquals(alice.peerId, followedPeer)

        onNode(
                androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.Role,
                    androidx.compose.ui.semantics.Role.Switch,
                )
            )
            .performClick()
        assertEquals(false, broadcastEnabled)
    }

    test("resolveSyncStatus maps hub, pending ops, and peer signals accurately.") {
        assertEquals(SyncStatus.OFFLINE, resolveSyncStatus(null))
        assertEquals(SyncStatus.OFFLINE, resolveSyncStatus(NetworkSyncState()))
        assertEquals(
            SyncStatus.OFFLINE,
            resolveSyncStatus(
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 0,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Unconfigured,
                ),
            ),
        )
        assertEquals(
            SyncStatus.OFFLINE,
            resolveSyncStatus(
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 0,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Idle,
                ),
            ),
        )
        assertEquals(
            SyncStatus.CONNECTING,
            resolveSyncStatus(
                NetworkSyncState(
                    isConnected = true,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connecting,
                ),
            ),
        )
        assertEquals(
            SyncStatus.CONNECTING,
            resolveSyncStatus(
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 2,
                    pendingSyncOperations = 3,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connected,
                ),
            ),
        )
        assertEquals(
            SyncStatus.CONNECTED,
            resolveSyncStatus(
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 0,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connected,
                ),
            ),
        )
        assertEquals(
            SyncStatus.SYNCED,
            resolveSyncStatus(
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 1,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connected,
                ),
            ),
        )
    }

    test("WorkbenchPresenter exposes real localUsername from UserProfileSettings and real syncStatus.") {
        val profileFlow =
            MutableStateFlow(io.github.ptitjes.lava.core.settings.UserProfileSettings(displayName = "Alice"))
        val profileSlice =
            object : io.github.ptitjes.lava.core.settings.SettingsSlice<io.github.ptitjes.lava.core.settings.UserProfileSettings> {
                override val state = profileFlow

                override suspend fun update(
                    transform:
                        (io.github.ptitjes.lava.core.settings.UserProfileSettings) -> io.github.ptitjes.lava.core.settings.UserProfileSettings,
                ) {
                    profileFlow.value = transform(profileFlow.value)
                }
            }
        val settingsStore =
            mock<io.github.ptitjes.lava.core.settings.SettingsStore> {
                every {
                    slice(
                        io.github.ptitjes.lava.core.settings.UserProfileSettings.Key,
                        io.github.ptitjes.lava.core.settings.SettingsScope.User,
                    )
                } returns profileSlice
            }
        val syncStateFlow =
            MutableStateFlow(
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 0,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Unconfigured,
                ),
            )
        val diagnosticsService =
            mock<NetworkDiagnosticsService> {
                every { syncState } returns syncStateFlow
                every { peerMetrics } returns MutableStateFlow(emptyMap<ReplicaId, PeerMetricsState>())
                every { channelMetrics } returns MutableStateFlow(emptyList())
            }

        val presenter =
            WorkbenchPresenter(
                treeStore = mockTreeStore(),
                documentStore = mockDocumentStore(),
                searchQueryService = mockSearchQueryService(),
                networkDiagnosticsService = diagnosticsService,
                settingsStore = settingsStore,
                screen = WorkbenchScreen(),
            )

        presenter.test {
            suspend fun awaitStateMatching(predicate: (WorkbenchScreen.State) -> Boolean): WorkbenchScreen.State {
                var state = awaitItem()
                while (!predicate(state)) {
                    state = awaitItem()
                }
                return state
            }

            val initial = awaitItem()
            assertEquals("Alice", initial.localUsername)
            assertEquals(SyncStatus.OFFLINE, initial.syncStatus)

            syncStateFlow.value =
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 0,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connecting,
                )
            assertEquals(SyncStatus.CONNECTING, awaitStateMatching { it.syncStatus == SyncStatus.CONNECTING }.syncStatus)

            syncStateFlow.value =
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 0,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connected,
                )
            assertEquals(SyncStatus.CONNECTED, awaitStateMatching { it.syncStatus == SyncStatus.CONNECTED }.syncStatus)

            syncStateFlow.value =
                NetworkSyncState(
                    isConnected = true,
                    connectedPeerCount = 2,
                    hubConnectionStatus = io.github.ptitjes.lava.core.sync.HubConnectionStatus.Connected,
                )
            assertEquals(SyncStatus.SYNCED, awaitStateMatching { it.syncStatus == SyncStatus.SYNCED }.syncStatus)

            profileFlow.value = io.github.ptitjes.lava.core.settings.UserProfileSettings(displayName = "  Bob  ")
            assertEquals("Bob", awaitStateMatching { it.localUsername == "Bob" }.localUsername)

            profileFlow.value = io.github.ptitjes.lava.core.settings.UserProfileSettings(displayName = "   ")
            assertEquals("", awaitStateMatching { it.localUsername == "" }.localUsername)

            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("desktop UserMenu shows real username and dropdown displays sync status text.") {
        var openedDiagnostics = false
        setContent {
            LavaTheme {
                WorkbenchTopBarLeading(
                    state =
                        WorkbenchScreen.State(
                            localUsername = "Alice",
                            syncStatus = SyncStatus.CONNECTED,
                            eventSink = { event ->
                                if (event is WorkbenchScreen.Event.ToggleDiagnosticsDrawer) {
                                    openedDiagnostics = true
                                }
                            },
                        ),
                )
            }
        }

        waitForIdle()
        onNodeWithText("Alice").assertExists().performClick()
        waitForIdle()
        onNodeWithText("Connected").assertExists().performClick()
        assertTrue(openedDiagnostics)
    }

    composeUiTest("mobile ProfileAndSettingsRow shows real username and sync status text.") {
        var openedDevices = false
        setContent {
            LavaTheme {
                ProfileAndSettingsRow(
                    username = "Alice",
                    syncStatus = SyncStatus.CONNECTING,
                    onOpenSettings = {},
                    onOpenDevices = { openedDevices = true },
                )
            }
        }

        waitForIdle()
        onNodeWithText("Alice").assertExists().performClick()
        onNodeWithText("Syncing…").assertExists()
        assertTrue(openedDevices)
    }

    composeUiTest("compact sidebar header Settings icon vertically aligns with top overlay island icon.") {
        setContent {
            LavaTheme {
                val spacing = LavaTheme.spacing
                Box {
                    CompactTopOverlayIslands(
                        state = WorkbenchScreen.State(localUsername = "Alice"),
                        onToggleDrawer = {},
                    )
                    ProfileAndSettingsRow(
                        username = "Alice",
                        syncStatus = SyncStatus.CONNECTING,
                        onOpenSettings = {},
                        onOpenDevices = {},
                        modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs),
                    )
                }
            }
        }

        waitForIdle()
        val islandBounds = onNode(hasContentDescription("Document menu")).getUnclippedBoundsInRoot()
        val settingsBounds = onNode(hasContentDescription("Settings")).getUnclippedBoundsInRoot()
        val islandCenterY = (islandBounds.top + islandBounds.bottom) / 2
        val settingsCenterY = (settingsBounds.top + settingsBounds.bottom) / 2
        val tolerance = 0.5.dp

        assertTrue(
            kotlin.math.abs((settingsCenterY - islandCenterY).value) <= tolerance.value,
            "Expected Settings icon centerY ($settingsCenterY) to match island icon centerY ($islandCenterY)",
        )
    }

    test("closes tabs and clears or advances active document when an open document is deleted") {
        val rootId = RootId("root-1")
        val doc1 = DocId("doc-1")
        val doc2 = DocId("doc-2")
        val treeEvents = MutableSharedFlow<TreeChangeEvent>(extraBufferCapacity = 8)
        val treeStore =
            mockTreeStore(
                initialRoots = listOf(RootItemState(rootId, "Personal")),
                initialTrees =
                    mapOf(
                        rootId to
                            listOf(
                                TreeNodeItemState.DocRef(
                                    nodeId = "node-1",
                                    rootId = rootId,
                                    parentId = null,
                                    name = "First",
                                    sortOrder = 0.0,
                                    docId = doc1,
                                    docTypeId = DocTypeId("markdown"),
                                ),
                                TreeNodeItemState.DocRef(
                                    nodeId = "node-2",
                                    rootId = rootId,
                                    parentId = null,
                                    name = "Second",
                                    sortOrder = 1.0,
                                    docId = doc2,
                                    docTypeId = DocTypeId("markdown"),
                                ),
                            ),
                    ),
                treeEvents = treeEvents,
            )
        val coordinator = InMemoryWorkbenchWindowCoordinator()
        coordinator.openTab(rootId = rootId, docId = doc1, title = "First", docTypeId = "markdown")
        coordinator.openTab(rootId = rootId, docId = doc2, title = "Second", docTypeId = "markdown")
        val presenter =
            WorkbenchPresenter(
                treeStore = treeStore,
                documentStore = mockDocumentStore(),
                searchQueryService = mockSearchQueryService(),
                networkDiagnosticsService = mockNetworkDiagnosticsService(),
                coordinator = coordinator,
                screen =
                    WorkbenchScreen(
                        initialRootId = rootId.value,
                        initialDocId = doc2.value,
                    ),
            )

        presenter.test {
            var state = awaitItem()
            while (state.openTabs.size != 2 || state.activeDocId != doc2.value) {
                state = awaitItem()
            }

            // Delete active doc-2: should close its tab and advance activeDocId to doc-1
            treeEvents.emit(
                TreeChangeEvent.NodeDeleted(
                    rootId = rootId,
                    nodeId = "node-2",
                    parentId = null,
                    docId = doc2,
                ),
            )
            while (state.openTabs.size != 1 || state.activeDocId != doc1.value) {
                state = awaitItem()
            }
            assertEquals(doc1.value, state.openTabs.single().docId.value)
            assertEquals(1, state.openDocumentCount)

            // Delete last remaining open doc-1: should close its tab and clear activeDocId/openDocumentCount
            treeEvents.emit(
                TreeChangeEvent.NodeDeleted(
                    rootId = rootId,
                    nodeId = "node-1",
                    parentId = null,
                    docId = doc1,
                ),
            )
            while (state.openTabs.isNotEmpty() || state.activeDocId != null || state.openDocumentCount != 0) {
                state = awaitItem()
            }
            assertEquals(rootId.value, state.activeRootId)
            assertNull(state.activeDocId)
            assertTrue(state.openTabs.isEmpty())
            assertEquals(0, state.openDocumentCount)

            cancelAndIgnoreRemainingEvents()
        }
    }

    test("observes live document outline and forwards RevealHeading to registered editor.") {
        val outlineRegistry = DocumentOutlineRegistry()
        val docId = DocId("doc-outline")
        val h1Id = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
        val h2Id = BlockId(FugueId(2L, ReplicaId("peer-a"), 2L))
        val h1 =
            TocEntry(
                blockId = h1Id,
                blockIndex = 0,
                level = 1,
                title = "Overview",
                slug = "overview",
                charRange = 0..8,
                lineRange = 0..0,
            )
        val h2 =
            TocEntry(
                blockId = h2Id,
                blockIndex = 1,
                level = 2,
                title = "Architecture",
                slug = "architecture",
                charRange = 9..21,
                lineRange = 1..1,
            )
        val toc = listOf(h1, h2)
        val revealed = mutableListOf<BlockId>()
        val staleHandler: (BlockId) -> Unit = {
            revealed.add(BlockId(FugueId(999L, ReplicaId("peer-a"), 999L)))
        }
        val activeHandler: (BlockId) -> Unit = { revealed.add(it) }
        outlineRegistry.update(
            docId = docId,
            snapshot = TocSnapshot(toc = toc, tocTree = buildTocTree(toc), activeTocEntry = h1),
            onRevealHeading = activeHandler,
        )
        // Clearing an outdated handler must not remove the active handler
        outlineRegistry.clear(docId = docId, onRevealHeading = staleHandler)

        val presenter =
            WorkbenchPresenter(
                treeStore = mockTreeStore(),
                documentStore = mockDocumentStore(),
                searchQueryService = mockSearchQueryService(),
                networkDiagnosticsService = mockNetworkDiagnosticsService(),
                outlineRegistry = outlineRegistry,
                screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = docId.value),
            )

        presenter.test {
            var state = awaitItem()
            while (state.toc.size < 2 || state.activeHeading != "Overview") {
                state = awaitItem()
            }
            assertEquals(toc, state.toc)
            assertEquals(h1, state.activeTocEntry)
            assertEquals("Overview", state.activeHeading)

            state.eventSink(WorkbenchScreen.Event.RevealHeading(h2Id))
            assertEquals(listOf(h2Id), revealed)

            // Updating active entry refreshes activeHeading
            outlineRegistry.update(
                docId = docId,
                snapshot = TocSnapshot(toc = toc, tocTree = buildTocTree(toc), activeTocEntry = h2),
                onRevealHeading = activeHandler,
            )
            while (state.activeTocEntry != h2 || state.activeHeading != "Architecture") {
                state = awaitItem()
            }
            assertEquals("Architecture", state.activeHeading)

            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("renders document outline hierarchy and clicking heading dispatches RevealHeading.") {
        val h1 =
            TocEntry(
                blockId = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L)),
                blockIndex = 0,
                level = 1,
                title = "Getting Started",
                slug = "getting-started",
                charRange = 0..15,
                lineRange = 0..0,
            )
        val h2 =
            TocEntry(
                blockId = BlockId(FugueId(2L, ReplicaId("peer-a"), 2L)),
                blockIndex = 1,
                level = 2,
                title = "Installation",
                slug = "installation",
                charRange = 16..28,
                lineRange = 1..1,
            )
        val toc = listOf(h1, h2)
        val events = mutableListOf<WorkbenchScreen.Event>()
        val state =
            WorkbenchScreen.State(
                isInspectorVisible = true,
                inspectorState =
                    SecondaryInspectorState(
                        activeTab = InspectorTab.OUTLINE,
                        toc = toc,
                        tocTree = buildTocTree(toc),
                        activeTocEntry = h1,
                    ),
                eventSink = { events.add(it) },
            )

        setContent {
            LavaTheme {
                SecondaryInspectorPanel(state = state)
            }
        }

        onNodeWithText("Getting Started").assertExists()
        onNodeWithText("Installation").assertExists()
        onNodeWithText("Installation").performClick()

        assertEquals<List<WorkbenchScreen.Event>>(
            listOf(WorkbenchScreen.Event.RevealHeading(h2.blockId)),
            events,
        )
    }

    composeUiTest("clicking heading in compact outline sidebar dispatches RevealHeading and dismisses sidebar.") {
        val h1 =
            TocEntry(
                blockId = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L)),
                blockIndex = 0,
                level = 1,
                title = "Getting Started",
                slug = "getting-started",
                charRange = 0..15,
                lineRange = 0..0,
            )
        val h2 =
            TocEntry(
                blockId = BlockId(FugueId(2L, ReplicaId("peer-a"), 2L)),
                blockIndex = 1,
                level = 2,
                title = "Installation",
                slug = "installation",
                charRange = 16..28,
                lineRange = 1..1,
            )
        val toc = listOf(h1, h2)
        val events = mutableListOf<WorkbenchScreen.Event>()
        var dismissed = false
        val state =
            WorkbenchScreen.State(
                isInspectorVisible = true,
                inspectorState =
                    SecondaryInspectorState(
                        activeTab = InspectorTab.OUTLINE,
                        toc = toc,
                        tocTree = buildTocTree(toc),
                        activeTocEntry = h1,
                    ),
                eventSink = { events.add(it) },
            )

        setContent {
            val scope = rememberCoroutineScope()
            LavaTheme {
                CompactRightDrawerOverlay(
                    state = state,
                    progress = Animatable(1f),
                    drawerWidthPx = 320f,
                    scope = scope,
                    onDismiss = { dismissed = true },
                )
            }
        }

        onNodeWithText("Installation").assertExists()
        onNodeWithText("Installation").performClick()

        assertEquals<List<WorkbenchScreen.Event>>(
            listOf(WorkbenchScreen.Event.RevealHeading(h2.blockId)),
            events,
        )
        assertTrue(dismissed)
    }

    test("observes live editor mode and forwards SetEditorMode to registered editor.") {
        val modeRegistry = DocumentModeRegistry()
        val docId = DocId("doc-mode")
        val modeChanges = mutableListOf<EditorMode>()
        val staleHandler: (EditorMode) -> Unit = { modeChanges.add(EditorMode.View) }
        val activeHandler: (EditorMode) -> Unit = { modeChanges.add(it) }

        modeRegistry.update(
            docId = docId,
            mode = EditorMode.Edit,
            onSetMode = activeHandler,
        )
        // Clearing an outdated handler must not remove the active handler
        modeRegistry.clear(docId = docId, onSetMode = staleHandler)

        val presenter =
            WorkbenchPresenter(
                treeStore = mockTreeStore(),
                documentStore = mockDocumentStore(),
                searchQueryService = mockSearchQueryService(),
                networkDiagnosticsService = mockNetworkDiagnosticsService(),
                modeRegistry = modeRegistry,
                screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = docId.value),
            )

        presenter.test {
            var state = awaitItem()
            assertEquals(EditorMode.Edit, state.activeEditorMode)

            state.eventSink(WorkbenchScreen.Event.SetEditorMode(EditorMode.View))
            assertEquals(listOf(EditorMode.View), modeChanges)

            modeRegistry.update(
                docId = docId,
                mode = EditorMode.View,
                onSetMode = activeHandler,
            )
            while (state.activeEditorMode != EditorMode.View) {
                state = awaitItem()
            }
            assertEquals(EditorMode.View, state.activeEditorMode)

            state.eventSink(WorkbenchScreen.Event.SetEditorMode(EditorMode.Edit))
            assertEquals(listOf(EditorMode.View, EditorMode.Edit), modeChanges)

            cancelAndIgnoreRemainingEvents()
        }
    }
}

@OptIn(ExperimentalTestApi::class)
private fun androidx.compose.ui.test.ComposeUiTest.dragCardOntoCard(
    sourceTitle: String,
    targetTitle: String,
) {
    val sourceBounds = onNode(hasText(sourceTitle)).getUnclippedBoundsInRoot()
    val targetBounds = onNode(hasText(targetTitle)).getUnclippedBoundsInRoot()
    val deltaX =
        with(density) {
            ((targetBounds.left + targetBounds.right) / 2f -
                    (sourceBounds.left + sourceBounds.right) / 2f)
                .toPx()
        }
    val deltaY =
        with(density) {
            ((targetBounds.top + targetBounds.bottom) / 2f -
                    (sourceBounds.top + sourceBounds.bottom) / 2f)
                .toPx()
        }
    onNode(hasText(sourceTitle)).performTouchInput {
        down(center)
        advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
        moveTo(androidx.compose.ui.geometry.Offset(center.x + deltaX * 0.5f, center.y + deltaY * 0.5f))
        moveTo(androidx.compose.ui.geometry.Offset(center.x + deltaX, center.y + deltaY))
        up()
    }
    waitForIdle()
}

internal fun mockTreeStore(
    initialRoots: List<RootItemState> = emptyList(),
    initialTrees: Map<RootId, List<TreeNodeItemState>> = emptyMap(),
    treeEvents: Flow<TreeChangeEvent> = emptyFlow(),
): TreeStore {
    val rootsFlow = MutableStateFlow(initialRoots)
    val treeFlows = initialTrees.mapValues { MutableStateFlow(it.value) }.toMutableMap()
    return mock {
        every { roots } returns rootsFlow
        every { this@mock.treeEvents } returns treeEvents
        every { observeTree(any()) } calls { (rootId: RootId) ->
            treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        }
        every { peekDocumentTitle(any(), any()) } calls { (rootId: RootId, docId: DocId) ->
            treeFlows[rootId]?.value
                ?.filterIsInstance<TreeNodeItemState.DocRef>()
                ?.firstOrNull { it.docId == docId }
                ?.name
                ?: docId.value
        }
        every { peekDocumentTypeId(any(), any()) } calls { (rootId: RootId, docId: DocId) ->
            treeFlows[rootId]?.value?.firstNotNullOfOrNull { node ->
                when (node) {
                    is TreeNodeItemState.DocRef -> if (node.docId == docId) node.docTypeId else null
                    is TreeNodeItemState.DocAlias -> if (node.docId == docId) node.docTypeId else null
                    else -> null
                }
            }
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

private fun mockDocumentStore(
    documentTexts: Map<DocId, String> = emptyMap(),
): DocumentStore = mock {
    every { observeDocument(any(), any()) } returns emptyFlow()
    every { peekDocument(any()) } returns null
    everySuspend { readDocumentText(any()) } calls { (docId: DocId) ->
        documentTexts[docId] ?: ""
    }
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
    every { channelMetrics } returns MutableStateFlow(emptyList())
}

private fun mockPresenceService(
    initialPresence: Map<ReplicaId, PeerPresence> = emptyMap(),
): PresenceService = mock {
    every { localPeerId } returns ReplicaId("local")
    every { presenceDensity } returns MutableStateFlow(PresenceDensity.FullAwareness)
    every { isIncognito } returns MutableStateFlow(false)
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
