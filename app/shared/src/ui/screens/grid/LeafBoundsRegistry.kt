package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import io.github.ptitjes.lava.core.workspace.DockQuadrant

/**
 * Calculates which [DockQuadrant] a relative pointer offset falls into within a pane of the given
 * [size].
 */
public fun calculateDockQuadrant(offset: Offset, size: IntSize): DockQuadrant {
    if (size.width <= 0 || size.height <= 0) return DockQuadrant.CENTER
    val xRatio = offset.x / size.width.toFloat()
    val yRatio = offset.y / size.height.toFloat()

    return when {
        yRatio < 0.25f -> DockQuadrant.TOP
        yRatio > 0.75f -> DockQuadrant.BOTTOM
        xRatio < 0.25f -> DockQuadrant.LEFT
        xRatio > 0.75f -> DockQuadrant.RIGHT
        else -> DockQuadrant.CENTER
    }
}

/** Global registry tracking root/window layout bounds for all active [PaneNode.Leaf] panes. */
public class LeafBoundsRegistry {
    private val boundsMap = mutableMapOf<String, Rect>()

    public fun updateBounds(leafId: String, bounds: Rect) {
        boundsMap[leafId] = bounds
    }

    public fun removeBounds(leafId: String) {
        boundsMap.remove(leafId)
    }

    public fun findLeafAndQuadrant(rootPosition: Offset): Pair<String, DockQuadrant>? {
        for ((leafId, bounds) in boundsMap) {
            if (bounds.contains(rootPosition)) {
                val relX = rootPosition.x - bounds.left
                val relY = rootPosition.y - bounds.top
                val quadrant =
                    calculateDockQuadrant(
                        Offset(relX, relY),
                        IntSize(bounds.width.toInt(), bounds.height.toInt()),
                    )
                return leafId to quadrant
            }
        }
        return null
    }
}

public val LocalLeafBoundsRegistry: ProvidableCompositionLocal<LeafBoundsRegistry?> =
    compositionLocalOf {
        null
    }
