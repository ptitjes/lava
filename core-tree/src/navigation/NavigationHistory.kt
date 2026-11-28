package io.github.ptitjes.lava.core.tree.navigation

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.serialization.Serializable

/** A snapshot position within a document navigation history. */
@Serializable
public data class NavPosition(
    val rootId: RootId,
    val docId: DocId,
    val blockId: String? = null,
    val blockIndex: Int = 0,
    val entityOffset: Int = 0,
    val scrollOffset: Int = 0,
    val headingFragment: String? = null,
    val timestamp: Long = Clock.System.now().toEpochMilliseconds(),
)

/**
 * Manages bidirectional navigation history (`backStack` and `forwardStack`) with spatial and
 * temporal coalescing rules.
 *
 * Consecutive navigation / scrolls within the same document inside a 10-second window or within 3
 * adjacent blocks coalesce into a single history entry, preventing stack flooding while preserving
 * intentional jumps across documents or sections.
 */
public class NavigationHistoryManager(
    public val maxHistorySize: Int = 100,
    public val coalescingWindowMs: Long = 10_000L,
    public val coalescingBlockDistance: Int = 3,
) {
    private val _backStack = mutableListOf<NavPosition>()
    private val _forwardStack = mutableListOf<NavPosition>()
    private var _currentPosition: NavPosition? = null

    public val backStack: List<NavPosition>
        get() = _backStack.toList()

    public val forwardStack: List<NavPosition>
        get() = _forwardStack.toList()

    public val currentPosition: NavPosition?
        get() = _currentPosition

    public val canGoBack: Boolean
        get() = _backStack.isNotEmpty()

    public val canGoForward: Boolean
        get() = _forwardStack.isNotEmpty()

    /** Record a new navigation position, applying spatial and temporal coalescing rules. */
    public fun recordNavigation(
        position: NavPosition,
        now: Long = position.timestamp,
    ) {
        val current = _currentPosition
        if (current == null) {
            _currentPosition = position
            return
        }

        // If identical position, do not modify stack
        if (
            current.rootId == position.rootId &&
                current.docId == position.docId &&
                current.blockId == position.blockId &&
                current.headingFragment == position.headingFragment &&
                current.scrollOffset == position.scrollOffset &&
                current.blockIndex == position.blockIndex
        ) {
            return
        }

        val isSameDoc = current.rootId == position.rootId && current.docId == position.docId
        val isWithinTime = (now - current.timestamp) in 0..coalescingWindowMs
        val isWithinBlockDistance =
            abs(position.blockIndex - current.blockIndex) <= coalescingBlockDistance
        val shouldCoalesce = isSameDoc && (isWithinTime || isWithinBlockDistance)

        if (shouldCoalesce) {
            // Coalesce: replace current position in place
            _currentPosition = position
        } else {
            // Distinct step: push current to back stack and reset forward stack
            _backStack.add(current)
            if (_backStack.size > maxHistorySize) {
                _backStack.removeAt(0)
            }
            _forwardStack.clear()
            _currentPosition = position
        }
    }

    /**
     * Navigate backward in history.
     *
     * @return the popped navigation position to activate, or null if cannot go back
     */
    public fun goBack(): NavPosition? {
        if (_backStack.isEmpty()) return null
        val current = _currentPosition
        val previous = _backStack.removeAt(_backStack.lastIndex)
        if (current != null) {
            _forwardStack.add(current)
        }
        _currentPosition = previous
        return previous
    }

    /**
     * Navigate forward in history.
     *
     * @return the popped navigation position to activate, or null if cannot go forward
     */
    public fun goForward(): NavPosition? {
        if (_forwardStack.isEmpty()) return null
        val current = _currentPosition
        val next = _forwardStack.removeAt(_forwardStack.lastIndex)
        if (current != null) {
            _backStack.add(current)
        }
        _currentPosition = next
        return next
    }

    /** Get MRU list of unique visited documents (for quick switching / Ctrl+Tab / Cmd+E). */
    public fun recentDocuments(): List<NavPosition> {
        val all = mutableListOf<NavPosition>()
        _currentPosition?.let { all.add(it) }
        all.addAll(_backStack.reversed())
        all.addAll(_forwardStack.reversed())
        return all.distinctBy { "${it.rootId}:${it.docId}" }
    }

    /** Clear all navigation history. */
    public fun clear() {
        _backStack.clear()
        _forwardStack.clear()
        _currentPosition = null
    }
}
