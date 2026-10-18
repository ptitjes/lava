package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.BreadcrumbKind
import io.github.ptitjes.lava.core.circuit.BreadcrumbSegment
import io.github.ptitjes.lava.core.circuit.BreadcrumbSibling
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.navigation.DocumentUrlHelper
import io.github.ptitjes.lava.core.navigation.NavPosition
import io.github.ptitjes.lava.core.navigation.NavigationHistoryManager
import io.github.ptitjes.lava.core.navigation.ParsedLavaUrl
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val FragmentDeepLinkingAndNavigationHistoryTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("3-Tier Fragment Resolution") {
        test("resolves Linked Data entity IRIs with priority 1 over heading slugs and sequence anchors.") {
            val richText = RichText<MDLDPayload>(replicaId = "peer-1")
            val text = "# Overview\nSome text with an entity Concept\n## Overview\n"
            text.forEachIndexed { idx, ch -> richText.insertChar(idx, ch) }

            richText.insertAnchorPair(
                spanId = "entity-span-1",
                startUnicode = 27,
                endUnicode = 34,
                payload = MDLDPayload(iri = "http://example.org/Concept", label = "Concept"),
                expand = ExpandBehavior.None,
            )

            // Resolve full IRI
            val resFull = FragmentResolver.resolve(richText, "http://example.org/Concept")
            assertNotNull(resFull)
            assertEquals(FragmentType.ENTITY_IRI, resFull.type)
            assertEquals("entity-span-1", resFull.spanId)

            // Resolve with leading #=
            val resPill = FragmentResolver.resolve(richText, "#=http://example.org/Concept")
            assertNotNull(resPill)
            assertEquals(FragmentType.ENTITY_IRI, resPill.type)

            // Resolve by entity last path segment
            val resSegment = FragmentResolver.resolve(richText, "Concept")
            assertNotNull(resSegment)
            assertEquals(FragmentType.ENTITY_IRI, resSegment.type)
        }

        test("resolves CommonMark heading slugs with duplicate disambiguation with priority 2.") {
            val richText = RichText<MDLDPayload>(replicaId = "peer-1")
            val content = "# Architecture\nIntroduction text\n## Architecture\nSecond section\n## Architecture\nThird section\n"
            content.forEachIndexed { idx, ch -> richText.insertChar(idx, ch) }

            // First heading -> architecture
            val resFirst = FragmentResolver.resolve(richText, "architecture")
            assertNotNull(resFirst)
            assertEquals(FragmentType.HEADING_SLUG, resFirst.type)
            assertEquals(0, resFirst.unicodePosition)
            assertEquals("Architecture", resFirst.label)

            // Second heading -> architecture-1
            val resSecond = FragmentResolver.resolve(richText, "architecture-1")
            assertNotNull(resSecond)
            assertEquals(FragmentType.HEADING_SLUG, resSecond.type)
            assertTrue(resSecond.unicodePosition > 0)
            assertEquals("Architecture", resSecond.label)

            // Third heading -> architecture-2
            val resThird = FragmentResolver.resolve(richText, "architecture-2")
            assertNotNull(resThird)
            assertEquals(FragmentType.HEADING_SLUG, resThird.type)
            assertTrue(resThird.unicodePosition > resSecond.unicodePosition)
        }

        test("resolves CRDT sequence anchor / span ID with priority 3 fallback.") {
            val richText = RichText<MDLDPayload>(replicaId = "peer-1")
            val content = "Plain paragraph without matching headings"
            content.forEachIndexed { idx, ch -> richText.insertChar(idx, ch) }

            richText.insertAnchorPair(
                spanId = "a:peer-1-42",
                startUnicode = 6,
                endUnicode = 15,
                payload = MDLDPayload(),
                expand = ExpandBehavior.None,
            )

            // Resolve with a: prefix
            val resAnchor = FragmentResolver.resolve(richText, "a:peer-1-42")
            assertNotNull(resAnchor)
            assertEquals(FragmentType.SPAN_ID, resAnchor.type)
            assertEquals("a:peer-1-42", resAnchor.spanId)

            // Resolve with #a: prefix
            val resAnchorHash = FragmentResolver.resolve(richText, "#a:peer-1-42")
            assertNotNull(resAnchorHash)
            assertEquals(FragmentType.SPAN_ID, resAnchorHash.type)
            assertEquals("a:peer-1-42", resAnchorHash.spanId)
        }
    }

    testSuite("Deep-Link Navigation & Target Focus Pulse in Circuit Presenter") {
        test("navigating to deep link centers target block and triggers focus pulse.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-1")
            engine.createRoot("Workspace", rootId = "root-1")
            val docRepo = LavaDocumentRepository(engine)

            val initialText = "# Header Section\nFirst paragraph.\n## Details Section\nDetailed content.\n"
            docRepo.insertText("root-1", "doc-1", 0, initialText)

            val screen = DocumentEditorScreen(rootId = "root-1", docId = "doc-1", initialFragment = "details-section")
            val presenter = DocumentEditorPresenter(repository = docRepo, screen = screen)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.isLoaded && stateFlow.value.blocks.isNotEmpty() }

            // Initial fragment jump triggered
            waitUntil { stateFlow.value.jumpTargetBlockId != null && stateFlow.value.focusPulseTimestamp > 0L }
            val targetBlockId = stateFlow.value.jumpTargetBlockId
            assertNotNull(targetBlockId)

            val targetBlock = stateFlow.value.blocks.find { it.id == targetBlockId }
            assertNotNull(targetBlock)
            assertEquals("Details Section", targetBlock.text)

            // Clear jump highlight
            stateFlow.value.eventSink(DocumentEditorUiEvent.ClearJumpHighlight)
            waitUntil { stateFlow.value.jumpTargetBlockId == null }

            // Navigate dynamically to another fragment
            val prevTimestamp = stateFlow.value.focusPulseTimestamp
            stateFlow.value.eventSink(DocumentEditorUiEvent.NavigateToFragment("header-section"))
            waitUntil { stateFlow.value.jumpTargetBlockId != null && stateFlow.value.focusPulseTimestamp >= prevTimestamp }

            val newTargetBlock = stateFlow.value.blocks.find { it.id == stateFlow.value.jumpTargetBlockId }
            assertNotNull(newTargetBlock)
            assertEquals("Header Section", newTargetBlock.text)

            scope.cancel()
            engine.close()
        }
    }

    testSuite("Quick-Copy Actions for Canonical URLs and Path Aliases") {
        test("builds and parses permanent Canonical URLs and human-readable Path Aliases.") {
            // Canonical URL
            val canon1 = DocumentUrlHelper.buildCanonicalUrl("doc-abc-123")
            assertEquals("lava:doc:doc-abc-123", canon1)

            val canon2 = DocumentUrlHelper.buildCanonicalUrl("doc-abc-123", "introduction")
            assertEquals("lava:doc:doc-abc-123#introduction", canon2)

            val parsedCanon = DocumentUrlHelper.parseUrl(canon2)
            assertTrue(parsedCanon is ParsedLavaUrl.Canonical)
            assertEquals("doc-abc-123", parsedCanon.docId)
            assertEquals("introduction", parsedCanon.fragment)

            // Path Alias
            val path1 = DocumentUrlHelper.buildPathAlias("Engineering", listOf("Architecture", "Overview"), "details", "user-1")
            assertEquals("lava:user-1/Engineering/Architecture/Overview#details", path1)

            val parsedPath = DocumentUrlHelper.parseUrl(path1)
            assertTrue(parsedPath is ParsedLavaUrl.PathAlias)
            assertEquals("user-1", parsedPath.userId)
            assertEquals("Engineering", parsedPath.rootName)
            assertEquals(listOf("Architecture", "Overview"), parsedPath.pathSegments)
            assertEquals("details", parsedPath.fragment)
        }

        test("WorkbenchPresenter handles CopyCanonicalUrl and CopyPathAlias events.") {
            val presenter = WorkbenchPresenter(WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            stateFlow.value.eventSink(WorkbenchUiEvent.CopyCanonicalUrl("doc-1", "intro"))
            waitUntil { stateFlow.value.lastCopiedUrl == "lava:doc:doc-1#intro" }
            assertTrue(stateFlow.value.statusText.contains("lava:doc:doc-1#intro"))

            stateFlow.value.eventSink(WorkbenchUiEvent.CopyPathAlias("root-1", "doc-1", "section-2"))
            waitUntil { stateFlow.value.lastCopiedUrl == "lava:root-1/doc-1#section-2" }
            assertTrue(stateFlow.value.statusText.contains("lava:root-1/doc-1#section-2"))

            scope.cancel()
        }
    }

    testSuite("Navigation History Stack & Coalescing Rules") {
        test("records distinct documents and traverses back/forward.") {
            val history = NavigationHistoryManager()

            assertFalse(history.canGoBack)
            assertFalse(history.canGoForward)

            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-1", blockIndex = 0, timestamp = 1000L))
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-2", blockIndex = 0, timestamp = 2000L))
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-3", blockIndex = 0, timestamp = 3000L))

            assertTrue(history.canGoBack)
            assertFalse(history.canGoForward)
            assertEquals("doc-3", history.currentPosition?.docId)

            // Back to doc-2
            val back1 = history.goBack()
            assertEquals("doc-2", back1?.docId)
            assertTrue(history.canGoBack)
            assertTrue(history.canGoForward)

            // Back to doc-1
            val back2 = history.goBack()
            assertEquals("doc-1", back2?.docId)
            assertFalse(history.canGoBack)
            assertTrue(history.canGoForward)

            // Forward to doc-2
            val fwd1 = history.goForward()
            assertEquals("doc-2", fwd1?.docId)

            // Forward to doc-3
            val fwd2 = history.goForward()
            assertEquals("doc-3", fwd2?.docId)
            assertFalse(history.canGoForward)
        }

        test("coalesces minor scroll movements within 10s window or within 3 adjacent blocks.") {
            val history = NavigationHistoryManager(coalescingWindowMs = 10_000L, coalescingBlockDistance = 3)

            // Step 1: Initial position at block 0, time = 1000ms
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-1", blockIndex = 0, scrollOffset = 0, timestamp = 1000L))
            assertEquals(0, history.backStack.size)

            // Step 2: Minor scroll within 2 blocks distance at time = 2000ms -> coalesced!
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-1", blockIndex = 2, scrollOffset = 150, timestamp = 2000L))
            assertEquals(0, history.backStack.size)
            assertEquals(2, history.currentPosition?.blockIndex)

            // Step 3: Minor scroll within 1 block distance at time = 5000ms -> coalesced!
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-1", blockIndex = 3, scrollOffset = 280, timestamp = 5000L))
            assertEquals(0, history.backStack.size)
            assertEquals(3, history.currentPosition?.blockIndex)

            // Step 4: Large intentional jump to block 15 after 15 seconds -> NOT coalesced, creates new history entry!
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-1", blockIndex = 15, scrollOffset = 1200, timestamp = 25000L))
            assertEquals(1, history.backStack.size)
            assertEquals(3, history.backStack.first().blockIndex)
            assertEquals(15, history.currentPosition?.blockIndex)

            // Back brings user back to block 3
            val backPos = history.goBack()
            assertEquals(3, backPos?.blockIndex)
        }

        test("MRU recent documents buffer maintains unique visited document order.") {
            val history = NavigationHistoryManager()

            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-A", timestamp = 1000L))
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-B", timestamp = 2000L))
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-C", timestamp = 3000L))
            history.recordNavigation(NavPosition(rootId = "root-1", docId = "doc-A", timestamp = 4000L))

            val recent = history.recentDocuments()
            assertEquals(3, recent.size)
            assertEquals("doc-A", recent[0].docId)
            assertEquals("doc-C", recent[1].docId)
            assertEquals("doc-B", recent[2].docId)
        }

        test("WorkbenchPresenter integrates bidirectional history and shortcuts.") {
            val presenter = WorkbenchPresenter(WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            stateFlow.value.eventSink(WorkbenchUiEvent.SelectDocument("root-1", "doc-2"))
            waitUntil { stateFlow.value.activeDocId == "doc-2" && stateFlow.value.canGoBack }
            assertTrue(stateFlow.value.canGoBack)
            assertFalse(stateFlow.value.canGoForward)

            stateFlow.value.eventSink(WorkbenchUiEvent.SelectDocument("root-1", "doc-3"))
            waitUntil { stateFlow.value.activeDocId == "doc-3" }

            // Navigate back via event (Cmd+[)
            stateFlow.value.eventSink(WorkbenchUiEvent.NavigateBack)
            waitUntil { stateFlow.value.activeDocId == "doc-2" && stateFlow.value.canGoForward }
            assertEquals("doc-2", stateFlow.value.activeDocId)
            assertTrue(stateFlow.value.canGoForward)

            // Navigate forward via event (Cmd+])
            stateFlow.value.eventSink(WorkbenchUiEvent.NavigateForward)
            waitUntil { stateFlow.value.activeDocId == "doc-3" }
            assertEquals("doc-3", stateFlow.value.activeDocId)

            scope.cancel()
        }
    }

    testSuite("Interactive Breadcrumbs & Live Heading Tracking") {
        test("generates breadcrumb hierarchy and updates active heading segment.") {
            val presenter = WorkbenchPresenter(WorkbenchScreen(initialRootId = "Engineering", initialDocId = "Overview"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.breadcrumbSegments.isNotEmpty() }
            val initialSegments = stateFlow.value.breadcrumbSegments
            assertEquals(2, initialSegments.size)
            assertEquals(BreadcrumbKind.ROOT, initialSegments[0].kind)
            assertEquals("Engineering", initialSegments[0].title)
            assertEquals(BreadcrumbKind.DOCUMENT, initialSegments[1].kind)
            assertEquals("Overview", initialSegments[1].title)

            // Update live heading
            stateFlow.value.eventSink(WorkbenchUiEvent.UpdateActiveHeading("Architecture Overview"))
            waitUntil { stateFlow.value.activeHeading == "Architecture Overview" }

            val updatedSegments = stateFlow.value.breadcrumbSegments
            assertEquals(3, updatedSegments.size)
            assertEquals(BreadcrumbKind.HEADING, updatedSegments[2].kind)
            assertEquals("Architecture Overview", updatedSegments[2].title)

            // Lateral sibling selection
            val sibling = BreadcrumbSibling(
                id = "doc-sibling",
                title = "Specs",
                rootId = "Engineering",
                docId = "doc-specs",
                isFolder = false,
            )
            stateFlow.value.eventSink(WorkbenchUiEvent.SelectBreadcrumbSibling(sibling))
            waitUntil { stateFlow.value.activeDocId == "doc-specs" }
            assertEquals("doc-specs", stateFlow.value.activeDocId)

            scope.cancel()
        }
    }
}
