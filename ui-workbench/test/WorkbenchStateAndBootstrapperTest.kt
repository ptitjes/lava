package io.github.ptitjes.lava.ui.workbench

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val WorkbenchStateAndBootstrapperTest by testSuite {
    test("NavigationHistoryState updates coordinates and stack flags atomically.") {
        val history =
            NavigationHistoryState(
                initialRootId = "root-1",
                initialDocId = "doc-1",
                initialHeading = "intro",
            )
        assertEquals("root-1", history.activeRootId)
        assertEquals("doc-1", history.activeDocId)
        assertEquals("intro", history.activeHeading)
        assertFalse(history.canGoBack)
        assertFalse(history.canGoForward)

        history.recordNavigation("root-1", "doc-2")
        assertEquals("doc-2", history.activeDocId)
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)

        history.recordNavigation("root-1", "doc-3", "section-1")
        assertEquals("doc-3", history.activeDocId)
        assertEquals("section-1", history.activeHeading)
        assertTrue(history.canGoBack)

        val backPos = history.goBack()
        assertEquals(DocId("doc-2"), backPos?.docId)
        assertEquals("doc-2", history.activeDocId)
        assertNull(history.activeHeading)
        assertTrue(history.canGoBack)
        assertTrue(history.canGoForward)

        val forwardPos = history.goForward()
        assertEquals(DocId("doc-3"), forwardPos?.docId)
        assertEquals("doc-3", history.activeDocId)
        assertEquals("section-1", history.activeHeading)
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)

        history.updateActiveHeading("section-2")
        assertEquals("section-2", history.activeHeading)
        assertTrue(history.canGoBack)

        history.clear()
        assertNull(history.activeRootId)
        assertNull(history.activeDocId)
        assertFalse(history.canGoBack)
        assertFalse(history.canGoForward)
    }

    test("DefaultWorkbenchBootstrapper bootstraps empty workspace without documents.") {
        val treeStore = mockTreeStore()
        val bootstrapper = DefaultWorkbenchBootstrapper(treeStore)

        // When workspace is empty, it creates DEFAULT_PERSONAL root but returns null coords
        val initialCoords = bootstrapper.bootstrapIfNeeded(null, null)
        assertNull(initialCoords)

        treeStore.refreshRoots()
        val roots = treeStore.roots.value
        assertEquals(1, roots.size)
        assertEquals(RootId.DEFAULT_PERSONAL, roots[0].rootId)
        assertEquals("Personal", roots[0].name)

        val treeNodes = treeStore.observeTree(RootId.DEFAULT_PERSONAL).value
        assertTrue(treeNodes.none { it is TreeNodeItemState.DocRef })

        // When already bootstrapped and coordinates provided
        val subsequentCoords =
            bootstrapper.bootstrapIfNeeded(RootId.DEFAULT_PERSONAL.value, "doc-1")
        assertNull(subsequentCoords)

        // When roots exist with a document and activeDocId is null
        treeStore.createDocRef(RootId.DEFAULT_PERSONAL, DocId("doc-1"), "doc-1")
        val resolvedCoords = bootstrapper.bootstrapIfNeeded(RootId.DEFAULT_PERSONAL.value, null)
        assertNotNull(resolvedCoords)
        assertEquals(RootId.DEFAULT_PERSONAL.value, resolvedCoords.rootId)
        assertEquals("doc-1", resolvedCoords.docId)

        // Blank activeRootId falls back to the first real root instead of querying RootId("")
        val blankFallbackCoords = bootstrapper.bootstrapIfNeeded("", "")
        assertNotNull(blankFallbackCoords)
        assertEquals(RootId.DEFAULT_PERSONAL.value, blankFallbackCoords.rootId)
        assertEquals("doc-1", blankFallbackCoords.docId)
    }
}
