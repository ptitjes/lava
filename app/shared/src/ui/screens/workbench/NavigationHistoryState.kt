package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.tree.navigation.NavPosition
import io.github.ptitjes.lava.core.tree.navigation.NavigationHistoryManager
import io.github.ptitjes.lava.ui.utils.retain

/** Immutable snapshot of active navigation coordinates and history stack flags. */
public data class NavigationCoordinates(
    val rootId: String? = null,
    val docId: String? = null,
    val heading: String? = null,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
)

/**
 * Retained Compose-native state holder managing document navigation history.
 *
 * Coordinates [activeRootId], [activeDocId], [activeHeading], [canGoBack], and [canGoForward] are
 * backed directly by Compose [androidx.compose.runtime.MutableState] and update atomically across
 * navigation events, eliminating manual recomposition counters.
 */
public class NavigationHistoryState(
    private val historyManager: NavigationHistoryManager = NavigationHistoryManager(),
    initialRootId: String? = null,
    initialDocId: String? = null,
    initialHeading: String? = null,
) {
    private var coordinates by
        mutableStateOf(
            NavigationCoordinates(
                rootId = initialRootId,
                docId = initialDocId,
                heading = initialHeading,
                canGoBack = historyManager.canGoBack,
                canGoForward = historyManager.canGoForward,
            ),
        )

    public val activeRootId: String?
        get() = coordinates.rootId

    public val activeDocId: String?
        get() = coordinates.docId

    public val activeHeading: String?
        get() = coordinates.heading

    public val canGoBack: Boolean
        get() = coordinates.canGoBack

    public val canGoForward: Boolean
        get() = coordinates.canGoForward

    init {
        if (initialRootId != null && initialDocId != null) {
            historyManager.recordNavigation(
                NavPosition(
                    rootId = RootId(initialRootId),
                    docId = DocId(initialDocId),
                    headingFragment = initialHeading,
                ),
            )
            coordinates =
                coordinates.copy(
                    canGoBack = historyManager.canGoBack,
                    canGoForward = historyManager.canGoForward,
                )
        }
    }

    /**
     * Record navigation to a document coordinate, updating active position and stack flags
     * atomically.
     */
    public fun recordNavigation(
        rootId: String,
        docId: String,
        headingFragment: String? = null,
    ) {
        historyManager.recordNavigation(
            NavPosition(
                rootId = RootId(rootId),
                docId = DocId(docId),
                headingFragment = headingFragment,
            ),
        )
        coordinates =
            NavigationCoordinates(
                rootId = rootId,
                docId = docId,
                heading = headingFragment,
                canGoBack = historyManager.canGoBack,
                canGoForward = historyManager.canGoForward,
            )
    }

    /** Record a fully-specified navigation position snapshot. */
    public fun recordNavPosition(position: NavPosition) {
        historyManager.recordNavigation(position)
        coordinates =
            NavigationCoordinates(
                rootId = position.rootId.value,
                docId = position.docId.value,
                heading = position.headingFragment,
                canGoBack = historyManager.canGoBack,
                canGoForward = historyManager.canGoForward,
            )
    }

    /** Navigate backward in the history stack. */
    public fun goBack(): NavPosition? {
        val previous = historyManager.goBack()
        if (previous != null) {
            coordinates =
                NavigationCoordinates(
                    rootId = previous.rootId.value,
                    docId = previous.docId.value,
                    heading = previous.headingFragment,
                    canGoBack = historyManager.canGoBack,
                    canGoForward = historyManager.canGoForward,
                )
        }
        return previous
    }

    /** Navigate forward in the history stack. */
    public fun goForward(): NavPosition? {
        val next = historyManager.goForward()
        if (next != null) {
            coordinates =
                NavigationCoordinates(
                    rootId = next.rootId.value,
                    docId = next.docId.value,
                    heading = next.headingFragment,
                    canGoBack = historyManager.canGoBack,
                    canGoForward = historyManager.canGoForward,
                )
        }
        return next
    }

    /** Update the active heading fragment without altering document navigation stack. */
    public fun updateActiveHeading(heading: String?) {
        coordinates = coordinates.copy(heading = heading)
    }

    /** Retrieve the MRU list of unique visited documents. */
    public fun recentDocuments(): List<NavPosition> = historyManager.recentDocuments()

    /** Clear active document coordinates without wiping navigation history. */
    public fun clearActiveDocument() {
        coordinates = coordinates.copy(docId = null, heading = null)
    }

    /** Clear all navigation history and active coordinates. */
    public fun clear() {
        historyManager.clear()
        coordinates =
            NavigationCoordinates(
                rootId = null,
                docId = null,
                heading = null,
                canGoBack = false,
                canGoForward = false,
            )
    }
}

/** Creates and remembers a retained [NavigationHistoryState] instance across recompositions. */
@Composable
public fun rememberNavigationHistoryState(
    historyManager: NavigationHistoryManager = remember { NavigationHistoryManager() },
    initialRootId: String? = null,
    initialDocId: String? = null,
    initialHeading: String? = null,
): NavigationHistoryState = retain {
    NavigationHistoryState(
        historyManager = historyManager,
        initialRootId = initialRootId,
        initialDocId = initialDocId,
        initialHeading = initialHeading,
    )
}
