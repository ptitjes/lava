package io.github.ptitjes.lava.core.document.text
import io.github.ptitjes.lava.core.text.TextRope

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.model.CaretPosition
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.SelectionRange
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.text.base.CaretBias
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val EditorSelectionModelsTest by testSuite {

    testSuite("EditorMode, CaretAnchor, CaretPosition, and EditorSelection models") {
        test("models serialize and compute collapsed and non-empty selection ranges.") {
            val json = Json { ignoreUnknownKeys = true }

            assertEquals(EditorMode.Edit, json.decodeFromString(EditorMode.serializer(), json.encodeToString(EditorMode.serializer(), EditorMode.Edit)))
            assertEquals(EditorMode.View, json.decodeFromString(EditorMode.serializer(), json.encodeToString(EditorMode.serializer(), EditorMode.View)))

            val anchor = CaretAnchor(
                entityId = FugueId(5L, ReplicaId("peer-a"), 5L),
                bias = CaretBias.Left,
            )
            val anchorDecoded = json.decodeFromString(CaretAnchor.serializer(), json.encodeToString(CaretAnchor.serializer(), anchor))
            assertEquals(anchor, anchorDecoded)

            val posA = CaretPosition(index = 10, bias = CaretBias.Right, anchor = anchor)
            val collapsed = EditorSelection(anchor = posA, focus = posA, preferredX = 42.5f)
            assertTrue(collapsed.isCollapsed)
            assertEquals(10, collapsed.minIndex)
            assertEquals(10, collapsed.maxIndex)
            assertTrue(collapsed.range.isEmpty())
            assertEquals(10, collapsed.range.first)

            val posB = CaretPosition(index = 4, bias = CaretBias.Left, anchor = CaretAnchor(FugueId.HEAD, CaretBias.Left))
            val backwardSelection = EditorSelection(anchor = posA, focus = posB, preferredX = null)
            assertFalse(backwardSelection.isCollapsed)
            assertEquals(4, backwardSelection.minIndex)
            assertEquals(10, backwardSelection.maxIndex)
            assertEquals(4..<10, backwardSelection.range)

            val selDecoded = json.decodeFromString(EditorSelection.serializer(), json.encodeToString(EditorSelection.serializer(), backwardSelection))
            assertEquals(backwardSelection, selDecoded)
        }

        test("PresenceCaret, CursorPosition, and SelectionRange resolve CaretAnchor against TextRope without drift.") {
            val peerA = Text(replicaId = "peer-a")
            val peerB = Text(replicaId = "peer-b")
            peerA.edit(coalesce = false) { insert(0, "Hello World") }
            peerB.piece(peerA.currentState)

            // Peer B broadcasts cursor at index 6 ('W') and selection 6..11 ("World") with CaretAnchors
            val cursorAnchor = peerB.currentView.caretAnchorAt(6, CaretBias.Right)
            val selStartAnchor = peerB.currentView.caretAnchorAt(6, CaretBias.Right)
            val selEndAnchor = peerB.currentView.caretAnchorAt(11, CaretBias.Right)

            val cursorPos = CursorPosition(index = 6, anchor = cursorAnchor)
            val selRange = SelectionRange(start = 6, end = 11, startAnchor = selStartAnchor, endAnchor = selEndAnchor)
            val presenceCaret = PresenceCaret(
                peerId = ReplicaId("peer-b"),
                displayName = "Bob",
                offset = 6,
                selectionStart = 6,
                selectionEnd = 11,
                caretAnchor = cursorAnchor,
                selectionStartAnchor = selStartAnchor,
                selectionEndAnchor = selEndAnchor,
            )

            // Peer A types "Dear " at index 0 -> "Dear Hello World" ("World" is now at 11..16)
            peerA.edit(coalesce = false) { insert(0, "Dear ") }
            assertEquals("Dear Hello World", peerA.currentView.text())

            assertEquals(11, cursorPos.resolveIndex(peerA.currentView))
            assertEquals(11, selRange.resolveStart(peerA.currentView))
            assertEquals(16, selRange.resolveEnd(peerA.currentView))

            assertEquals(11, presenceCaret.resolveOffset(peerA.currentView))
            assertEquals(11, presenceCaret.resolveSelectionStart(peerA.currentView))
            assertEquals(16, presenceCaret.resolveSelectionEnd(peerA.currentView))
        }
    }
}
