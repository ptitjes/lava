@file:Suppress("LongMethod", "CyclomaticComplexMethod", "MagicNumber")

// Flat, full-height edge-swipe drawers for compact viewports.

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.contracts.InspectorTab
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.LocalToolWindowHeaderActions
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowHeaderActionsState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val COMPACT_DRAWER_WIDTH_FRACTION: Float = 0.85f
internal val CompactTouchActionSize = 48.dp
private val CompactEdgeSwipeWidth = 28.dp

internal fun sidebarSettleSpring() =
    spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

/**
 * Edge-swipe gesture zones allowing the user to pull open the left sidebar or right inspector
 * interactively from either screen edge without intercepting vertical scrolling in the editor.
 */
@Composable
internal fun CompactEdgeSwipeZones(
    leftProgress: Animatable<Float, AnimationVector1D>,
    rightProgress: Animatable<Float, AnimationVector1D>,
    drawerWidthPx: Float,
    scope: CoroutineScope,
    onLeftOpenChange: (Boolean) -> Unit,
    onRightOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeWidthPx = drawerWidthPx.coerceAtLeast(1f)

    Box(modifier = modifier.fillMaxSize()) {
        // Left edge trigger (drag right to open left sidebar)
        Box(
            modifier =
                Modifier.align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(CompactEdgeSwipeWidth)
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state =
                            rememberDraggableState { deltaPx ->
                                scope.launch {
                                    val next =
                                        (leftProgress.value + deltaPx / safeWidthPx).coerceIn(
                                            0f,
                                            1f,
                                        )
                                    leftProgress.snapTo(next)
                                }
                            },
                        onDragStopped = { velocity ->
                            val shouldOpen = leftProgress.value >= 0.35f || velocity > 600f
                            onLeftOpenChange(shouldOpen)
                            scope.launch {
                                leftProgress.animateTo(
                                    targetValue = if (shouldOpen) 1f else 0f,
                                    animationSpec = sidebarSettleSpring(),
                                )
                            }
                        },
                    ),
        )

        // Right edge trigger (drag left to open right inspector)
        Box(
            modifier =
                Modifier.align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(CompactEdgeSwipeWidth)
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state =
                            rememberDraggableState { deltaPx ->
                                scope.launch {
                                    val next =
                                        (rightProgress.value - deltaPx / safeWidthPx).coerceIn(
                                            0f,
                                            1f,
                                        )
                                    rightProgress.snapTo(next)
                                }
                            },
                        onDragStopped = { velocity ->
                            val shouldOpen = rightProgress.value >= 0.35f || velocity < -600f
                            onRightOpenChange(shouldOpen)
                            scope.launch {
                                rightProgress.animateTo(
                                    targetValue = if (shouldOpen) 1f else 0f,
                                    animationSpec = sidebarSettleSpring(),
                                )
                            }
                        },
                    ),
        )
    }
}

/** Animated overlay host for the left navigation drawer supporting interactive swipe-to-close. */
@Composable
internal fun CompactLeftDrawerOverlay(
    state: WorkbenchScreen.State,
    progress: Animatable<Float, AnimationVector1D>,
    drawerWidthPx: Float,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    content: @Composable (ToolWindowHeaderActionsState) -> Unit,
) {
    val fraction = progress.value.coerceIn(0f, 1f)
    if (fraction <= 0.001f) return

    val safeWidthPx = drawerWidthPx.coerceAtLeast(1f)
    val headerActionsState = remember { ToolWindowHeaderActionsState() }

    val closeDragModifier =
        Modifier.draggable(
            orientation = Orientation.Horizontal,
            state =
                rememberDraggableState { deltaPx ->
                    scope.launch {
                        val next = (progress.value + deltaPx / safeWidthPx).coerceIn(0f, 1f)
                        progress.snapTo(next)
                    }
                },
            onDragStopped = { velocity ->
                val shouldClose = progress.value < 0.65f || velocity < -600f
                if (shouldClose) {
                    onDismiss()
                }
                scope.launch {
                    progress.animateTo(
                        targetValue = if (shouldClose) 0f else 1f,
                        animationSpec = sidebarSettleSpring(),
                    )
                }
            },
        )

    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.4f * fraction))
                .then(closeDragModifier)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
    ) {
        Box(
            modifier =
                Modifier.fillMaxHeight()
                    .fillMaxWidth(COMPACT_DRAWER_WIDTH_FRACTION)
                    .graphicsLayer {
                        translationX = -size.width * (1f - fraction)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
        ) {
            CompactLeftSidebar(
                state = state,
                headerActionsState = headerActionsState,
                onDismiss = onDismiss,
                content = { content(headerActionsState) },
            )
        }
    }
}

/** Animated overlay host for the right inspector drawer supporting interactive swipe-to-close. */
@Composable
internal fun CompactRightDrawerOverlay(
    state: WorkbenchScreen.State,
    progress: Animatable<Float, AnimationVector1D>,
    drawerWidthPx: Float,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
) {
    val fraction = progress.value.coerceIn(0f, 1f)
    if (fraction <= 0.001f) return

    val safeWidthPx = drawerWidthPx.coerceAtLeast(1f)

    val closeDragModifier =
        Modifier.draggable(
            orientation = Orientation.Horizontal,
            state =
                rememberDraggableState { deltaPx ->
                    scope.launch {
                        val next = (progress.value - deltaPx / safeWidthPx).coerceIn(0f, 1f)
                        progress.snapTo(next)
                    }
                },
            onDragStopped = { velocity ->
                val shouldClose = progress.value < 0.65f || velocity > 600f
                if (shouldClose) {
                    onDismiss()
                }
                scope.launch {
                    progress.animateTo(
                        targetValue = if (shouldClose) 0f else 1f,
                        animationSpec = sidebarSettleSpring(),
                    )
                }
            },
        )

    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.4f * fraction))
                .then(closeDragModifier)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            modifier =
                Modifier.fillMaxHeight()
                    .fillMaxWidth(COMPACT_DRAWER_WIDTH_FRACTION)
                    .graphicsLayer {
                        translationX = size.width * (1f - fraction)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
        ) {
            CompactRightSidebar(state = state, onDismiss = onDismiss)
        }
    }
}

// =================================================================================================
// Flat full-height 85% sidebars (no rounded corners, no border, safe insets on content)
// =================================================================================================

@Composable
private fun CompactLeftSidebar(
    state: WorkbenchScreen.State,
    headerActionsState: ToolWindowHeaderActionsState,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            Modifier.fillMaxSize()
                .background(colors.surfaceSidebar)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Vertical + WindowInsetsSides.Start,
                    ),
                ),
    ) {
        // Presence & settings row
        ProfileAndSettingsRow(
            username = state.localUsername,
            syncStatus = state.syncStatus,
            onOpenSettings = {
                onDismiss()
                state.eventSink(WorkbenchScreen.Event.OpenSettings)
            },
            onOpenDevices = {
                onDismiss()
                state.eventSink(WorkbenchScreen.Event.OpenDeviceManagement)
            },
            modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs),
        )

        // Underline icon+label tab row
        LeftUnderlineTabBar(
            active = state.activeActivity,
            onSelect = { state.eventSink(WorkbenchScreen.Event.SelectActivity(it)) },
        )

        HairlineDivider()

        // Main content area
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalToolWindowHeaderActions provides headerActionsState) {
                content()
            }
        }

        // Fixed bottom touch tool window action bar (never hover-gated)
        HairlineDivider()
        BottomToolWindowActionBar(
            headerActionsState = headerActionsState,
            activeActivity = state.activeActivity,
            onOpenQuickSwitcher = {
                onDismiss()
                state.eventSink(WorkbenchScreen.Event.TriggerQuickSwitcher)
            },
            onClose = onDismiss,
        )
    }
}

@Composable
private fun CompactRightSidebar(
    state: WorkbenchScreen.State,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier =
            Modifier.fillMaxSize()
                .background(colors.surfaceSidebar)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Vertical + WindowInsetsSides.End,
                    ),
                ),
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = spacing.md, vertical = spacing.xs)
                    .height(CompactTopIslandButtonSize),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LavaText(
                text = state.activeDocumentTitle.ifBlank { "Inspector" },
                style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LavaIconButton(
                onClick = onDismiss,
                modifier = Modifier.size(CompactTopIslandButtonSize),
            ) {
                CloseIcon(tint = colors.textSecondary, size = 20.dp)
            }
        }

        RightUnderlineTabBar(
            active = state.activeInspectorTab,
            onSelect = { state.eventSink(WorkbenchScreen.Event.SelectInspectorTab(it)) },
        )

        HairlineDivider()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CompactInspectorBody(state = state)
        }
    }
}

@Composable
private fun CompactInspectorBody(state: WorkbenchScreen.State) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        when (state.activeInspectorTab) {
            InspectorTab.METADATA -> MetadataInspectorContent(state = state)
            InspectorTab.OUTLINE -> {
                LavaText(
                    text = "DOCUMENT OUTLINE",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                val activeHeading = state.activeHeading
                if (activeHeading != null) {
                    LavaText(
                        text = activeHeading,
                        style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary,
                    )
                } else {
                    LavaText(
                        text = "No headings detected in current document.",
                        style = typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            InspectorTab.ROSTER -> RosterInspectorContent(state = state)
            InspectorTab.BACKLINKS -> BacklinksAndLinkedDataContent(state = state)
        }
    }
}
