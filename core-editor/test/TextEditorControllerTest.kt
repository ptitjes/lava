package io.github.ptitjes.lava.core.editor
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.text.TextEditor

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.LinkPopoverState
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val TextEditorControllerTest by testSuite {

    testSuite("TextEditorController editing, navigation, selection, and mode gating") {
        test("handles character typing, Enter block split, Backspace/Delete, Undo/Redo, and Select All.") {
            val doc = Text(replicaId = "peer-a")
            val controller = TextEditorController(document = doc)

            assertEquals(EditorMode.Edit, controller.mode.value)
            assertEquals(0, controller.selection.value.focus.index)
            assertTrue(controller.selection.value.isCollapsed)

            // Type "Hello"
            controller.typeText("Hello")
            assertEquals("Hello", controller.rope.value.text())
            assertEquals(5, controller.selection.value.focus.index)

            // Press Enter -> splits into 2 blocks
            controller.insertNewline()
            assertEquals("Hello\n", controller.rope.value.text())
            assertEquals(2, controller.rope.value.blockCount)
            assertEquals(6, controller.selection.value.focus.index)
            assertNull(controller.selection.value.preferredX)

            // Type "World"
            controller.typeText("World")
            assertEquals("Hello\nWorld", controller.rope.value.text())
            assertEquals(11, controller.selection.value.focus.index)

            // Move left to beginning of "World" (index 6) and press Backspace -> joins blocks!
            controller.moveLineStart(extendSelection = false)
            assertEquals(6, controller.selection.value.focus.index)
            controller.deleteBackward()
            assertEquals("HelloWorld", controller.rope.value.text())
            assertEquals(1, controller.rope.value.blockCount)
            assertEquals(5, controller.selection.value.focus.index)

            // Undo restores the newline split
            assertTrue(controller.undo())
            assertEquals("Hello\nWorld", controller.rope.value.text())
            assertEquals(2, controller.rope.value.blockCount)

            // Redo re-applies the join
            assertTrue(controller.redo())
            assertEquals("HelloWorld", controller.rope.value.text())

            // Select All and Cut
            controller.selectAll()
            assertEquals(0..<10, controller.selection.value.range)
            val cutText = controller.cutSelection()
            assertEquals("HelloWorld", cutText)
            assertEquals("", controller.rope.value.text())
            assertEquals(0, controller.selection.value.focus.index)

            // Paste with CRLF normalization
            controller.pastePlainText("Line 1\r\nLine 2\rLine 3")
            assertEquals("Line 1\nLine 2\nLine 3", controller.rope.value.text())
            assertEquals(3, controller.rope.value.blockCount)

            controller.close()
        }

        test("buffers local IME composition without mutating CRDT until commit, and re-anchors across remote edits.") {
            val peerA = Text(replicaId = "peer-a")
            val peerB = Text(replicaId = "peer-b")
            peerA.edit(coalesce = false) { insert(0, "Hello World") }
            peerB.piece(peerA.currentState)

            val controllerB = TextEditorController(document = peerB)
            controllerB.setCollapsedCaret(6) // Before "World"

            // Start IME composition "nihon" at index 6
            controllerB.setImeComposingText("nihon")
            val ime1 = controllerB.imeComposition.value
            assertNotNull(ime1)
            assertEquals(BlockId.HEAD, ime1.blockId)
            assertEquals(6, ime1.offsetInBlock)
            assertEquals("nihon", ime1.composingText)
            // Underlying CRDT rope is untouched!
            assertEquals("Hello World", peerB.currentView.text())

            // Peer A concurrently inserts "Dear " at index 0 and merges into Peer B
            peerA.edit(coalesce = false) { insert(0, "Dear ") }
            peerB.piece(peerA.currentState)
            controllerB.syncWithDocument()

            // Both the selection caret and the active IME composition re-anchor to index 11!
            assertEquals(11, controllerB.selection.value.focus.index)
            val ime2 = controllerB.imeComposition.value
            assertNotNull(ime2)
            assertEquals(11, ime2.offsetInBlock)
            assertEquals("nihon", ime2.composingText)

            // Commit IME composition "日本 "
            controllerB.commitImeText("日本 ")
            assertNull(controllerB.imeComposition.value)
            assertEquals("Dear Hello 日本 World", peerB.currentView.text())
            assertEquals(14, controllerB.selection.value.focus.index)

            controllerB.close()
        }

        test("honors newCursorPosition when committing IME text.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)

            controller.setCollapsedCaret(6)
            controller.commitImeText("()", newCursorPosition = 0)
            assertEquals("Hello ()world", doc.currentView.text())
            assertEquals(6, controller.selection.value.focus.index)

            controller.setCollapsedCaret(6)
            controller.commitImeText("ab", newCursorPosition = 2)
            assertEquals("Hello ab()world", doc.currentView.text())
            assertEquals(9, controller.selection.value.focus.index)

            controller.setCollapsedCaret(6)
            controller.commitImeText("x", newCursorPosition = -1)
            assertEquals("Hello xab()world", doc.currentView.text())
            assertEquals(5, controller.selection.value.focus.index)

            controller.close()
        }

        test("commits active IME composition when caret moves so subsequent commits land at the new caret.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Hello world") }
            val controller = TextEditorController(document = doc)

            controller.setCollapsedCaret(0)
            controller.setImeComposingText("Start ")
            assertNotNull(controller.imeComposition.value)

            // Moving caret elsewhere commits the composing text and clears imeComposition
            controller.setCollapsedCaret(17)
            assertNull(controller.imeComposition.value)
            assertEquals("Start Hello world", doc.currentView.text())
            assertEquals(17, controller.selection.value.focus.index)

            // Subsequent commit inserts at the new caret position, not stale index 0
            controller.commitImeText("!")
            assertEquals("Start Hello world!", doc.currentView.text())
            assertEquals(18, controller.selection.value.focus.index)

            controller.close()
        }

        test("deletes surrounding text against effective text including active IME composition.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Say ") }
            val controller = TextEditorController(document = doc)

            controller.setCollapsedCaret(4)
            controller.setImeComposingText("helo")
            controller.deleteSurroundingText(beforeLength = 4, afterLength = 0)
            assertNull(controller.imeComposition.value)
            assertEquals("Say ", doc.currentView.text())
            assertEquals(4, controller.selection.value.focus.index)

            controller.commitImeText("hello")
            assertEquals("Say hello", doc.currentView.text())
            assertEquals(9, controller.selection.value.focus.index)

            // Cursor positioned before composing text deletes before the composing anchor
            controller.setImeComposingText("world", compositionSelection = 0..0)
            controller.deleteSurroundingText(beforeLength = 1, afterLength = 0)
            assertEquals("Say hellworld", doc.currentView.text())
            assertEquals(8, controller.selection.value.focus.index)

            controller.close()
        }

        test("navigates horizontally and vertically across blocks with preferredX memory.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "0123456789\nAB\n0123456789")
            }
            val controller = TextEditorController(document = doc)

            // Place caret at column 7 of line 0 (index 7)
            controller.setCollapsedCaret(7)
            assertEquals(7, controller.selection.value.focus.index)
            assertNull(controller.selection.value.preferredX)

            // Move Down -> line 1 ("AB") only has length 2, so caret clamps to end of line 1 (index 13),
            // while preferredX remembers column 7 (7f)!
            controller.moveVertical(direction = 1, extendSelection = false)
            assertEquals(13, controller.selection.value.focus.index)
            assertNotNull(controller.selection.value.preferredX)

            // Move Down again -> line 2 ("0123456789") restores column 7 using preferredX (index 14 + 7 = 21)!
            controller.moveVertical(direction = 1, extendSelection = false)
            assertEquals(21, controller.selection.value.focus.index)

            // Horizontal move clears preferredX
            controller.moveHorizontal(delta = -1, extendSelection = false)
            assertEquals(20, controller.selection.value.focus.index)
            assertNull(controller.selection.value.preferredX)

            // Word navigation
            val wordDoc = Text(replicaId = "peer-a")
            wordDoc.edit(coalesce = false) { insert(0, "Alpha Beta Gamma") }
            val wordCtrl = TextEditorController(document = wordDoc)
            wordCtrl.setCollapsedCaret(0)
            wordCtrl.moveByWord(direction = 1, extendSelection = false)
            assertEquals(5, wordCtrl.selection.value.focus.index)
            wordCtrl.moveByWord(direction = 1, extendSelection = true)
            assertEquals(5..<10, wordCtrl.selection.value.range)

            // Word selection and word range resolution
            assertEquals(0..4, wordCtrl.resolveWordRangeAt(2))
            assertEquals(6..9, wordCtrl.resolveWordRangeAt(7))
            assertEquals(11..15, wordCtrl.resolveWordRangeAt(13))
            wordCtrl.selectWordAt(7)
            assertEquals(6..<10, wordCtrl.selection.value.range)

            controller.close()
            wordCtrl.close()
        }

        test("maintains horizontal position and does not jump to document boundaries when moving vertically past top or bottom.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "0123456789\nLine Two\n0123456789")
            }
            val controller = TextEditorController(document = doc)

            // 1. Move Up from line 0
            controller.setCollapsedCaret(5)
            assertEquals(5, controller.selection.value.focus.index)
            controller.moveVertical(direction = -1, extendSelection = false)
            // Caret must remain at index 5 and not jump to index 0!
            assertEquals(5, controller.selection.value.focus.index)

            // Shift+Up from line 0 must keep selection focus at index 5
            controller.moveVertical(direction = -1, extendSelection = true)
            assertEquals(5, controller.selection.value.focus.index)

            // 2. Move Down from last line (line 2 starts at index 20, index 25 is column 5)
            controller.setCollapsedCaret(25)
            assertEquals(25, controller.selection.value.focus.index)
            controller.moveVertical(direction = 1, extendSelection = false)
            // Caret must remain at index 25 and not jump to rope.length (30)!
            assertEquals(25, controller.selection.value.focus.index)

            // Shift+Down from last line must keep selection focus at index 25
            controller.moveVertical(direction = 1, extendSelection = true)
            assertEquals(25, controller.selection.value.focus.index)

            controller.close()
        }

        test("typing fast does not insert letters at the left of the cursor.") {
            val doc = MdLdRichText(replicaId = "peer-a")
            val controller = io.github.ptitjes.lava.core.editor.controller.MdLdEditorController(document = doc)

            val expected = StringBuilder()
            val sample = "The quick brown fox jumps over the lazy dog. "
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                repeat(20) {
                    for (ch in sample) {
                        controller.typeText(ch.toString())
                        expected.append(ch)
                        // Busy-wait briefly to simulate real key event cadence on UI thread while Dispatchers.Default runs
                        val start = kotlin.time.TimeSource.Monotonic.markNow()
                        while (start.elapsedNow().inWholeMicroseconds < 20) {
                            // spin
                        }
                    }
                }
            }
            kotlinx.coroutines.delay(50)
            assertEquals(expected.toString(), controller.rope.value.text())
            assertEquals(expected.length, controller.selection.value.focus.index)

            controller.close()
        }

        test("enforces EditorMode.View read-only gating and ActiveEditorOverlay mutual exclusion.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) { insert(0, "Read only text") }
            val controller = TextEditorController(document = doc)

            controller.setMode(EditorMode.View)
            assertEquals(EditorMode.View, controller.mode.value)

            // Mutating operations are ignored in View mode
            controller.typeText("X")
            controller.deleteBackward()
            controller.deleteForward()
            controller.insertNewline()
            controller.pastePlainText("Pasted")
            assertNull(controller.cutSelection())
            assertEquals("Read only text", doc.currentView.text())

            // Selection and Copy remain active in View mode
            controller.selectAll()
            assertEquals(0..<14, controller.selection.value.range)
            assertEquals("Read only text", controller.copySelection())

            // Overlay mutual exclusion
            controller.setMode(EditorMode.Edit)
            controller.showInlineActionBar()
            assertTrue(controller.activeOverlay.value is ActiveEditorOverlay.InlineActionBar)

            val linkState = LinkPopoverState(
                range = 0..<4,
                spanId = null,
                carrierText = "Read",
                url = "https://example.org",
            )
            controller.openOverlay(ActiveEditorOverlay.LinkPopover(linkState))
            assertTrue(controller.activeOverlay.value is ActiveEditorOverlay.LinkPopover)

            // Switching to View mode closes edit popovers
            controller.setMode(EditorMode.View)
            assertEquals(ActiveEditorOverlay.None, controller.activeOverlay.value)

            controller.close()
        }

        test("wraps active selection when typing quote or bracket separators and keeps inner text selected.") {
            val cases = listOf(
                "'" to ("'World'" to "'"),
                "\"" to ("\"World\"" to "\""),
                "`" to ("`World`" to "`"),
                "(" to ("(World)" to "("),
                "[" to ("[World]" to "["),
                "{" to ("{World}" to "{"),
            )

            for ((separator, expectedPair) in cases) {
                val (expectedWrapped, _) = expectedPair
                val doc = Text(replicaId = "peer-a")
                doc.edit(coalesce = false) { insert(0, "Hello World!") }
                val controller = TextEditorController(document = doc)

                controller.setSelection(anchorIndex = 6, focusIndex = 11)
                controller.typeText(separator)

                assertEquals("Hello $expectedWrapped!", controller.rope.value.text())
                assertEquals(7..<12, controller.selection.value.range)
                assertEquals(7, controller.selection.value.anchor.index)
                assertEquals(12, controller.selection.value.focus.index)

                // Single undo reverts both separators atomically
                assertTrue(controller.undo())
                assertEquals("Hello World!", controller.rope.value.text())

                controller.close()
            }

            // Backward selection keeps anchor/focus direction shifted by +1
            val backwardDoc = Text(replicaId = "peer-a")
            backwardDoc.edit(coalesce = false) { insert(0, "Hello World!") }
            val backwardController = TextEditorController(document = backwardDoc)
            backwardController.setSelection(anchorIndex = 11, focusIndex = 6)
            backwardController.typeText("(")
            assertEquals("Hello (World)!", backwardController.rope.value.text())
            assertEquals(12, backwardController.selection.value.anchor.index)
            assertEquals(7, backwardController.selection.value.focus.index)
            backwardController.close()

            // Collapsed caret still inserts only the single character
            val collapsedDoc = Text(replicaId = "peer-a")
            collapsedDoc.edit(coalesce = false) { insert(0, "Hello") }
            val collapsedController = TextEditorController(document = collapsedDoc)
            collapsedController.setCollapsedCaret(5)
            collapsedController.typeText("(")
            assertEquals("Hello(", collapsedController.rope.value.text())
            assertEquals(6, collapsedController.selection.value.focus.index)
            collapsedController.close()
        }

        test("wraps active selection when committing quote or bracket separators via IME.") {
            val cases = listOf(
                "'" to "'World'",
                "\"" to "\"World\"",
                "`" to "`World`",
                "(" to "(World)",
                "[" to "[World]",
                "{" to "{World}",
            )

            for ((separator, expectedWrapped) in cases) {
                val doc = Text(replicaId = "peer-a")
                doc.edit(coalesce = false) { insert(0, "Hello World!") }
                val controller = TextEditorController(document = doc)

                controller.setSelection(anchorIndex = 6, focusIndex = 11)
                controller.commitImeText(separator)

                assertEquals("Hello $expectedWrapped!", controller.rope.value.text())
                assertEquals(7..<12, controller.selection.value.range)
                assertEquals(7, controller.selection.value.anchor.index)
                assertEquals(12, controller.selection.value.focus.index)

                assertTrue(controller.undo())
                assertEquals("Hello World!", controller.rope.value.text())

                controller.close()
            }

            // Backward selection keeps anchor/focus direction shifted by +1
            val backwardDoc = Text(replicaId = "peer-a")
            backwardDoc.edit(coalesce = false) { insert(0, "Hello World!") }
            val backwardController = TextEditorController(document = backwardDoc)
            backwardController.setSelection(anchorIndex = 11, focusIndex = 6)
            backwardController.commitImeText("(")
            assertEquals("Hello (World)!", backwardController.rope.value.text())
            assertEquals(12, backwardController.selection.value.anchor.index)
            assertEquals(7, backwardController.selection.value.focus.index)
            backwardController.close()

            // Collapsed caret still inserts only the single character
            val collapsedDoc = Text(replicaId = "peer-a")
            collapsedDoc.edit(coalesce = false) { insert(0, "Hello") }
            val collapsedController = TextEditorController(document = collapsedDoc)
            collapsedController.setCollapsedCaret(5)
            collapsedController.commitImeText("(")
            assertEquals("Hello(", collapsedController.rope.value.text())
            assertEquals(6, collapsedController.selection.value.focus.index)
            collapsedController.close()
        }
    }
}
