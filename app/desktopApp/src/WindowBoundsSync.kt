package io.github.ptitjes.lava

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import dev.nucleusframework.application.NucleusDecoratedWindowScope
import io.github.ptitjes.lava.ui.workbench.WindowBounds
import java.awt.GraphicsEnvironment
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged

internal fun clampWindowBounds(
    bounds: WindowBounds?,
    defaultWidth: Int = 1280,
    defaultHeight: Int = 820,
    minWidth: Int = 640,
    minHeight: Int = 480,
): WindowBounds {
    val width = (bounds?.width ?: defaultWidth).coerceAtLeast(minWidth)
    val height = (bounds?.height ?: defaultHeight).coerceAtLeast(minHeight)

    val rawX = bounds?.x ?: 100
    val rawY = bounds?.y ?: 100
    val (clampedX, clampedY) =
        if (isPointVisibleOnAnyScreen(rawX, rawY, width, height)) {
            rawX to rawY
        } else {
            100 to 100
        }

    return WindowBounds(
        x = clampedX,
        y = clampedY,
        width = width,
        height = height,
    )
}

private fun isPointVisibleOnAnyScreen(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
): Boolean {
    val ge =
        runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment() }.getOrNull()
            ?: return false
    if (ge.isHeadlessInstance) return false
    val windowRight = x + width
    val windowBottom = y + height
    return ge.screenDevices.any { device ->
        val b = device.defaultConfiguration.bounds
        val intersectsX = windowRight > b.x + 40 && x < b.x + b.width - 40
        val intersectsY = windowBottom > b.y + 40 && y < b.y + b.height - 40
        intersectsX && intersectsY
    }
}

@Composable
internal fun rememberRestoredWindowState(
    initialBounds: WindowBounds?,
    defaultWidth: Int = 1280,
    defaultHeight: Int = 820,
    minWidth: Int = 640,
    minHeight: Int = 480,
): WindowState {
    return remember {
        val clamped =
            clampWindowBounds(
                bounds = initialBounds,
                defaultWidth = defaultWidth,
                defaultHeight = defaultHeight,
                minWidth = minWidth,
                minHeight = minHeight,
            )
        WindowState(
            position = WindowPosition.Absolute(clamped.x.dp, clamped.y.dp),
            size = DpSize(clamped.width.dp, clamped.height.dp),
        )
    }
}

@Composable
internal fun NucleusDecoratedWindowScope.SyncWindowBounds(
    windowState: WindowState,
    onBoundsChanged: (WindowBounds) -> Unit,
) {
    LaunchedEffect(windowState, nucleusWindow) {
        snapshotFlow {
            val position = windowState.position
            val size = windowState.size
            val screenBounds = runCatching {
                nucleusWindow.boundsOnScreen()
            }
                .getOrNull()
                ?.takeIf { it.width > 0 && it.height > 0 }
            val x =
                screenBounds?.x?.roundToInt()
                    ?: (position as? WindowPosition.Absolute)?.x?.value?.roundToInt()
                    ?: 100
            val y =
                screenBounds?.y?.roundToInt()
                    ?: (position as? WindowPosition.Absolute)?.y?.value?.roundToInt()
                    ?: 100
            val width =
                (screenBounds?.width?.roundToInt() ?: size.width.value.roundToInt()).coerceAtLeast(
                    320,
                )
            val height =
                (screenBounds?.height?.roundToInt() ?: size.height.value.roundToInt())
                    .coerceAtLeast(240)
            WindowBounds(
                x = x,
                y = y,
                width = width,
                height = height,
            )
        }
            .distinctUntilChanged()
            .collect { bounds -> onBoundsChanged(bounds) }
    }
}
