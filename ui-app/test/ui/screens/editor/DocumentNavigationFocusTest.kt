package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.editor.MdEditorView
import io.github.ptitjes.lava.ui.editor.MdLdEditorView
import io.github.ptitjes.lava.ui.editor.TextEditorView
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.grid.EditorPaneView
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val DocumentNavigationFocusTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Editor Pane Tab Navigation") {
        composeUiTest("switching to plain text tab focuses editor canvas for immediate typing") {
            val doc1 = Text(replicaId = "peer-a")
            val doc2 = Text(replicaId = "peer-a")
            val ctrl1 = TextEditorController(document = doc1)
            val ctrl2 = TextEditorController(document = doc2)

            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Document 1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Document 2")

            var currentLeaf by mutableStateOf(
                PaneNode.Leaf(
                    id = "leaf-1",
                    tabs = listOf(tab1, tab2),
                    activeTabId = "tab-1",
                )
            )

            
            try {
                setContent {
                    LavaTheme {
                        EditorPaneView(
                            leaf = currentLeaf,
                            draggedTab = null,
                            hoveredLeafId = null,
                            draggedTabQuadrant = null,
                            eventSink = { event ->
                                when (event) {
                                    is EditorGridScreen.Event.SelectTab -> {
                                        currentLeaf = currentLeaf.copy(activeTabId = event.tabId)
                                    }
                                    else -> {}
                                }
                            },
                            editorContent = { tab ->
                                when (tab.docId.value) {
                                    "doc-1" -> TextEditorView(controller = ctrl1)
                                    "doc-2" -> TextEditorView(controller = ctrl2)
                                }
                            },
                        )
                    }
                }

                waitForIdle()

                // Tab 1 is initially active and focused -> type 'X'
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.X)
                    keyUp(Key.X)
                }
                waitForIdle()
                assertEquals("x", doc1.view.value.text().lowercase())
                assertEquals("", doc2.view.value.text())

                // Click Tab 2 in the tab bar
                onNodeWithText("Document 2").performClick()
                waitForIdle()

                // Tab 2 should automatically receive focus without clicking editor viewport -> type 'Y'
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.Y)
                    keyUp(Key.Y)
                }
                waitForIdle()
                assertEquals("y", doc2.view.value.text().lowercase())
                assertEquals("x", doc1.view.value.text().lowercase())

                // Switch back to Tab 1 in the tab bar
                onNodeWithText("Document 1").performClick()
                waitForIdle()

                // Tab 1 should automatically receive focus without clicking editor viewport -> type 'Z'
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.Z)
                    keyUp(Key.Z)
                }
                waitForIdle()
                assertEquals("xz", doc1.view.value.text().lowercase())
                assertEquals("y", doc2.view.value.text().lowercase())
            
            } finally {
                ctrl1.close()
            ctrl2.close()
            }
        }

        composeUiTest("switching to markdown tab focuses editor canvas for immediate typing") {
            val doc1 = MarkdownCodec.parse("peer-a", "Doc One")
            val doc2 = MarkdownCodec.parse("peer-a", "Doc Two")
            val ctrl1 = MdEditorController(document = doc1)
            val ctrl2 = MdEditorController(document = doc2)

            val tab1 = EditorTab(id = "tab-md-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Markdown 1")
            val tab2 = EditorTab(id = "tab-md-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Markdown 2")

            var currentLeaf by mutableStateOf(
                PaneNode.Leaf(
                    id = "leaf-md",
                    tabs = listOf(tab1, tab2),
                    activeTabId = "tab-md-1",
                )
            )

            
            try {
                setContent {
                    LavaTheme {
                        EditorPaneView(
                            leaf = currentLeaf,
                            draggedTab = null,
                            hoveredLeafId = null,
                            draggedTabQuadrant = null,
                            eventSink = { event ->
                                when (event) {
                                    is EditorGridScreen.Event.SelectTab -> {
                                        currentLeaf = currentLeaf.copy(activeTabId = event.tabId)
                                    }
                                    else -> {}
                                }
                            },
                            editorContent = { tab ->
                                when (tab.docId.value) {
                                    "doc-1" -> MdEditorView(controller = ctrl1)
                                    "doc-2" -> MdEditorView(controller = ctrl2)
                                }
                            },
                        )
                    }
                }

                waitForIdle()

                // Tab 1 is initially active and focused -> type 'A'
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.A)
                    keyUp(Key.A)
                }
                waitForIdle()
                assertTrue(ctrl1.rope.value.text().contains("a", ignoreCase = true))

                // Click Tab 2 in the tab bar
                onNodeWithText("Markdown 2").performClick()
                waitForIdle()

                // Tab 2 should automatically receive focus without clicking editor viewport -> type 'B'
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.B)
                    keyUp(Key.B)
                }
                waitForIdle()
                assertTrue(ctrl2.rope.value.text().contains("b", ignoreCase = true))
            
            } finally {
                ctrl1.close()
            ctrl2.close()
            }
        }

        composeUiTest("switching to semantic MD-LD tab focuses editor canvas for immediate typing") {
            val doc1 = MDLDCodec.parse("peer-a", "Semantic One")
            val doc2 = MDLDCodec.parse("peer-a", "Semantic Two")
            val ctrl1 = MdLdEditorController(document = doc1, docId = "doc-1")
            val ctrl2 = MdLdEditorController(document = doc2, docId = "doc-2")

            val tab1 = EditorTab(id = "tab-ld-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Semantic 1")
            val tab2 = EditorTab(id = "tab-ld-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Semantic 2")

            var currentLeaf by mutableStateOf(
                PaneNode.Leaf(
                    id = "leaf-ld",
                    tabs = listOf(tab1, tab2),
                    activeTabId = "tab-ld-1",
                )
            )

            
            try {
                setContent {
                    LavaTheme {
                        EditorPaneView(
                            leaf = currentLeaf,
                            draggedTab = null,
                            hoveredLeafId = null,
                            draggedTabQuadrant = null,
                            eventSink = { event ->
                                when (event) {
                                    is EditorGridScreen.Event.SelectTab -> {
                                        currentLeaf = currentLeaf.copy(activeTabId = event.tabId)
                                    }
                                    else -> {}
                                }
                            },
                            editorContent = { tab ->
                                when (tab.docId.value) {
                                    "doc-1" -> MdLdEditorView(controller = ctrl1)
                                    "doc-2" -> MdLdEditorView(controller = ctrl2)
                                }
                            },
                        )
                    }
                }

                waitForIdle()

                // Tab 1 is initially active and focused -> type 'A'
                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.A)
                    keyUp(Key.A)
                }
                waitForIdle()
                assertTrue(ctrl1.rope.value.text().contains("a", ignoreCase = true))

                // Click Tab 2 in the tab bar
                onNodeWithText("Semantic 2").performClick()
                waitForIdle()

                // Tab 2 should automatically receive focus without clicking editor viewport -> type 'B'
                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.B)
                    keyUp(Key.B)
                }
                waitForIdle()
                assertTrue(ctrl2.rope.value.text().contains("b", ignoreCase = true))
            
            } finally {
                ctrl1.close()
            ctrl2.close()
            }
        }
    }

    testSuite("Navigation Reveal Focus") {
        composeUiTest("reveal request on existing document restores focus to editor canvas") {
            val doc = MarkdownCodec.parse("peer-a", "# Section 1\n\nContent")
            val ctrl = MdEditorController(document = doc)
            val firstBlockId = ctrl.rope.value.blocks.first().id

            
            try {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }

                waitForIdle()

                // Trigger a navigation reveal (as triggered by omnisearch or heading jump)
                ctrl.revealHeading(firstBlockId)
                waitForIdle()

                // Type immediately to verify focus
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.Z)
                    keyUp(Key.Z)
                }
                waitForIdle()

                assertTrue(ctrl.rope.value.text().contains("z", ignoreCase = true))
            
            } finally {
                ctrl.close()
            }
        }
    }

    testSuite("Vertical Arrow Boundary Navigation") {
        composeUiTest("pressing DirectionUp on first line and DirectionDown on last line preserves caret position in TextEditorView") {
            val doc = Text(replicaId = "peer-a").apply {
                edit { insert(0, "0123456789\nLine Two\n0123456789") }
            }
            val ctrl = TextEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        TextEditorView(controller = ctrl)
                    }
                }
                waitForIdle()

                // Set collapsed caret at index 5 of first line
                ctrl.setCollapsedCaret(5)
                assertEquals(5, ctrl.selection.value.focus.index)

                // Press Up on first line -> should remain at index 5
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionUp)
                    keyUp(Key.DirectionUp)
                }
                waitForIdle()
                assertEquals(5, ctrl.selection.value.focus.index)

                // Press Shift+Up on first line -> focus should remain at index 5
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.DirectionUp)
                    keyUp(Key.DirectionUp)
                    keyUp(Key.ShiftLeft)
                }
                waitForIdle()
                assertEquals(5, ctrl.selection.value.focus.index)

                // Set collapsed caret at index 25 (column 5 of last line)
                ctrl.setCollapsedCaret(25)
                assertEquals(25, ctrl.selection.value.focus.index)

                // Press Down on last line -> should remain at index 25
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                }
                waitForIdle()
                assertEquals(25, ctrl.selection.value.focus.index)

                // Press Shift+Down on last line -> focus should remain at index 25
                onNodeWithTag("text_editor_viewport").performKeyInput {
                    keyDown(Key.ShiftLeft)
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                    keyUp(Key.ShiftLeft)
                }
                waitForIdle()
                assertEquals(25, ctrl.selection.value.focus.index)
            
            } finally {
                ctrl.close()
            }
        }

        composeUiTest("pressing DirectionUp on first line and DirectionDown on last line preserves caret position in MdEditorView") {
            val doc = MarkdownCodec.parse("peer-a", "# Heading One\n\nSecond paragraph\n\nLast paragraph")
            val ctrl = MdEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        MdEditorView(controller = ctrl)
                    }
                }
                waitForIdle()

                // Set collapsed caret at index 5 of first block
                ctrl.setCollapsedCaret(5)
                assertEquals(5, ctrl.selection.value.focus.index)

                // Press Up on first line -> should remain at index 5
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionUp)
                    keyUp(Key.DirectionUp)
                }
                waitForIdle()
                assertEquals(5, ctrl.selection.value.focus.index)

                // Move to last block and place caret in the middle
                val lastBlock = ctrl.rope.value.blocks.last()
                val lastBlockMid = lastBlock.charRange.first + 4
                ctrl.setCollapsedCaret(lastBlockMid)
                assertEquals(lastBlockMid, ctrl.selection.value.focus.index)

                // Press Down on last block -> should remain at lastBlockMid
                onNodeWithTag("md_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                }
                waitForIdle()
                assertEquals(lastBlockMid, ctrl.selection.value.focus.index)
            
            } finally {
                ctrl.close()
            }
        }

        composeUiTest("pressing DirectionUp on first line and DirectionDown on last line preserves caret position in MdLdEditorView") {
            val doc = MDLDCodec.parse("peer-a", "First block\n\nSecond block\n\nThird block")
            val ctrl = MdLdEditorController(document = doc)

            
            try {
                setContent {
                    LavaTheme {
                        MdLdEditorView(controller = ctrl)
                    }
                }
                waitForIdle()

                // Set collapsed caret at index 5 of first block
                ctrl.setCollapsedCaret(5)
                assertEquals(5, ctrl.selection.value.focus.index)

                // Press Up on first line -> should remain at index 5
                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionUp)
                    keyUp(Key.DirectionUp)
                }
                waitForIdle()
                assertEquals(5, ctrl.selection.value.focus.index)

                // Move to last block and place caret in the middle
                val lastBlock = ctrl.rope.value.blocks.last()
                val lastBlockMid = lastBlock.charRange.first + 4
                ctrl.setCollapsedCaret(lastBlockMid)
                assertEquals(lastBlockMid, ctrl.selection.value.focus.index)

                // Press Down on last block -> should remain at lastBlockMid
                onNodeWithTag("mdld_editor_viewport").performKeyInput {
                    keyDown(Key.DirectionDown)
                    keyUp(Key.DirectionDown)
                }
                waitForIdle()
                assertEquals(lastBlockMid, ctrl.selection.value.focus.index)
            
            } finally {
                ctrl.close()
            }
        }
    }
}
