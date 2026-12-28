@file:Suppress("LongMethod", "CyclomaticComplexMethod")

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.foundation.NavEvent
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.ui.contracts.ActivityItem
import io.github.ptitjes.lava.ui.contracts.DefaultWorkbenchShellHost
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchOverlay
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchShellHost
import io.github.ptitjes.lava.ui.kit.CompactChromeState
import io.github.ptitjes.lava.ui.kit.LavaBackHandler
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.compactChromeScrollTransform
import io.github.ptitjes.lava.ui.screens.workbench.DraggableSplitter
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.workbench.search.OmnisearchScreen
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private data class ThumbnailWarmRequest(
    val docId: String,
    val previewText: String,
    val docTypeId: String?,
    val existingParsed: ParsedThumbnailDocument? = null,
)

private suspend fun warmThumbnailRequests(
    requests: List<ThumbnailWarmRequest>,
    colors: io.github.ptitjes.lava.ui.theme.LavaColors,
    typography: io.github.ptitjes.lava.ui.theme.LavaTypography,
    thumbnailCache: ThumbnailDocumentCache,
    dispatcher: CoroutineDispatcher,
): Boolean {
    if (requests.isEmpty()) return false
    val preparedEntries =
        withContext(dispatcher) {
            requests.map { request ->
                ensureActive()
                request.docId to
                    prepareThumbnailDocument(
                        previewText = request.previewText,
                        docTypeId = request.docTypeId,
                        colors = colors,
                        typography = typography,
                        existingParsed = request.existingParsed,
                    )
            }
        }
    if (!kotlin.coroutines.coroutineContext.isActive) return false
    for ((docId, prepared) in preparedEntries) {
        thumbnailCache.putPrepared(docId, prepared)
    }
    return preparedEntries.isNotEmpty()
}

private const val COMPACT_TOOLBAR_SETTLE_BASE_MS = 220f
private const val COMPACT_TOOLBAR_SETTLE_MIN_MS = 100
private const val COMPACT_TOOLBAR_SETTLE_MAX_MS = 220
private const val COMPACT_BOTTOM_NAVIGATOR_ENTER_DURATION_MS = 220
private const val COMPACT_BOTTOM_NAVIGATOR_EXIT_DURATION_MS = 140
private const val THUMBNAIL_WARM_DEBOUNCE_MS = 250L
private const val THUMBNAIL_BITMAP_WARM_IDLE_DELAY_MS = 1000L

private class InteractionTimestampRef(
    var pointerUptimeMs: Long = -1L,
    var lastInteractionMs: Long = -THUMBNAIL_BITMAP_WARM_IDLE_DELAY_MS,
) {
    fun markInteraction(nowMs: Long, pointerUptimeMs: Long? = null) {
        lastInteractionMs = nowMs
        if (pointerUptimeMs != null) {
            this.pointerUptimeMs = pointerUptimeMs
        }
    }

    fun remainingIdleDelayMs(nowMs: Long): Long =
        (THUMBNAIL_BITMAP_WARM_IDLE_DELAY_MS - (nowMs - lastInteractionMs)).coerceAtLeast(0L)
}

@CircuitInject(WorkbenchScreen::class, AppScope::class)
@Composable
public fun WorkbenchUi(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    WorkbenchUi(
        state = state,
        modifier = modifier,
        shellHost = DefaultWorkbenchShellHost,
        childContent = { screen, key, onNavEvent ->
            CircuitContent(
                screen = screen,
                key = key,
                onNavEvent = onNavEvent,
            )
        },
    )
}

@Composable
public fun WorkbenchUi(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    shellHost: WorkbenchShellHost = DefaultWorkbenchShellHost,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    val colors = LavaTheme.colors

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(colors.surface),
    ) {
        val currentCapabilities = LocalLavaUiCapabilities.current
        val widthClass = LavaWidthClass.fromWidth(maxWidth)
        val capabilities =
            remember(widthClass, currentCapabilities.isTouchPlatform) {
                currentCapabilities.copy(widthClass = widthClass)
            }

        CompositionLocalProvider(LocalLavaUiCapabilities provides capabilities) {
            if (capabilities.isCompact) {
                CompactWorkbenchShell(
                    state = state,
                    shellHost = shellHost,
                    childContent = childContent,
                )
            } else {
                ExpandedWorkbenchShell(
                    state = state,
                    shellHost = shellHost,
                    childContent = childContent,
                )
            }

            if (state.isUsageTourPromptVisible) {
                UsageTourPromptCard(
                    onStartTour = { state.eventSink(WorkbenchScreen.Event.StartUsageTour) },
                    onSkip = { state.eventSink(WorkbenchScreen.Event.SkipUsageTour) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp),
                )
            }

            // Unified Overlay Host (Desktop native dialogs vs Web/Mobile in-window scrims & sheets)
            shellHost.OverlayHost(
                overlay = state.overlay,
                onDismiss = { state.eventSink(WorkbenchScreen.Event.DismissOverlay) },
            ) { overlay ->
                when (overlay) {
                    is WorkbenchOverlay.QuickSwitcher -> {
                        childContent(
                            OmnisearchScreen(),
                            null,
                        ) { navEvent ->
                            val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                            if (targetScreen is DocumentEditorScreen) {
                                state.eventSink(
                                    WorkbenchScreen.Event.SelectDocument(
                                        rootId = targetScreen.rootId.value,
                                        docId = targetScreen.docId.value,
                                        initialFragment = targetScreen.initialFragment,
                                    ),
                                )
                                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                            } else if (navEvent is NavEvent.Pop) {
                                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                            }
                        }
                    }

                    is WorkbenchOverlay.DiagnosticsDrawer -> {
                        childContent(
                            NetworkDiagnosticsScreen(),
                            null,
                        ) { navEvent ->
                            if (navEvent is NavEvent.Pop) {
                                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                            }
                        }
                    }

                    is WorkbenchOverlay.ShareRoot -> {
                        childContent(
                            RootAccessPolicyScreen(overlay.rootId),
                            null,
                        ) { navEvent ->
                            if (navEvent is NavEvent.Pop) {
                                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                            }
                        }
                    }

                    is WorkbenchOverlay.Settings -> {
                        childContent(
                            SettingsScreen(),
                            null,
                        ) { navEvent ->
                            if (navEvent is NavEvent.Pop) {
                                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                            }
                        }
                    }

                    is WorkbenchOverlay.DeviceManagement -> {
                        childContent(
                            DevicePairingScreen(
                                initialMode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
                            ),
                            null,
                        ) { navEvent ->
                            if (navEvent is NavEvent.Pop) {
                                state.eventSink(WorkbenchScreen.Event.DismissOverlay)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageTourPromptCard(
    onStartTour: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier =
            modifier
                .widthIn(max = 360.dp)
                .clip(shape)
                .background(colors.surfaceElevated, shape)
                .border(BorderStroke(1.dp, colors.borderDefault), shape)
                .padding(16.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LavaText(
                text = "Welcome to Lava",
                style = typography.titleSmall,
                color = colors.textPrimary,
            )
            LavaText(
                text = "Your personal workspace is ready. Take a quick tour of the main workbench?",
                style = typography.bodySmall,
                color = colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaButton(onClick = onSkip) {
                    LavaText(text = "Skip", style = typography.labelMedium)
                }
                Spacer(modifier = Modifier.width(8.dp))
                LavaButton(onClick = onStartTour) {
                    LavaText(text = "Start Usage Tour", style = typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ExpandedWorkbenchShell(
    state: WorkbenchScreen.State,
    shellHost: WorkbenchShellHost,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val islandShape = RoundedCornerShape(spacing.islandCornerRadius)
    val islandBorderColor = colors.borderIsland

    Column(
        modifier = Modifier.fillMaxSize().background(colors.surfaceActivityBar),
    ) {
        if (shellHost.embedsTopBarInWindowContent) {
            WorkbenchTopBarContent(state = state)
        }

        if (state.personaAnomalies.isNotEmpty()) {
            PersonaSecurityAlertBanner(
                state = state,
                modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs),
            )
        }

        // Main Workspace Row (Activity Bar + Floating Islands)
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            ActivityBar(state = state)

            if (state.isSidebarVisible) {
                PrimarySidebar(
                    state = state,
                    modifier =
                        Modifier.fillMaxHeight()
                            .clip(islandShape)
                            .background(colors.surfaceSidebar)
                            .border(1.dp, islandBorderColor, islandShape),
                ) {
                    ActivitySidebarContent(
                        activity = state.activeActivity,
                        state = state,
                        childContent = childContent,
                    )
                }

                var dragSidebarWidth by remember { mutableStateOf(state.sidebarWidthDp) }

                DraggableSplitter(
                    hitWidth = spacing.islandGap,
                    onDragStarted = {
                        dragSidebarWidth = state.sidebarWidthDp
                    },
                    onDelta = { delta ->
                        dragSidebarWidth += delta
                        state.eventSink(
                            WorkbenchScreen.Event.SetSidebarWidth(
                                dragSidebarWidth.coerceIn(160f, 600f),
                            ),
                        )
                    },
                )
            }

            // Central Editor Grid (BSP Tab Management)
            Box(
                modifier =
                    Modifier.weight(1f)
                        .fillMaxHeight()
                        .clip(islandShape)
                        .background(colors.surfaceSidebar)
                        .border(1.dp, islandBorderColor, islandShape),
            ) {
                EditorGridContent(state = state, childContent = childContent)
            }

            if (state.isInspectorVisible) {
                var dragInspectorWidth by remember { mutableStateOf(state.inspectorWidthDp) }

                DraggableSplitter(
                    hitWidth = spacing.islandGap,
                    onDragStarted = {
                        dragInspectorWidth = state.inspectorWidthDp
                    },
                    onDelta = { delta ->
                        dragInspectorWidth -= delta
                        state.eventSink(
                            WorkbenchScreen.Event.SetInspectorWidth(
                                dragInspectorWidth.coerceIn(200f, 600f),
                            ),
                        )
                    },
                )

                SecondaryInspectorPanel(
                    state = state,
                    modifier =
                        Modifier.fillMaxHeight()
                            .clip(islandShape)
                            .background(colors.surfaceSidebar)
                            .border(1.dp, islandBorderColor, islandShape),
                )
            }

            IslandsRightRail(
                activeTab = state.activeInspectorTab,
                isRightIslandVisible = state.isInspectorVisible,
                onSelectTab = { tab ->
                    if (state.isInspectorVisible && state.activeInspectorTab == tab) {
                        state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                    } else {
                        state.eventSink(WorkbenchScreen.Event.SelectInspectorTab(tab))
                    }
                },
            )
        }

        StatusBar(state = state)
    }
}

@Composable
private fun CompactWorkbenchShell(
    state: WorkbenchScreen.State,
    shellHost: WorkbenchShellHost,
    thumbnailWarmDispatcher: CoroutineDispatcher = Dispatchers.Default,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    var isLeftDrawerOpen by remember { mutableStateOf(false) }
    val leftDrawerProgress = remember { Animatable(0f) }
    val rightDrawerProgress = remember { Animatable(0f) }
    val drawerScope = rememberCoroutineScope()
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var isOpenedDocumentsOverviewOpen by remember { mutableStateOf(false) }
    var isDocumentMenuOpen by remember { mutableStateOf(false) }
    var isPresenceSheetOpen by remember { mutableStateOf(false) }
    var tabGroups by remember { mutableStateOf<List<DocumentTabGroup>>(emptyList()) }
    var overviewItemOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val overviewScrollState = remember { OpenedDocumentsOverviewScrollState() }
    val compactChromeState = remember { CompactChromeState() }
    val thumbnailCache = remember { ThumbnailDocumentCache() }
    val thumbnailTextMeasurer =
        rememberTextMeasurer(cacheSize = DEFAULT_THUMBNAIL_TEXT_MEASURER_CACHE_SIZE)
    var preparedThumbnailVersion by remember { mutableIntStateOf(0) }

    LavaBackHandler(
        enabled =
            isDocumentMenuOpen ||
                isPresenceSheetOpen ||
                isOpenedDocumentsOverviewOpen ||
                isLeftDrawerOpen ||
                state.isInspectorVisible,
    ) {
        if (isDocumentMenuOpen) {
            isDocumentMenuOpen = false
        } else if (isPresenceSheetOpen) {
            isPresenceSheetOpen = false
        } else if (isOpenedDocumentsOverviewOpen) {
            isOpenedDocumentsOverviewOpen = false
        } else if (state.isInspectorVisible) {
            state.eventSink(WorkbenchScreen.Event.ToggleInspector)
        } else if (isLeftDrawerOpen) {
            isLeftDrawerOpen = false
        }
    }

    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    LaunchedEffect(
        state.tabContentPreviews,
        state.openTabs,
        state.activeDocId,
        state.activeDocTypeId,
        colors,
        typography,
        thumbnailCache,
        thumbnailWarmDispatcher,
    ) {
        val previews = state.tabContentPreviews
        val docTypeById = state.openTabs.associate { it.docId.value to it.docTypeId }
        val openDocIds = buildSet {
            addAll(previews.keys)
            state.openTabs.forEach { add(it.docId.value) }
            state.activeDocId?.takeIf { it.isNotBlank() }?.let(::add)
        }
        thumbnailCache.retainOnly(openDocIds)

        val immediateRequests = ArrayList<ThumbnailWarmRequest>()
        val debouncedRequests = ArrayList<ThumbnailWarmRequest>()
        for ((docId, previewText) in previews) {
            if (previewText.isBlank()) continue
            val docTypeId =
                docTypeById[docId]
                    ?: if (docId == state.activeDocId) state.activeDocTypeId else null
            if (!thumbnailCache.needsWarm(docId, previewText, docTypeId, colors, typography)) {
                continue
            }
            val existingParsed =
                thumbnailCache.getEntry(docId)?.parsed?.takeIf {
                    it.matches(previewText = previewText, docTypeId = docTypeId)
                }
            val request =
                ThumbnailWarmRequest(
                    docId = docId,
                    previewText = previewText,
                    docTypeId = docTypeId,
                    existingParsed = existingParsed,
                )
            if (!thumbnailCache.hasParsedDocument(docId) || existingParsed != null) {
                immediateRequests.add(request)
            } else {
                debouncedRequests.add(request)
            }
        }

        if (
            warmThumbnailRequests(
                requests = immediateRequests,
                colors = colors,
                typography = typography,
                thumbnailCache = thumbnailCache,
                dispatcher = thumbnailWarmDispatcher,
            )
        ) {
            preparedThumbnailVersion++
        }

        if (debouncedRequests.isNotEmpty()) {
            delay(THUMBNAIL_WARM_DEBOUNCE_MS)
            val stillStale = debouncedRequests.filter { request ->
                thumbnailCache.needsWarm(
                    docId = request.docId,
                    previewText = request.previewText,
                    docTypeId = request.docTypeId,
                    colors = colors,
                    typography = typography,
                )
            }
            if (
                warmThumbnailRequests(
                    requests = stillStale,
                    colors = colors,
                    typography = typography,
                    thumbnailCache = thumbnailCache,
                    dispatcher = thumbnailWarmDispatcher,
                )
            ) {
                preparedThumbnailVersion++
            }
        }
    }

    val monotonicOrigin = remember { TimeSource.Monotonic.markNow() }
    val interactionRef = remember { InteractionTimestampRef() }

    LaunchedEffect(
        isOpenedDocumentsOverviewOpen,
        state.openTabs,
        state.activeDocId,
        colors,
        typography,
        density,
        layoutDirection,
        thumbnailCache,
        thumbnailTextMeasurer,
        preparedThumbnailVersion,
    ) {
        if (isOpenedDocumentsOverviewOpen) return@LaunchedEffect
        val openDocIds = buildSet {
            // Warm the active document first so it is never evicted/starved when open docs exceed
            // the bitmap byte budget.
            state.activeDocId?.takeIf { it.isNotBlank() }?.let(::add)
            state.openTabs.forEach { add(it.docId.value) }
        }
        if (openDocIds.isEmpty()) return@LaunchedEffect
        delay(THUMBNAIL_BITMAP_WARM_IDLE_DELAY_MS)
        val attempted = HashSet<ThumbnailBitmapKey>()
        for (compact in listOf(false, true)) {
            val cardSize = thumbnailCache.bitmapCache.getLastCardSize(compact) ?: continue
            if (
                !cardSize.isValid || cardSize.byteSize > thumbnailCache.bitmapCache.maxBitmapBytes
            ) {
                continue
            }
            val maxCardsForSize =
                (thumbnailCache.bitmapCache.maxBitmapBytes / cardSize.byteSize).toInt()
            var renderedCount = 0
            val palette =
                thumbnailCache.getStylePalette(
                    colors = colors,
                    typography = typography,
                    compact = compact,
                )
            while (isActive && renderedCount < maxCardsForSize) {
                // Defer main-thread bitmap rasterization while the user is actively interacting,
                // scrolling, flinging, or navigating via keyboard so pre-warming never steals frame
                // budget.
                val remainingBeforeFrameMs =
                    interactionRef.remainingIdleDelayMs(
                        monotonicOrigin.elapsedNow().inWholeMilliseconds,
                    )
                if (remainingBeforeFrameMs > 0L) {
                    delay(remainingBeforeFrameMs)
                    continue
                }
                val key =
                    thumbnailCache.findNextUnwarmedBitmap(
                        docIds = openDocIds,
                        cardSize = cardSize,
                        density = density,
                        layoutDirection = layoutDirection,
                        compact = compact,
                        attempted = attempted,
                    ) ?: break
                attempted.add(key)
                withFrameNanos {}
                ensureActive()
                if (
                    interactionRef.remainingIdleDelayMs(
                        monotonicOrigin.elapsedNow().inWholeMilliseconds,
                    ) > 0L
                ) {
                    attempted.remove(key)
                    continue
                }
                val rendered =
                    renderThumbnailBitmap(
                        blocks = key.prepared.blocks,
                        palette = palette,
                        textMeasurer = thumbnailTextMeasurer,
                        widthPx = key.widthPx,
                        heightPx = key.heightPx,
                        density = density,
                        layoutDirection = layoutDirection,
                    )
                thumbnailCache.bitmapCache.put(key, rendered.bitmap)
                renderedCount++
            }
        }
    }
    val densityValue = density.density
    val statusBarInsets = WindowInsets.statusBars
    val navBarInsets = WindowInsets.navigationBars
    var topIslandsHeightPx by remember { mutableIntStateOf(0) }
    var bottomNavigatorHeightPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.activeTabId, state.activeDocId) {
        compactChromeState.showToolbars()
    }

    LaunchedEffect(isLeftDrawerOpen) {
        leftDrawerProgress.animateTo(
            targetValue = if (isLeftDrawerOpen) 1f else 0f,
            animationSpec = sidebarSettleSpring(),
        )
    }

    LaunchedEffect(state.isInspectorVisible) {
        rightDrawerProgress.animateTo(
            targetValue = if (state.isInspectorVisible) 1f else 0f,
            animationSpec = sidebarSettleSpring(),
        )
    }

    LaunchedEffect(compactChromeState, compactChromeState.settleTarget) {
        val target = compactChromeState.settleTarget ?: return@LaunchedEffect
        val start = compactChromeState.toolbarVisibility
        val distance = abs(target - start)
        if (distance > 0f) {
            val durationMs =
                (COMPACT_TOOLBAR_SETTLE_BASE_MS * distance)
                    .roundToInt()
                    .coerceIn(COMPACT_TOOLBAR_SETTLE_MIN_MS, COMPACT_TOOLBAR_SETTLE_MAX_MS)
            animate(
                initialValue = start,
                targetValue = target,
                animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
            ) { value, _ ->
                compactChromeState.applySettleFrame(value)
            }
        }
        compactChromeState.completeSettle(target)
    }

    val nestedScrollConnection =
        remember(compactChromeState, densityValue, interactionRef, monotonicOrigin) {
            object : NestedScrollConnection {
                private var lastReleaseVelocityY = 0f

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    val deltaY =
                        when {
                            consumed.y != 0f -> consumed.y
                            available.y > 0f && !compactChromeState.areToolbarsVisible ->
                                available.y
                            else -> 0f
                        }
                    if (deltaY != 0f) {
                        interactionRef.markInteraction(
                            monotonicOrigin.elapsedNow().inWholeMilliseconds,
                        )
                        val handledAsFling =
                            source == NestedScrollSource.SideEffect &&
                                compactChromeState.onFlingScrollDelta(
                                    deltaY = deltaY,
                                    density = densityValue,
                                )
                        if (!handledAsFling) {
                            val eventTimestampMs = interactionRef.pointerUptimeMs
                            if (eventTimestampMs >= 0L) {
                                compactChromeState.onScrollDelta(
                                    deltaY = deltaY,
                                    density = densityValue,
                                    timestampMs = eventTimestampMs,
                                )
                            } else {
                                compactChromeState.onScrollDelta(
                                    deltaY = deltaY,
                                    density = densityValue,
                                )
                            }
                        }
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    interactionRef.markInteraction(
                        monotonicOrigin.elapsedNow().inWholeMilliseconds,
                    )
                    lastReleaseVelocityY = available.y
                    compactChromeState.onFlingStart(
                        velocityY = available.y,
                        density = densityValue,
                    )
                    return Velocity.Zero
                }

                override suspend fun onPostFling(
                    consumed: Velocity,
                    available: Velocity,
                ): Velocity {
                    interactionRef.markInteraction(
                        monotonicOrigin.elapsedNow().inWholeMilliseconds,
                    )
                    compactChromeState.onScrollFlingEnd(
                        velocityY = lastReleaseVelocityY,
                        density = densityValue,
                    )
                    lastReleaseVelocityY = 0f
                    return Velocity.Zero
                }
            }
        }

    CompositionLocalProvider(LocalCompactChromeState provides compactChromeState) {
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .background(colors.surface)
                    .onSizeChanged { viewportWidthPx = it.width }
                    .onPreviewKeyEvent {
                        interactionRef.markInteraction(
                            monotonicOrigin.elapsedNow().inWholeMilliseconds,
                        )
                        false
                    }
                    .pointerInput(interactionRef, monotonicOrigin) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (
                                    event.type == PointerEventType.Press ||
                                        event.type == PointerEventType.Move ||
                                        event.type == PointerEventType.Scroll
                                ) {
                                    interactionRef.markInteraction(
                                        nowMs = monotonicOrigin.elapsedNow().inWholeMilliseconds,
                                        pointerUptimeMs = event.changes.firstOrNull()?.uptimeMillis,
                                    )
                                }
                            }
                        }
                    }
                    .nestedScroll(nestedScrollConnection),
        ) {
            // Full-bleed single-column Document editing (no BSP, no tab bar, no internal windows)
            val canvasScale =
                1f - 0.04f * maxOf(leftDrawerProgress.value, rightDrawerProgress.value)
            Box(
                modifier =
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = canvasScale
                        scaleY = canvasScale
                    },
            ) {
                EditorGridContent(state = state, childContent = childContent)
            }

            // Light gradient scrims fading scrolled content into the background under system bars
            Box(
                modifier =
                    Modifier.align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors =
                                    listOf(
                                        colors.surface,
                                        colors.surface.copy(alpha = 0.85f),
                                        Color.Transparent,
                                    ),
                            ),
                        )
                        .statusBarsPadding()
                        .height(24.dp),
            )
            Box(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors =
                                    listOf(
                                        Color.Transparent,
                                        colors.surface.copy(alpha = 0.85f),
                                        colors.surface,
                                    ),
                            ),
                        )
                        .navigationBarsPadding()
                        .height(24.dp),
            )

            // Security alert banner (if any) below status bar
            if (state.personaAnomalies.isNotEmpty()) {
                PersonaSecurityAlertBanner(
                    state = state,
                    modifier =
                        Modifier.align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 60.dp, start = spacing.sm, end = spacing.sm),
                )
            }

            // Floating top overlay islands (Obsidian-style)
            if (shellHost.embedsTopBarInWindowContent && compactChromeState.areToolbarsVisible) {
                CompactTopOverlayIslands(
                    state = state,
                    onToggleDrawer = { isLeftDrawerOpen = !isLeftDrawerOpen },
                    onOpenDocumentMenu = { isDocumentMenuOpen = true },
                    onOpenPresenceSheet = { isPresenceSheetOpen = true },
                    modifier =
                        Modifier.align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .onSizeChanged { topIslandsHeightPx = it.height }
                            .compactChromeScrollTransform(
                                chromeState = compactChromeState,
                                direction = -1f,
                                barHeightPx = { topIslandsHeightPx },
                                edgeInsetPx = { statusBarInsets.getTop(density).toFloat() },
                            ),
                )
            }

            // Floating bottom navigator island (disappears when editing or scrolled away)
            if (compactChromeState.areToolbarsVisible) {
                AnimatedVisibility(
                    visible = !compactChromeState.isEditingActive,
                    enter =
                        fadeIn(
                            animationSpec =
                                tween(
                                    durationMillis = COMPACT_BOTTOM_NAVIGATOR_ENTER_DURATION_MS,
                                    easing = FastOutSlowInEasing,
                                ),
                        ) +
                            slideInVertically(
                                animationSpec =
                                    tween(
                                        durationMillis = COMPACT_BOTTOM_NAVIGATOR_ENTER_DURATION_MS,
                                        easing = FastOutSlowInEasing,
                                    ),
                            ) {
                                it / 2
                            },
                    exit =
                        fadeOut(
                            animationSpec =
                                tween(
                                    durationMillis = COMPACT_BOTTOM_NAVIGATOR_EXIT_DURATION_MS,
                                    easing = FastOutSlowInEasing,
                                ),
                        ) +
                            slideOutVertically(
                                animationSpec =
                                    tween(
                                        durationMillis = COMPACT_BOTTOM_NAVIGATOR_EXIT_DURATION_MS,
                                        easing = FastOutSlowInEasing,
                                    ),
                            ) {
                                it / 2
                            },
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .onSizeChanged { bottomNavigatorHeightPx = it.height }
                            .compactChromeScrollTransform(
                                chromeState = compactChromeState,
                                direction = 1f,
                                barHeightPx = { bottomNavigatorHeightPx },
                                edgeInsetPx = { navBarInsets.getBottom(density).toFloat() },
                            ),
                ) {
                    CompactBottomNavigatorIsland(
                        state = state,
                        onOpenOpenedDocumentsOverview = { isOpenedDocumentsOverviewOpen = true },
                        onToggleDrawer = { isLeftDrawerOpen = !isLeftDrawerOpen },
                    )
                }
            }

            val drawerWidthPx = (viewportWidthPx * COMPACT_DRAWER_WIDTH_FRACTION).coerceAtLeast(1f)

            if (!isLeftDrawerOpen && !state.isInspectorVisible) {
                CompactEdgeSwipeZones(
                    leftProgress = leftDrawerProgress,
                    rightProgress = rightDrawerProgress,
                    drawerWidthPx = drawerWidthPx,
                    scope = drawerScope,
                    onLeftOpenChange = { shouldOpen -> isLeftDrawerOpen = shouldOpen },
                    onRightOpenChange = { shouldOpen ->
                        if (shouldOpen != state.isInspectorVisible) {
                            state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                        }
                    },
                )
            }

            CompactLeftDrawerOverlay(
                state = state,
                progress = leftDrawerProgress,
                drawerWidthPx = drawerWidthPx,
                scope = drawerScope,
                onDismiss = { isLeftDrawerOpen = false },
            ) {
                ActivitySidebarContent(
                    activity =
                        state.activeActivity.takeUnless { it == ActivityItem.SEARCH }
                            ?: ActivityItem.EXPLORER,
                    state = state,
                    childContent = childContent,
                    onDocumentSelected = { isLeftDrawerOpen = false },
                    selectActiveDocument = true,
                )
            }

            CompactRightDrawerOverlay(
                state = state,
                progress = rightDrawerProgress,
                drawerWidthPx = drawerWidthPx,
                scope = drawerScope,
                onDismiss = {
                    if (state.isInspectorVisible) {
                        state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                    }
                },
            )

            if (isDocumentMenuOpen) {
                val isReadingView = state.activeEditorMode == EditorMode.View
                DocumentContextMenuSheet(
                    state = state,
                    isReadingView = isReadingView,
                    onToggleReadingView = {
                        val nextMode = if (isReadingView) EditorMode.Edit else EditorMode.View
                        state.eventSink(WorkbenchScreen.Event.SetEditorMode(nextMode))
                    },
                    onDismiss = { isDocumentMenuOpen = false },
                )
            }

            if (isPresenceSheetOpen) {
                CollaboratorPresenceSheet(
                    collaborators =
                        visibleTopIslandCollaborators(
                            collaborators = state.collaborators,
                            localUsername = state.localUsername,
                        ),
                    isLocalPresenceBroadcastEnabled = !state.isIncognito,
                    remotePresenceDensity = state.presenceDensity,
                    onToggleLocalPresenceBroadcast = { enabled ->
                        state.eventSink(WorkbenchScreen.Event.ToggleIncognito(!enabled))
                    },
                    onSelectRemotePresenceDensity = { density ->
                        state.eventSink(WorkbenchScreen.Event.SetPresenceDensity(density))
                    },
                    onRevealCursor = {},
                    onFollowCollaborator = {},
                    onStopFollowingCollaborator = {},
                    onDismiss = { isPresenceSheetOpen = false },
                )
            }

            if (isOpenedDocumentsOverviewOpen) {
                CompositionLocalProvider(
                    LocalThumbnailCache provides thumbnailCache,
                    LocalThumbnailTextMeasurer provides thumbnailTextMeasurer,
                ) {
                    OpenedDocumentsOverviewSheet(
                        tabs = state.openTabs,
                        activeTabId = state.activeTabId,
                        activeDocId = state.activeDocId,
                        activeRootId = state.activeRootId,
                        activeDocTypeId = state.activeDocTypeId,
                        activeDocumentTitle = state.activeDocumentTitle,
                        documentPreviews = state.tabContentPreviews,
                        stageAdapters = state.stageAdapters,
                        tabGroups = tabGroups,
                        onTabGroupsChange = { tabGroups = it },
                        itemOrder = overviewItemOrder,
                        onItemOrderChange = { overviewItemOrder = it },
                        scrollState = overviewScrollState,
                        onSelectTab = { tab ->
                            state.eventSink(
                                WorkbenchScreen.Event.SelectDocument(
                                    rootId = tab.rootId.value,
                                    docId = tab.docId.value,
                                ),
                            )
                            isOpenedDocumentsOverviewOpen = false
                        },
                        onCloseTab = { tab ->
                            state.eventSink(WorkbenchScreen.Event.CloseTab(tab.id))
                        },
                        onTogglePinTab = { tab ->
                            if (tab.isPinned) {
                                state.eventSink(WorkbenchScreen.Event.UnpinTab(tab.id))
                            } else {
                                state.eventSink(WorkbenchScreen.Event.PinTab(tab.id))
                            }
                        },
                        onCloseAllTabs = {
                            state.eventSink(WorkbenchScreen.Event.CloseAllTabs)
                            tabGroups = emptyList()
                            overviewItemOrder = emptyList()
                            overviewScrollState.reset()
                            isOpenedDocumentsOverviewOpen = false
                        },
                        onNewDocument = {
                            state.eventSink(WorkbenchScreen.Event.CreateNewDocument)
                            isOpenedDocumentsOverviewOpen = false
                        },
                        onCreateDocument = { title, docTypeId ->
                            state.eventSink(
                                WorkbenchScreen.Event.CreateDocument(
                                    title = title,
                                    docTypeId = docTypeId,
                                ),
                            )
                            isOpenedDocumentsOverviewOpen = false
                        },
                        onDismiss = { isOpenedDocumentsOverviewOpen = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactNavigationDrawer(
    state: WorkbenchScreen.State,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
    ) {
        Box(
            modifier =
                Modifier.fillMaxHeight()
                    .widthIn(max = 320.dp)
                    .fillMaxWidth(0.85f)
                    .background(colors.surfaceSidebar)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Vertical + WindowInsetsSides.Start,
                        ),
                    ),
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                ActivityBar(state = state)
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    ActivitySidebarContent(
                        activity = state.activeActivity,
                        state = state,
                        childContent = childContent,
                        onDocumentSelected = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactInspectorDrawer(
    state: WorkbenchScreen.State,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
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
                    .widthIn(max = 320.dp)
                    .fillMaxWidth(0.85f)
                    .background(colors.surfaceSidebar)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Vertical + WindowInsetsSides.End,
                        ),
                    ),
        ) {
            SecondaryInspectorPanel(
                state = state,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun EditorGridContent(
    state: WorkbenchScreen.State,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
) {
    val latestEventSink by rememberUpdatedState(state.eventSink)
    val onNavEvent: (NavEvent) -> Unit = remember {
        { navEvent ->
            val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
            if (targetScreen is DocumentEditorScreen) {
                latestEventSink(
                    WorkbenchScreen.Event.SelectDocument(
                        rootId = targetScreen.rootId.value.ifEmpty { null },
                        docId = targetScreen.docId.value.ifEmpty { null },
                        initialFragment = targetScreen.initialFragment,
                    ),
                )
            }
        }
    }
    childContent(
        EditorGridScreen(
            initialRootId = state.activeRootId,
            initialDocId = state.activeDocId,
        ),
        "editor-grid",
        onNavEvent,
    )
}

@Composable
private fun ActivitySidebarContent(
    activity: ActivityItem,
    state: WorkbenchScreen.State,
    childContent:
        @Composable
        (screen: Screen, key: String?, onNavEvent: (NavEvent) -> Unit) -> Unit,
    onDocumentSelected: () -> Unit = {},
    selectActiveDocument: Boolean = false,
) {
    when (activity) {
        ActivityItem.EXPLORER -> {
            childContent(
                if (selectActiveDocument) {
                    TreeNavigatorScreen(
                        initialRootId = state.activeRootId,
                        activeRootId = state.activeRootId,
                        activeDocId = state.activeDocId,
                    )
                } else {
                    TreeNavigatorScreen()
                },
                null,
            ) { navEvent ->
                val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                if (targetScreen is DocumentEditorScreen) {
                    state.eventSink(
                        WorkbenchScreen.Event.SelectDocument(
                            rootId = targetScreen.rootId.value,
                            docId = targetScreen.docId.value,
                            initialFragment = targetScreen.initialFragment,
                        ),
                    )
                    onDocumentSelected()
                } else if (targetScreen is RootAccessPolicyScreen) {
                    state.eventSink(
                        WorkbenchScreen.Event.OpenShareRoot(
                            targetScreen.rootId,
                        ),
                    )
                }
            }
        }

        ActivityItem.SEARCH -> {
            childContent(
                OmnisearchScreen(),
                null,
            ) { navEvent ->
                val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                if (targetScreen is DocumentEditorScreen) {
                    state.eventSink(
                        WorkbenchScreen.Event.SelectDocument(
                            rootId = targetScreen.rootId.value,
                            docId = targetScreen.docId.value,
                            initialFragment = targetScreen.initialFragment,
                        ),
                    )
                    onDocumentSelected()
                }
            }
        }

        ActivityItem.KEYRING -> {
            childContent(
                PeerKeyringScreen,
                null,
            ) { navEvent ->
                val targetScreen = (navEvent as? NavEvent.GoTo)?.screen
                if (targetScreen is DevicePairingScreen) {
                    // Handle pairing navigation
                }
            }
        }
    }
}
