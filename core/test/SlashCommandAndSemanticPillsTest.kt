package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.SlashAction
import io.github.ptitjes.lava.core.editor.SlashCommandCatalog
import io.github.ptitjes.lava.core.editor.SlashMenuItem
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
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
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private class SlashDocRepository(
    initialText: String = "",
) : DocumentRepository {
    var insertCount = 0
    var deleteCount = 0

    private val _docState = MutableStateFlow(
        DocumentState(
            docId = "Ticket10.md",
            rootId = "root-t10",
            title = "Ticket10.md",
            text = initialText,
            isLoaded = true,
            canUndo = false,
            canRedo = false,
        )
    )

    private val _presenceState = MutableStateFlow(
        PresenceState(
            docId = "Ticket10.md",
            localPeerId = "peer-t10",
            remoteCarets = emptyList(),
        )
    )

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> = _docState.asStateFlow()
    override fun observePresence(docId: String): StateFlow<PresenceState> = _presenceState.asStateFlow()
    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> = _presenceState.asStateFlow()

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String) {
        insertCount++
        val current = _docState.value.text
        val clamped = offset.coerceIn(0, current.length)
        val newText = current.substring(0, clamped) + text + current.substring(clamped)
        _docState.value = _docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int) {
        deleteCount++
        val current = _docState.value.text
        val start = offset.coerceIn(0, current.length)
        val end = (start + length).coerceIn(start, current.length)
        val newText = current.substring(0, start) + current.substring(end)
        _docState.value = _docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun undo(rootId: String, docId: String): Boolean = true
    override suspend fun redo(rootId: String, docId: String): Boolean = true
    override suspend fun saveDocument(rootId: String, docId: String) {}
    override suspend fun updateLocalCaret(docId: String, offset: Int, selectionStart: Int?, selectionEnd: Int?) {}

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        throw UnsupportedOperationException("Not needed in test")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val SlashCommandAndSemanticPillsTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Slash Command Palette & Fuzzy Search") {
        test("SlashCommandCatalog provides comprehensive commands and fuzzy filtering.") {
            val allItems = SlashCommandCatalog.defaultItems
            assertTrue(allItems.any { it.id == "h1" && it.title == "Heading 1" })
            assertTrue(allItems.any { it.id == "table" && it.title == "Table" })
            assertTrue(allItems.any { it.id == "subject" && it.category == "Linked Data" })

            val hResults = SlashCommandCatalog.filter("h2")
            assertEquals(1, hResults.size)
            assertEquals("h2", hResults.first().id)

            val fuzzyResults = SlashCommandCatalog.filter("call")
            assertTrue(fuzzyResults.any { it.id == "callout-note" })
            assertTrue(fuzzyResults.any { it.id == "callout-warning" })

            val ldResults = SlashCommandCatalog.filter("pred")
            assertTrue(ldResults.any { it.id == "predicate" })
        }

        test("typing '/' at block start opens fuzzy-searchable slash menu.") {
            val repo = SlashDocRepository(initialText = "")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t10", "Ticket10.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(offset = 0, text = "/"))
                waitUntil { stateFlow.value.text == "/" }

                val slashMenu = stateFlow.value.slashMenu
                assertNotNull(slashMenu)
                assertEquals("", slashMenu.query)
                assertTrue(slashMenu.items.isNotEmpty())

                // Type 'h3' to filter
                stateFlow.value.eventSink(DocumentEditorUiEvent.UpdateSlashQuery("h3"))
                waitUntil { stateFlow.value.slashMenu?.query == "h3" }

                val filtered = stateFlow.value.slashMenu?.items
                assertNotNull(filtered)
                assertEquals(1, filtered.size)
                assertEquals("h3", filtered.first().id)

                // Execute selected item
                stateFlow.value.eventSink(DocumentEditorUiEvent.ExecuteSelectedSlashItem)
                waitUntil { stateFlow.value.slashMenu == null && stateFlow.value.blocks.firstOrNull()?.type == BlockType.Heading(3) }

                // The block should now be Heading(3) and the '/h3' text removed
                val activeBlock = stateFlow.value.blocks.first()
                assertEquals(BlockType.Heading(3), activeBlock.type)
                assertEquals("", activeBlock.text)
            } finally {
                scope.cancel()
            }
        }

        test("typing '/' at word boundary opens slash menu, while mid-word typing does not.") {
            val repo = SlashDocRepository(initialText = "Hello ")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t10", "Ticket10.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                // Type '/' after space (word boundary)
                stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(offset = 6, text = "/"))
                waitUntil { stateFlow.value.slashMenu != null }
                assertNotNull(stateFlow.value.slashMenu)

                // Close menu
                stateFlow.value.eventSink(DocumentEditorUiEvent.CloseSlashMenu)
                waitUntil { stateFlow.value.slashMenu == null }
                assertNull(stateFlow.value.slashMenu)

                // Now simulate text "foo" and insert '/' in the middle "fo/o"
                repo.insertText("root-t10", "Ticket10.md", 0, "foo")
                // offset 2 is inside "fo|o"
                stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(offset = 2, text = "/"))
                delay(50)
                assertNull(stateFlow.value.slashMenu)
            } finally {
                scope.cancel()
            }
        }

        test("navigating slash menu selection and converting block to Table.") {
            val repo = SlashDocRepository(initialText = "")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t10", "Ticket10.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(offset = 0, text = "/"))
                waitUntil { stateFlow.value.slashMenu != null }

                stateFlow.value.eventSink(DocumentEditorUiEvent.MoveSlashSelection(delta = 2))
                waitUntil { stateFlow.value.slashMenu?.selectedIndex == 2 }

                // Filter for table
                stateFlow.value.eventSink(DocumentEditorUiEvent.UpdateSlashQuery("table"))
                waitUntil { stateFlow.value.slashMenu?.query == "table" }
                val items = stateFlow.value.slashMenu?.items
                assertNotNull(items)
                assertEquals(1, items.size)
                assertEquals("table", items.first().id)

                stateFlow.value.eventSink(DocumentEditorUiEvent.ExecuteSelectedSlashItem)
                waitUntil { stateFlow.value.slashMenu == null && stateFlow.value.blocks.firstOrNull()?.type is BlockType.Table }

                val block = stateFlow.value.blocks.first()
                assertTrue(block.type is BlockType.Table)
            } finally {
                scope.cancel()
            }
        }
    }

    testSuite("Linked Data Semantic Pills & Quad Inspection") {
        test("semantic spans enforce ExpandBehavior.None and render distinct pill styles.") {
            val subjectSpan = EditorSpan("span-s", start = 0, end = 5, style = SpanStyleType.Subject("lava:entity/Alice"))
            val predicateSpan = EditorSpan("span-p", start = 6, end = 11, style = SpanStyleType.Predicate("lava:entity/Alice", "foaf:knows"))
            val classSpan = EditorSpan("span-c", start = 12, end = 18, style = SpanStyleType.ClassAnnotation("schema:Person"))

            assertEquals(ExpandBehavior.None, subjectSpan.expand)
            assertEquals(ExpandBehavior.None, predicateSpan.expand)
            assertEquals(ExpandBehavior.None, classSpan.expand)

            val boldSpan = EditorSpan("span-b", start = 0, end = 5, style = SpanStyleType.Bold)
            assertEquals(ExpandBehavior.Both, boldSpan.expand)
        }

        test("clicking semantic pill opens anchored quad inspector popover with live RDF quads preview.") {
            val repo = SlashDocRepository(initialText = "Alice knows Bob")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t10", "Ticket10.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                // Apply Subject semantic pill on "Alice" (0..5)
                stateFlow.value.eventSink(DocumentEditorUiEvent.ApplyFormat(start = 0, end = 5, style = SpanStyleType.Subject("http://example.org/Alice")))
                waitUntil { stateFlow.value.spans.isNotEmpty() }

                val spanId = stateFlow.value.spans.first().spanId

                // Inspect Quad
                stateFlow.value.eventSink(DocumentEditorUiEvent.InspectQuad(spanId))
                waitUntil { stateFlow.value.quadInspector != null }

                val inspector = stateFlow.value.quadInspector
                assertNotNull(inspector)
                assertEquals(spanId, inspector.spanId)
                assertEquals("Alice", inspector.textCarrier)
                assertEquals("Ticket10.md", inspector.docId)

                // Emitted quads check
                assertTrue(inspector.emittedQuads.isNotEmpty())
                val typeQuad = inspector.emittedQuads.firstOrNull { it.predicate.contains("type") }
                assertNotNull(typeQuad)
                assertEquals("http://example.org/Alice", typeQuad.subject)
                assertEquals("Ticket10.md", typeQuad.graph)

                val labelQuad = inspector.emittedQuads.firstOrNull { it.predicate.contains("label") }
                assertNotNull(labelQuad)
                assertEquals("Alice", labelQuad.obj)

                // Update Quad IRI
                stateFlow.value.eventSink(DocumentEditorUiEvent.UpdateQuadSpan(spanId, SpanStyleType.Subject("http://example.org/AliceV2")))
                waitUntil { (stateFlow.value.quadInspector?.style as? SpanStyleType.Subject)?.iri == "http://example.org/AliceV2" }

                // Close Inspector
                stateFlow.value.eventSink(DocumentEditorUiEvent.CloseQuadInspector)
                waitUntil { stateFlow.value.quadInspector == null }
                assertNull(stateFlow.value.quadInspector)
            } finally {
                scope.cancel()
            }
        }
    }

    testSuite("Automatic Carrier Tombstoning on Deletion") {
        test("deleting all characters inside an annotated entity automatically tombstones the carrier and emits zero RDF quads.") {
            val repo = SlashDocRepository(initialText = "Hello Alice World")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t10", "Ticket10.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                // Apply semantic Subject pill on "Alice" (start 6, end 11)
                stateFlow.value.eventSink(DocumentEditorUiEvent.ApplyFormat(start = 6, end = 11, style = SpanStyleType.Subject("lava:entity/Alice")))
                waitUntil { stateFlow.value.spans.size == 1 }

                val spanId = stateFlow.value.spans.first().spanId

                // Open Quad Inspector on Alice
                stateFlow.value.eventSink(DocumentEditorUiEvent.InspectQuad(spanId))
                waitUntil { stateFlow.value.quadInspector != null }
                assertEquals(2, stateFlow.value.quadInspector?.emittedQuads?.size)

                // Delete all characters of "Alice" (offset 6, length 5)
                stateFlow.value.eventSink(DocumentEditorUiEvent.DeleteText(offset = 6, length = 5))
                waitUntil { stateFlow.value.spans.isEmpty() }

                // Carrier is completely tombstoned: 0 spans in editor state
                assertEquals(0, stateFlow.value.spans.size)
                // Inspector is automatically closed or cleared
                assertNull(stateFlow.value.quadInspector)

                // Re-verifying text and deletion
                assertEquals("Hello  World", stateFlow.value.text)
            } finally {
                scope.cancel()
            }
        }

        test("deleting carrier character-by-character via Backspace drops the span upon reaching zero length.") {
            val repo = SlashDocRepository(initialText = "X")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-t10", "Ticket10.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            try {
                val stateFlow = presenter.present(scope)
                waitUntil { stateFlow.value.isLoaded }

                stateFlow.value.eventSink(DocumentEditorUiEvent.ApplyFormat(start = 0, end = 1, style = SpanStyleType.ClassAnnotation("schema:Thing")))
                waitUntil { stateFlow.value.spans.isNotEmpty() }
                assertEquals(1, stateFlow.value.spans.size)

                // Backspace the only character 'X' at offset 1
                stateFlow.value.eventSink(DocumentEditorUiEvent.HandleBackspace(offset = 1))
                waitUntil { stateFlow.value.text.isEmpty() }

                // Span carrier is tombstoned and dropped
                assertEquals(0, stateFlow.value.spans.size)
            } finally {
                scope.cancel()
            }
        }
    }
}
