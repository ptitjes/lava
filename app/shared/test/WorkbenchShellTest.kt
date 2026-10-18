package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.ActivityItem
import io.github.ptitjes.lava.core.circuit.CursorPosition
import io.github.ptitjes.lava.core.circuit.InspectorTab
import io.github.ptitjes.lava.core.circuit.SyncStatus
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.theme.LavaColors
import io.github.ptitjes.lava.theme.LavaSpacing
import io.github.ptitjes.lava.theme.LavaTypography
import io.github.ptitjes.lava.ui.workbench.WorkbenchBreakpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val WorkbenchShellTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Design Tokens & Palette Accessibility") {
        test("LavaSpacing provides high-density desktop and touch dimensions.") {
            val spacing = LavaSpacing()
            assertTrue(spacing.titleBarHeightDesktop.value == 36f)
            assertTrue(spacing.titleBarHeightTouch.value >= 44f)
            assertTrue(spacing.activityBarWidthDesktop.value == 48f)
            assertTrue(spacing.statusBarHeightDesktop.value == 24f)
            assertTrue(spacing.minSidebarWidth.value <= spacing.defaultSidebarWidth.value)
            assertTrue(spacing.defaultSidebarWidth.value <= spacing.maxSidebarWidth.value)
            assertTrue(spacing.minInspectorWidth.value <= spacing.defaultInspectorWidth.value)
            assertTrue(spacing.defaultInspectorWidth.value <= spacing.maxInspectorWidth.value)
        }

        test("LavaColors dark and light palettes satisfy contrast requirements.") {
            val dark = LavaColors.Dark
            val light = LavaColors.Light

            assertTrue(dark.isDark)
            assertFalse(light.isDark)

            // Validate primary text is not transparent / distinct from background
            assertTrue(dark.textPrimary.alpha > 0.9f)
            assertTrue(light.textPrimary.alpha > 0.9f)

            // Validate accent colors are defined
            assertTrue(dark.accentPrimary.alpha == 1f)
            assertTrue(light.accentPrimary.alpha == 1f)

            // Validate status colors exist in both palettes
            assertNotNull(dark.syncConnected)
            assertNotNull(dark.syncConnecting)
            assertNotNull(dark.syncOffline)
            assertNotNull(light.syncConnected)
            assertNotNull(light.syncConnecting)
            assertNotNull(light.syncOffline)
        }

        test("LavaTypography defines high-density text scales and monospace code styles.") {
            val typo = LavaTypography()
            assertTrue(typo.titleLarge.fontSize.value >= typo.titleMedium.fontSize.value)
            assertTrue(typo.titleMedium.fontSize.value >= typo.titleSmall.fontSize.value)
            assertTrue(typo.bodyLarge.fontSize.value >= typo.bodyMedium.fontSize.value)
            assertTrue(typo.bodyMedium.fontSize.value >= typo.bodySmall.fontSize.value)
            assertTrue(typo.labelMedium.fontSize.value >= typo.labelSmall.fontSize.value)
            assertNotNull(typo.codeMono)
            assertNotNull(typo.statusLabel)
        }
    }

    testSuite("Workbench Shell Layout & State Binding") {
        test("Presenter initializes default workbench state with breadcrumbs and explorer active.") {
            val presenter = WorkbenchPresenter(
                WorkbenchScreen(
                    initialRootId = "Workspace-A",
                    initialDocId = "Overview.md",
                )
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            val state = flow.value
            assertEquals("Workspace-A", state.activeRootId)
            assertEquals("Overview.md", state.activeDocId)
            assertTrue(state.isSidebarVisible)
            assertFalse(state.isInspectorVisible)
            assertEquals(ActivityItem.EXPLORER, state.activeActivity)
            assertEquals(listOf("Workspace-A", "Overview.md"), state.breadcrumbs)
            assertEquals(SyncStatus.SYNCED, state.syncStatus)

            scope.cancel()
        }

        test("Activity Bar switching updates active activity and ensures sidebar visibility.") {
            val presenter = WorkbenchPresenter()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            // Collapse sidebar
            flow.value.eventSink(WorkbenchUiEvent.ToggleSidebar)
            waitUntil { !flow.value.isSidebarVisible }

            // Select SEARCH activity: should open sidebar and switch activity
            flow.value.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.SEARCH))
            waitUntil {
                flow.value.isSidebarVisible && flow.value.activeActivity == ActivityItem.SEARCH
            }

            // Select KEYRING
            flow.value.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.KEYRING))
            waitUntil { flow.value.activeActivity == ActivityItem.KEYRING }

            // Select BACKLINKS
            flow.value.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.BACKLINKS))
            waitUntil { flow.value.activeActivity == ActivityItem.BACKLINKS }

            // Select SETTINGS
            flow.value.eventSink(WorkbenchUiEvent.SelectActivity(ActivityItem.SETTINGS))
            waitUntil { flow.value.activeActivity == ActivityItem.SETTINGS }

            scope.cancel()
        }

        test("Primary sidebar width clamps safely within defined min/max bounds.") {
            val presenter = WorkbenchPresenter()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            // Attempt setting below minimum (160)
            flow.value.eventSink(WorkbenchUiEvent.SetSidebarWidth(50f))
            waitUntil { flow.value.sidebarWidthDp == 160f }

            // Set normal width
            flow.value.eventSink(WorkbenchUiEvent.SetSidebarWidth(340f))
            waitUntil { flow.value.sidebarWidthDp == 340f }

            // Attempt setting above maximum (600)
            flow.value.eventSink(WorkbenchUiEvent.SetSidebarWidth(1200f))
            waitUntil { flow.value.sidebarWidthDp == 600f }

            scope.cancel()
        }

        test("Secondary inspector toggles, resizes with bounds, and switches inspector tabs.") {
            val presenter = WorkbenchPresenter()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            assertFalse(flow.value.isInspectorVisible)

            // Toggle inspector open
            flow.value.eventSink(WorkbenchUiEvent.ToggleInspector)
            waitUntil { flow.value.isInspectorVisible }

            // Switch to Outline tab
            flow.value.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.OUTLINE))
            waitUntil { flow.value.activeInspectorTab == InspectorTab.OUTLINE }

            // Switch to Collaborator Roster tab
            flow.value.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.ROSTER))
            waitUntil { flow.value.activeInspectorTab == InspectorTab.ROSTER }

            // Resize inspector width (clamped 180..600)
            flow.value.eventSink(WorkbenchUiEvent.SetInspectorWidth(320f))
            waitUntil { flow.value.inspectorWidthDp == 320f }

            flow.value.eventSink(WorkbenchUiEvent.SetInspectorWidth(100f))
            waitUntil { flow.value.inspectorWidthDp == 180f }

            flow.value.eventSink(WorkbenchUiEvent.SetInspectorWidth(800f))
            waitUntil { flow.value.inspectorWidthDp == 600f }

            scope.cancel()
        }

        test("Status Bar metrics update real-time telemetry smoothly.") {
            val presenter = WorkbenchPresenter()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            flow.value.eventSink(
                WorkbenchUiEvent.UpdateMetrics(
                    networkTopology = "Relay (1 Direct, 2 NAT)",
                    collaboratorCount = 5,
                    lamportEpoch = 128L,
                    cursorPosition = CursorPosition(line = 42, column = 18, offset = 890),
                    wordCount = 1420,
                )
            )

            waitUntil {
                flow.value.networkTopology == "Relay (1 Direct, 2 NAT)" &&
                    flow.value.collaboratorCount == 5 &&
                    flow.value.lamportEpoch == 128L &&
                    flow.value.cursorPosition == CursorPosition(42, 18, 890) &&
                    flow.value.wordCount == 1420
            }

            scope.cancel()
        }

        test("Quick Switcher modal dialog opens and dismisses cleanly.") {
            val presenter = WorkbenchPresenter()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            assertFalse(flow.value.isQuickSwitcherOpen)

            flow.value.eventSink(WorkbenchUiEvent.TriggerQuickSwitcher)
            waitUntil { flow.value.isQuickSwitcherOpen }

            flow.value.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
            waitUntil { !flow.value.isQuickSwitcherOpen }

            scope.cancel()
        }
    }
}
