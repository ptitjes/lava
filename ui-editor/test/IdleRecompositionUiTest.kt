package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.ExperimentalTestApi
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.layout.IncrementalLayoutCache
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.canvas.BlockTextCanvas
import io.github.ptitjes.lava.ui.editor.canvas.CARET_BLINK_INTERVAL_MS
import io.github.ptitjes.lava.ui.editor.canvas.rememberCaretBlinkAlpha
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

val IdleRecompositionUiTest by
    testSuite(testConfig = TestConfig.composeUiTest()) {
        testSuite("Draw-phase caret blink isolation") {
            @OptIn(ExperimentalTestApi::class)
            composeUiTest(
                "blink ticks read caretAlphaProvider only inside the active caret block without recomposing.",
            ) {
                mainClock.autoAdvance = false
                val layoutCache = IncrementalLayoutCache<Any, Any>()
                val layoutRegistry = VisibleBlockLayoutRegistry()
                val block0Id = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
                val block1Id = BlockId(FugueId(2L, ReplicaId("peer-a"), 2L))
                var parentRecompositions = 0
                var caretBlockReads = 0
                var inactiveBlockReads = 0

                setContent {
                    LavaTheme {
                        SideEffect { parentRecompositions++ }
                        val blinkProvider =
                            rememberCaretBlinkAlpha(enabled = true, resetKey = 0)
                        Column {
                            BlockTextCanvas(
                                blockId = block0Id,
                                blockIndex = 0,
                                charRange = 0..4,
                                blockText = "Hello",
                                styledRuns = BlockStyledRuns(),
                                textStyle = LavaTheme.typography.bodyLarge,
                                selection = EditorSelection.collapsed(2),
                                editorMode = EditorMode.Edit,
                                imeOverlay = null,
                                layoutCache = layoutCache,
                                layoutRegistry = layoutRegistry,
                                caretAlphaProvider = {
                                    caretBlockReads++
                                    blinkProvider()
                                },
                            )
                            BlockTextCanvas(
                                blockId = block1Id,
                                blockIndex = 1,
                                charRange = 6..10,
                                blockText = "World",
                                styledRuns = BlockStyledRuns(),
                                textStyle = LavaTheme.typography.bodyLarge,
                                selection = EditorSelection.collapsed(2),
                                editorMode = EditorMode.Edit,
                                imeOverlay = null,
                                layoutCache = layoutCache,
                                layoutRegistry = layoutRegistry,
                                caretAlphaProvider = {
                                    inactiveBlockReads++
                                    blinkProvider()
                                },
                            )
                        }
                    }
                }

                mainClock.advanceTimeByFrame()
                val initialCaretReads = caretBlockReads
                assertEquals(1, parentRecompositions)
                assertEquals(
                    0,
                    inactiveBlockReads,
                    "Non-caret block must never read caretAlphaProvider",
                )

                repeat(4) {
                    mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                }
                mainClock.advanceTimeByFrame()

                assertEquals(1, parentRecompositions, "Blink ticks must not recompose editor")
                assertEquals(
                    0,
                    inactiveBlockReads,
                    "Non-caret block must never read caretAlphaProvider across blink ticks",
                )
                assertTrue(
                    caretBlockReads > initialCaretReads,
                    "Caret block draw scope must observe blink ticks",
                )
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("MdEditorView does not recompose when idle across blink intervals.") {
                mainClock.autoAdvance = false
                val doc = MdRichText("peer-a").apply { edit(coalesce = false) { insert(0, "Idle doc") } }
                val controller = MdEditorController(document = doc)
                var wrapperRecompositions = 0
                try {
                    setContent {
                        LavaTheme {
                            SideEffect { wrapperRecompositions++ }
                            MdEditorView(controller = controller)
                        }
                    }
                    mainClock.advanceTimeByFrame()
                    mainClock.advanceTimeByFrame()
                    val settled = wrapperRecompositions

                    repeat(4) {
                        mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                    }
                    mainClock.advanceTimeByFrame()

                    assertEquals(settled, wrapperRecompositions)
                } finally {
                    controller.close()
                }
            }
        }

        testSuite("Presence heartbeat emission and lambda stability") {
            test("RealCollaboratorPresenceStateProducer does not re-emit on heartbeat-only updates and keeps stable callbacks.") {
                val presenceService = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
                val docId = DocId("doc-idle-presence")
                val remotePeer = ReplicaId("peer-remote")
                val textDoc = Text("peer-local").apply {
                    edit(coalesce = false) { insert(0, "Hello idle world") }
                }
                val rope = textDoc.currentView
                val producer = RealCollaboratorPresenceStateProducer(presenceService)
                val presenter =
                    object : Presenter<CollaboratorPresenceStateProducer.State> {
                        @Composable
                        override fun present(): CollaboratorPresenceStateProducer.State =
                            producer.produce(docId = docId, rope = rope)
                    }

                try {
                    presenter.test {
                        var state = awaitItem()
                        assertEquals(0, state.remoteCarets.size)

                        presenceService.updateRemotePresence(
                            docId,
                            PeerPresence(
                                peerId = remotePeer,
                                cursor = CursorPosition(index = 4),
                                updatedAt = 1_000L,
                                displayName = "Alice",
                            ),
                        )
                        while (state.remoteCarets.isEmpty()) {
                            state = awaitItem()
                        }
                        val firstJump = state.onJumpToCollaborator
                        val firstFollow = state.onFollowCollaborator
                        val firstStopFollowing = state.onStopFollowingCollaborator
                        val firstSetDensity = state.onSetPresenceDensity
                        val firstToggleIncognito = state.onToggleIncognito
                        val firstToggleRoster = state.onToggleRosterPopover
                        val firstClearJump = state.onClearJumpHighlight
                        val firstBroadcast = state.broadcastCaret
                        val firstDisengage = state.onDisengageFollow

                        // Heartbeat-only timestamp bumps must produce zero extra emissions.
                        for (ts in listOf(1_100L, 1_200L, 1_300L)) {
                            presenceService.updateRemotePresence(
                                docId,
                                PeerPresence(
                                    peerId = remotePeer,
                                    cursor = CursorPosition(index = 4),
                                    updatedAt = ts,
                                    displayName = "Alice",
                                ),
                            )
                        }
                        delay(50)
                        expectNoEvents()

                        // Semantic cursor move emits, preserving callback identities.
                        presenceService.updateRemotePresence(
                            docId,
                            PeerPresence(
                                peerId = remotePeer,
                                cursor = CursorPosition(index = 8),
                                updatedAt = 1_400L,
                                displayName = "Alice",
                            ),
                        )
                        val updated = awaitItem()
                        assertEquals(8, updated.remoteCarets.single().offset)
                        assertSame(firstJump, updated.onJumpToCollaborator)
                        assertSame(firstFollow, updated.onFollowCollaborator)
                        assertSame(firstStopFollowing, updated.onStopFollowingCollaborator)
                        assertSame(firstSetDensity, updated.onSetPresenceDensity)
                        assertSame(firstToggleIncognito, updated.onToggleIncognito)
                        assertSame(firstToggleRoster, updated.onToggleRosterPopover)
                        assertSame(firstClearJump, updated.onClearJumpHighlight)
                        assertSame(firstBroadcast, updated.broadcastCaret)
                        assertSame(firstDisengage, updated.onDisengageFollow)

                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    presenceService.close()
                }
            }

            test("DocumentEditorPresenter emits no extra state on heartbeat-only updates and keeps eventSink stable.") {
                val presenceService = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
                val rootId = RootId("root-idle-editor")
                val docId = DocId("doc-idle-editor")
                val remotePeer = ReplicaId("peer-remote")
                val textDoc = Text("peer-local").apply {
                    edit(coalesce = false) { insert(0, "Hello idle editor") }
                }
                val treeStore = mock<TreeStore> {
                    every { observeTree(rootId) } returns MutableStateFlow(emptyList())
                }
                val documentStore = mock<DocumentStore> {
                    every { peekDocument(docId) } returns textDoc
                    every { peekDocTypeId(docId) } returns DocTypeIds.Text
                    every { observeDocument(docId, any()) } returns MutableStateFlow(
                        DocumentState(
                            docId = docId,
                            rootId = rootId,
                            title = "Idle.txt",
                            text = "",
                            isLoaded = true,
                            docTypeId = DocTypeIds.Text,
                        ),
                    )
                }
                val screen = DocumentEditorScreen(rootId = rootId, docId = docId)
                val presenter = DocumentEditorPresenter(
                    documentStore = documentStore,
                    presenceService = presenceService,
                    treeStore = treeStore,
                    screen = screen,
                    navigator = FakeNavigator(screen),
                )
                try {
                    presenter.test {
                        var state = awaitItem()
                        while (!state.isLoaded) {
                            state = awaitItem()
                        }

                        presenceService.updateRemotePresence(
                            docId,
                            PeerPresence(
                                peerId = remotePeer,
                                cursor = CursorPosition(index = 3),
                                updatedAt = 1_000L,
                                displayName = "Bob",
                            ),
                        )
                        while (state.remoteCarets.isEmpty()) {
                            state = awaitItem()
                        }
                        val firstEventSink = state.eventSink

                        // Heartbeat-only bumps must not emit new DocumentEditorScreen.State.
                        for (ts in listOf(1_100L, 1_200L, 1_300L)) {
                            presenceService.updateRemotePresence(
                                docId,
                                PeerPresence(
                                    peerId = remotePeer,
                                    cursor = CursorPosition(index = 3),
                                    updatedAt = ts,
                                    displayName = "Bob",
                                ),
                            )
                        }
                        delay(50)
                        expectNoEvents()

                        // Semantic cursor move emits with the same eventSink reference.
                        presenceService.updateRemotePresence(
                            docId,
                            PeerPresence(
                                peerId = remotePeer,
                                cursor = CursorPosition(index = 7),
                                updatedAt = 1_400L,
                                displayName = "Bob",
                            ),
                        )
                        val updated = awaitItem()
                        assertEquals(7, updated.remoteCarets.single().offset)
                        assertSame(firstEventSink, updated.eventSink)

                        updated.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    presenceService.close()
                }
            }
        }
    }
