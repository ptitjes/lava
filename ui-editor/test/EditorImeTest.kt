package io.github.ptitjes.lava.ui.editor.ime

import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextInCodePointsCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.SetComposingRegionCommand
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.SetSelectionCommand
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.text.Text
import kotlin.test.assertEquals
import kotlin.test.assertNull

val EditorImeTest by testSuite {

    testSuite("EditorImeSnapshot") {
        test("exposes active composing text and candidates range in text queries.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)

            controller.setCollapsedCaret(6)
            controller.setImeComposingText("teh", compositionSelection = 3..3)

            val snapshot = controller.buildImeSnapshot()
            assertEquals("Hello tehworld", snapshot.text)
            assertEquals(9, snapshot.selectionStart)
            assertEquals(9, snapshot.selectionEnd)
            assertEquals(6, snapshot.candidatesStart)
            assertEquals(9, snapshot.candidatesEnd)
            assertEquals("o teh", snapshot.textBeforeCursor(5))
            assertEquals("world", snapshot.textAfterCursor(5))
            assertNull(snapshot.selectedText())

            controller.close()
        }

        test("reports cursor positioned inside or before composing text.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)

            controller.setCollapsedCaret(6)
            controller.setImeComposingText("teh", compositionSelection = 0..0)

            val snapshot = controller.buildImeSnapshot()
            assertEquals("Hello tehworld", snapshot.text)
            assertEquals(6, snapshot.selectionStart)
            assertEquals(6, snapshot.selectionEnd)
            assertEquals(6, snapshot.candidatesStart)
            assertEquals(9, snapshot.candidatesEnd)
            assertEquals("Hello ", snapshot.textBeforeCursor(10))
            assertEquals("tehwo", snapshot.textAfterCursor(5))

            controller.close()
        }

        test("reports -1 candidates range when no composing text is active.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)

            controller.setSelection(0, 5, triggerInlineBarSettle = false)

            val snapshot = controller.buildImeSnapshot()
            assertEquals("Hello world", snapshot.text)
            assertEquals(0, snapshot.selectionStart)
            assertEquals(5, snapshot.selectionEnd)
            assertEquals(-1, snapshot.candidatesStart)
            assertEquals(-1, snapshot.candidatesEnd)
            assertEquals("Hello", snapshot.selectedText())

            controller.close()
        }
    }

    testSuite("Suggestion bar EditCommand sequences") {
        test("replaces active composing word when SetComposingRegionCommand matches it.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Say  now") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(4)
            node.applyEditCommands(listOf(SetComposingTextCommand("helo", 1)))
            node.applyEditCommands(
                listOf(
                    SetComposingRegionCommand(4, 8),
                    CommitTextCommand("hello", 1),
                ),
            )

            assertNull(controller.imeComposition.value)
            assertEquals("Say hello now", doc.currentView.text())
            assertEquals(9, controller.selection.value.focus.index)

            controller.close()
        }

        test("replaces a different word when SetComposingRegionCommand targets outside active composition.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "foo ") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(4)
            node.applyEditCommands(listOf(SetComposingTextCommand("ba", 1)))
            node.applyEditCommands(
                listOf(
                    SetComposingRegionCommand(0, 3),
                    CommitTextCommand("bar", 1),
                ),
            )

            assertNull(controller.imeComposition.value)
            assertEquals("bar ba", doc.currentView.text())
            assertEquals(3, controller.selection.value.focus.index)

            controller.close()
        }

        test("preserves cursor position when SetComposingRegionCommand wraps an existing word.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(8)
            node.applyEditCommands(listOf(SetComposingRegionCommand(6, 11)))

            val snapshot = controller.buildImeSnapshot()
            assertEquals("Hello world", snapshot.text)
            assertEquals(8, snapshot.selectionStart)
            assertEquals(8, snapshot.selectionEnd)
            assertEquals(6, snapshot.candidatesStart)
            assertEquals(11, snapshot.candidatesEnd)

            node.applyEditCommands(listOf(CommitTextCommand("word", 1)))
            assertEquals("Hello word", doc.currentView.text())
            assertEquals(10, controller.selection.value.focus.index)

            controller.close()
        }

        test("handles reversed and empty SetComposingRegionCommand ranges.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(11)
            node.applyEditCommands(
                listOf(
                    SetComposingRegionCommand(11, 6),
                    CommitTextCommand("worlds", 1),
                ),
            )
            assertEquals("Hello worlds", doc.currentView.text())
            assertEquals(12, controller.selection.value.focus.index)

            node.applyEditCommands(
                listOf(
                    SetComposingTextCommand("!", 1),
                    SetComposingRegionCommand(12, 12),
                ),
            )
            assertNull(controller.imeComposition.value)
            assertEquals("Hello worlds!", doc.currentView.text())
            assertEquals(13, controller.selection.value.focus.index)

            controller.close()
        }

        test("replaces composing word via DeleteSurroundingTextCommand and CommitTextCommand.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello  world") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(6)
            node.applyEditCommands(
                listOf(
                    SetComposingTextCommand("teh", 1),
                    DeleteSurroundingTextCommand(3, 0),
                    CommitTextCommand("the", 1),
                ),
            )

            assertNull(controller.imeComposition.value)
            assertEquals("Hello the world", doc.currentView.text())
            assertEquals(9, controller.selection.value.focus.index)

            controller.close()
        }

        test("converts code-point counts to UTF-16 lengths for surrogate-pair emoji.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hi 😀 there") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(5) // Right after "Hi 😀"
            node.applyEditCommands(listOf(DeleteSurroundingTextInCodePointsCommand(1, 0)))

            assertEquals("Hi  there", doc.currentView.text())
            assertEquals(3, controller.selection.value.focus.index)

            controller.close()
        }

        test("clears composing text on empty SetComposingTextCommand and honors newCursorPosition.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(6)
            node.applyEditCommands(listOf(SetComposingTextCommand("ab", 0)))
            val snapshot = controller.buildImeSnapshot()
            assertEquals("Hello abworld", snapshot.text)
            assertEquals(6, snapshot.selectionStart)
            assertEquals(6, snapshot.candidatesStart)
            assertEquals(8, snapshot.candidatesEnd)

            node.applyEditCommands(listOf(SetComposingTextCommand("", 1)))
            assertNull(controller.imeComposition.value)
            assertEquals("Hello world", doc.currentView.text())
            assertEquals(6, controller.selection.value.focus.index)

            controller.close()
        }

        test("resolves SetSelectionCommand in effective text coordinates during active composition.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(0)
            node.applyEditCommands(listOf(SetComposingTextCommand("Hey ", 1)))
            // Effective text is "Hey Hello world" (length 15); select "Hello" at 4..9
            node.applyEditCommands(listOf(SetSelectionCommand(4, 9)))

            assertNull(controller.imeComposition.value)
            assertEquals("Hey Hello world", doc.currentView.text())
            assertEquals(4, controller.selection.value.minIndex)
            assertEquals(9, controller.selection.value.maxIndex)

            node.applyEditCommands(
                listOf(
                    CommitTextCommand("Hi", 1),
                    FinishComposingTextCommand(),
                ),
            )
            assertEquals("Hey Hi world", doc.currentView.text())
            assertEquals(6, controller.selection.value.focus.index)

            controller.close()
        }

        test("inserts suggestion at new caret after user moves cursor while composing.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello ") }
            val controller = TextEditorController(document = doc)
            val node = EditorTextInputModifierNode(controller = controller, enabled = true)

            controller.setCollapsedCaret(0)
            node.applyEditCommands(listOf(SetComposingTextCommand("Say ", 1)))
            // User moves caret to end of committed "Say Hello "
            controller.setCollapsedCaret(10)
            node.applyEditCommands(listOf(CommitTextCommand("world", 1)))

            assertEquals("Say Hello world", doc.currentView.text())
            assertEquals(15, controller.selection.value.focus.index)

            controller.close()
        }
    }
}
