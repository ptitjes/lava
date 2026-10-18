package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.presence.CollaboratorPalette
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.TimeSource

private class RosterTestDocRepository(
    initialText: String = "First block\n\nSecond block\n\nThird block",
) : DocumentRepository {
    var insertCount = 0
    var deleteCount = 0
    var localCaretUpdateCount = 0
    var lastLocalCaretOffset: Int? = null

    val docState = MutableStateFlow(
        DocumentState(
            docId = "Ticket12.md",
            rootId = "root-t12",
            title = "Ticket12.md",
            text = initialText,
            isLoaded = true,
            canUndo = false,
            canRedo = false,
        )
    )

    val presenceState = MutableStateFlow(
        PresenceState(
            docId = "Ticket12.md",
            localPeerId = "peer-local",
            remoteCarets = listOf(
                PresenceCaret(
                    peerId = "peer-alice",
                    displayName = "Alice",
                    offset = 2,
                    colorIndex = 1,
                    lastActiveTimestamp = Clock.System.now().toEpochMilliseconds(),
                    pingLatencyMs = 24L,
                ),
                PresenceCaret(
                    peerId = "peer-bob",
                    displayName = "Bob",
                    offset = 18,
                    colorIndex = 4,
                    lastActiveTimestamp = Clock.System.now().toEpochMilliseconds(),
                    pingLatencyMs = 45L,
                ),
            ),
        )
    )

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> = docState.asStateFlow()
    override fun observePresence(docId: String): StateFlow<PresenceState> = presenceState.asStateFlow()
    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> = presenceState.asStateFlow()

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String) {
        insertCount++
        val current = docState.value.text
        val clamped = offset.coerceIn(0, current.length)
        val newText = current.substring(0, clamped) + text + current.substring(clamped)
        docState.value = docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int) {
        deleteCount++
        val current = docState.value.text
        val start = offset.coerceIn(0, current.length)
        val end = (start + length).coerceIn(start, current.length)
        val newText = current.substring(0, start) + current.substring(end)
        docState.value = docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun undo(rootId: String, docId: String): Boolean = true
    override suspend fun redo(rootId: String, docId: String): Boolean = true
    override suspend fun saveDocument(rootId: String, docId: String) {}

    override suspend fun updateLocalCaret(docId: String, offset: Int, selectionStart: Int?, selectionEnd: Int?) {
        localCaretUpdateCount++
        lastLocalCaretOffset = offset
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        throw UnsupportedOperationException("Not needed in test")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val CollaborativeHeaderRosterAndFollowModeTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Scrollbar Markers & Viewport Positioning Math") {
        test("ScrollbarMarkerCalculator computes normalized float positions.") {
            assertEquals(0f, ScrollbarMarkerCalculator.calculateNormalizedPosition(0, 100))
            assertEquals(0.5f, ScrollbarMarkerCalculator.calculateNormalizedPosition(50, 100))
            assertEquals(1.0f, ScrollbarMarkerCalculator.calculateNormalizedPosition(100, 100))
            assertEquals(1.0f, ScrollbarMarkerCalculator.calculateNormalizedPosition(150, 100))
            assertEquals(0f, ScrollbarMarkerCalculator.calculateNormalizedPosition(10, 0))

            val blockPos = ScrollbarMarkerCalculator.calculateBlockNormalizedPosition(
                blockIndex = 1,
                totalBlocks = 3,
                offsetInBlock = 5,
                blockLength = 10,
            )
            assertEquals(0.5f, blockPos)
        }

        test("FollowModeCoordinator resolves target block IDs for cursor offsets.") {
            val ranges = listOf(
                "block-1" to (0..12),
                "block-2" to (13..26),
                "block-3" to (27..40),
            )

            assertEquals("block-1", FollowModeCoordinator.findTargetBlockId(5, ranges))
            assertEquals("block-2", FollowModeCoordinator.findTargetBlockId(15, ranges))
            assertEquals("block-3", FollowModeCoordinator.findTargetBlockId(30, ranges))
            assertEquals("block-3", FollowModeCoordinator.findTargetBlockId(50, ranges))
            assertTrue(FollowModeCoordinator.shouldDisengage(isLocalAction = true))
        }
    }

    testSuite("Header Roster & Follow Mode Presenter Coordination") {
        test("initializes roster items and scrollbar markers from presence stream.") {
            val repo = RosterTestDocRepository()
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t12", "Ticket12.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded && stateFlow.value.collaborators.size == 2 }

                val collaborators = stateFlow.value.collaborators
                assertEquals(2, collaborators.size)

                val alice = collaborators.first { it.peerId == "peer-alice" }
                assertEquals("Alice", alice.displayName)
                assertEquals(24L, alice.pingLatencyMs)
                assertEquals(1, alice.colorSlot)
                assertFalse(alice.isFollowed)

                val markers = stateFlow.value.scrollbarMarkers
                assertEquals(2, markers.size)
                assertTrue(markers.any { it.peerId == "peer-alice" })
                assertTrue(markers.any { it.peerId == "peer-bob" })
            } finally {
                scope.cancel()
            }
        }

        test("single-clicking JumpToCollaborator centers viewport and sets focus pulse.") {
            val repo = RosterTestDocRepository()
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t12", "Ticket12.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded && stateFlow.value.collaborators.size == 2 }

                val bob = stateFlow.value.collaborators.first { it.peerId == "peer-bob" }
                stateFlow.value.eventSink(DocumentEditorUiEvent.JumpToCollaborator(bob.peerId))

                waitUntil { stateFlow.value.jumpTargetBlockId != null }
                val targetBlockId = stateFlow.value.jumpTargetBlockId
                assertNotNull(targetBlockId)
                assertEquals(bob.activeBlockId, targetBlockId)
                assertTrue(stateFlow.value.focusPulseTimestamp > 0L)

                // Clear jump highlight
                stateFlow.value.eventSink(DocumentEditorUiEvent.ClearJumpHighlight)
                waitUntil { stateFlow.value.jumpTargetBlockId == null }
                assertNull(stateFlow.value.jumpTargetBlockId)
            } finally {
                scope.cancel()
            }
        }

        test("double-clicking FollowCollaborator locks viewport to presenter and soft-disengages on local edits.") {
            val repo = RosterTestDocRepository()
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t12", "Ticket12.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded && stateFlow.value.collaborators.size == 2 }

                // Follow Alice
                stateFlow.value.eventSink(DocumentEditorUiEvent.FollowCollaborator("peer-alice"))
                waitUntil { stateFlow.value.followingPeerId == "peer-alice" }
                assertEquals("peer-alice", stateFlow.value.followingPeerId)
                assertTrue(stateFlow.value.collaborators.first { it.peerId == "peer-alice" }.isFollowed)

                // Remote update moves Alice to Third block (offset 32)
                val updatedCarets = repo.presenceState.value.remoteCarets.map {
                    if (it.peerId == "peer-alice") it.copy(offset = 32) else it
                }
                repo.presenceState.value = repo.presenceState.value.copy(remoteCarets = updatedCarets)

                waitUntil {
                    val aliceRoster = stateFlow.value.collaborators.firstOrNull { it.peerId == "peer-alice" }
                    aliceRoster?.cursorOffset == 32
                }

                // Verify jump target dynamically followed Alice
                val currentAliceBlock = stateFlow.value.collaborators.first { it.peerId == "peer-alice" }.activeBlockId
                assertEquals(currentAliceBlock, stateFlow.value.jumpTargetBlockId)

                // Local user types text -> softly disengages follow mode
                stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(offset = 0, text = "Local edit "))
                waitUntil { stateFlow.value.followingPeerId == null }
                assertNull(stateFlow.value.followingPeerId)
                assertFalse(stateFlow.value.collaborators.first { it.peerId == "peer-alice" }.isFollowed)
            } finally {
                scope.cancel()
            }
        }

        test("Presence Density controls switch between FullAwareness, SubtleGutter, and DistractionFree.") {
            val repo = RosterTestDocRepository()
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t12", "Ticket12.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                assertEquals(PresenceDensity.FullAwareness, stateFlow.value.presenceDensity)

                stateFlow.value.eventSink(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.SubtleGutter))
                waitUntil { stateFlow.value.presenceDensity == PresenceDensity.SubtleGutter }
                assertEquals(PresenceDensity.SubtleGutter, stateFlow.value.presenceDensity)

                stateFlow.value.eventSink(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.DistractionFree))
                waitUntil { stateFlow.value.presenceDensity == PresenceDensity.DistractionFree }
                assertEquals(PresenceDensity.DistractionFree, stateFlow.value.presenceDensity)
            } finally {
                scope.cancel()
            }
        }

        test("Incognito Reading mode suppresses cursor broadcasts until toggled off.") {
            val repo = RosterTestDocRepository()
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t12", "Ticket12.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                // Normal caret update broadcasts
                val initialCaretCount = repo.localCaretUpdateCount
                stateFlow.value.eventSink(DocumentEditorUiEvent.UpdateCaret(offset = 5))
                waitUntil { repo.localCaretUpdateCount > initialCaretCount }

                // Enable Incognito Mode
                stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleIncognito(true))
                waitUntil { stateFlow.value.isIncognito }
                assertTrue(stateFlow.value.isIncognito)

                val countDuringIncognito = repo.localCaretUpdateCount
                stateFlow.value.eventSink(DocumentEditorUiEvent.UpdateCaret(offset = 12))
                delay(50)
                assertEquals(countDuringIncognito, repo.localCaretUpdateCount)

                // Disable Incognito Mode -> resumes broadcasting
                stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleIncognito(false))
                waitUntil { !stateFlow.value.isIncognito }
                waitUntil { repo.localCaretUpdateCount > countDuringIncognito }
            } finally {
                scope.cancel()
            }
        }

        test("ToggleRosterPopover controls roster popover open state.") {
            val repo = RosterTestDocRepository()
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t12", "Ticket12.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                assertFalse(stateFlow.value.isRosterPopoverOpen)
                stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleRosterPopover)
                waitUntil { stateFlow.value.isRosterPopoverOpen }
                assertTrue(stateFlow.value.isRosterPopoverOpen)

                stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleRosterPopover)
                waitUntil { !stateFlow.value.isRosterPopoverOpen }
                assertFalse(stateFlow.value.isRosterPopoverOpen)
            } finally {
                scope.cancel()
            }
        }
    }
}
