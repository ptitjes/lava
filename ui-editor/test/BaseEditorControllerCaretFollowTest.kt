package io.github.ptitjes.lava.ui.editor

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.text.Text
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val BaseEditorControllerCaretFollowTest by testSuite {
    testSuite("BaseEditorController local caret follow trigger vs passive remote CRDT updates") {
        test("increments caretFollowTrigger on local caret moves and edits, but not on remote CRDT updates.") {
            val docA = Text(replicaId = "peer-a")
            val docB = Text(replicaId = "peer-b")
            docA.edit(coalesce = false) {
                insert(0, "Line 1\nLine 2\nLine 3")
            }
            docB.piece(docA.currentState)

            val controller = TextEditorController(document = docA)
            val initialTrigger = controller.caretFollowTrigger.value

            // 1. Local caret move increments trigger
            controller.setCollapsedCaret(3)
            val triggerAfterCaret = controller.caretFollowTrigger.value
            assertTrue(triggerAfterCaret > initialTrigger)

            // 2. Local typing increments trigger
            controller.typeText("X")
            val triggerAfterType = controller.caretFollowTrigger.value
            assertTrue(triggerAfterType > triggerAfterCaret)

            // 3. Local newline increments trigger
            controller.insertNewline()
            val triggerAfterNewline = controller.caretFollowTrigger.value
            assertTrue(triggerAfterNewline > triggerAfterType)

            // 4. Local undo increments trigger
            controller.undo()
            val triggerAfterUndo = controller.caretFollowTrigger.value
            assertTrue(triggerAfterUndo > triggerAfterNewline)

            // 5. Local redo increments trigger
            controller.redo()
            val triggerAfterRedo = controller.caretFollowTrigger.value
            assertTrue(triggerAfterRedo > triggerAfterUndo)

            // 6. Remote CRDT edit does NOT increment trigger
            docB.edit(coalesce = false) {
                insert(0, "Remote prefix: ")
            }
            val triggerBeforeMerge = controller.caretFollowTrigger.value
            docA.piece(docB.currentState)
            // Wait/sync
            controller.syncWithDocument()
            val triggerAfterMerge = controller.caretFollowTrigger.value
            // Remote sync does not change caretFollowTrigger
            assertEquals(triggerBeforeMerge, triggerAfterMerge)

            controller.close()
        }
    }
}
