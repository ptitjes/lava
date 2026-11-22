package io.github.ptitjes.lava.ui.screens.workbench.islands

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.screens.workbench.ActivityItem
import io.github.ptitjes.lava.ui.screens.workbench.InspectorTab
import io.github.ptitjes.lava.ui.theme.LavaColors

/** Visual design tokens sampled from IntelliJ IDEA 2026.3 Islands Dark theme. */
internal object IslandsTokens {
    // Outer frame canvas (#26282C) & top-left workspace gradient tint
    val OuterCanvas: Color = Color(0xFF26282C)
    val ToolbarGradientStart: Color = Color(0xFF2C3141)
    val ToolbarGradientEnd: Color = Color(0xFF26282C)

    // Floating Island surfaces
    val IslandSurface: Color = Color(0xFF191A1C)
    val IslandBezelBorder: Color = Color(0xFF161719)
    val EditorViewportSurface: Color = Color(0xFF1E1F22)
    val InnerCardSurface: Color = Color(0xFF212326)
    val InnerCardBorder: Color = Color(0xFF2B2D34)

    // Interactive pills & selection tokens
    val RailActivePill: Color = Color(0xFF3871E1)
    val RailHoverPill: Color = Color(0xFF32353B)
    val TreeSelectedPill: Color = Color(0xFF2A4371)
    val TreeHoverPill: Color = Color(0xFF222429)
    val TabActivePill: Color = Color(0xFF26282C)
    val TabActiveBorder: Color = Color(0xFF3E414A)
    val TabHoverPill: Color = Color(0xFF222428)
    val ToolbarPillSurface: Color = Color(0xFF2E3138)
    val OmnibarSurface: Color = Color(0xFF1E1F22)
    val OmnibarBorder: Color = Color(0xFF383B42)
    val HairlineDivider: Color = Color(0xFF2B2D33)
    val SplitSeamColor: Color = Color(0xFF26282C)

    // Text & Status accents
    val TextPrimary: Color = Color(0xFFDFE1E5)
    val TextSelected: Color = Color(0xFFF3F5F8)
    val TextSecondary: Color = Color(0xFF9DA0A8)
    val TextMuted: Color = Color(0xFF6F737A)
    val TextModified: Color = Color(0xFFC89B7B)
    val AccentBlue: Color = Color(0xFF3871E1)
    val WorkspaceBadgeStart: Color = Color(0xFF3574F0)
    val WorkspaceBadgeEnd: Color = Color(0xFF6B57FF)
    val TrafficLightClose: Color = Color(0xFFFF5F56)
    val TrafficLightMinimize: Color = Color(0xFFFFBD2E)
    val TrafficLightZoom: Color = Color(0xFF27C93F)

    // Geometry & sizing tokens
    val IslandCornerRadius: Dp = 10.dp
    val CardCornerRadius: Dp = 8.dp
    val PillCornerRadius: Dp = 7.dp
    val SmallCornerRadius: Dp = 6.dp
    val IslandGap: Dp = 6.dp
    val IslandBodyTopPadding: Dp = 2.dp
    val IslandBodyBottomPadding: Dp = 5.dp
    val SplitSeamWidth: Dp = 3.dp
    val MainToolbarHeight: Dp = 40.dp
    val ToolRailWidth: Dp = 36.dp
    val StatusBarHeight: Dp = 26.dp
    val IslandHeaderHeight: Dp = 34.dp
    val TabStripHeight: Dp = 38.dp
    val LeftIslandWidth: Dp = 248.dp
    val RightIslandWidth: Dp = 280.dp
    val RailButtonSize: Dp = 28.dp
    val OmnibarWidth: Dp = 276.dp
    val OmnibarHeight: Dp = 26.dp
    val TreeRowHeight: Dp = 26.dp
}

/** [LavaColors] tuned for IntelliJ IDEA Islands Dark so embedded Lava editors match seamlessly. */
internal val IslandsDarkLavaColors: LavaColors =
    LavaColors.Dark.copy(
        surface = IslandsTokens.EditorViewportSurface,
        surfaceContainer = IslandsTokens.InnerCardSurface,
        surfaceElevated = IslandsTokens.ToolbarPillSurface,
        surfaceSidebar = IslandsTokens.IslandSurface,
        surfaceActivityBar = IslandsTokens.OuterCanvas,
        surfaceTitleBar = IslandsTokens.IslandSurface,
        surfaceStatusBar = IslandsTokens.OuterCanvas,
        surfaceOverlay = IslandsTokens.ToolbarPillSurface,
        borderSubtle = IslandsTokens.HairlineDivider,
        borderDefault = IslandsTokens.TabActiveBorder,
        accentPrimary = IslandsTokens.AccentBlue,
        accentSelected = IslandsTokens.TreeSelectedPill,
        textPrimary = IslandsTokens.TextPrimary,
        textSecondary = IslandsTokens.TextSecondary,
        textMuted = IslandsTokens.TextMuted,
        splitterDefault = IslandsTokens.OuterCanvas,
    )

internal enum class MockDocKind {
    MARKDOWN_LD,
    MARKDOWN,
    PLAIN_TEXT,
}

internal data class MockTreeEntry(
    val id: String,
    val label: String,
    val depth: Int,
    val isFolder: Boolean = false,
    val isRoot: Boolean = false,
    val isShared: Boolean = false,
    val isExpanded: Boolean = true,
    val isModified: Boolean = false,
    val badge: String? = null,
    val kind: MockDocKind = MockDocKind.MARKDOWN_LD,
    val docId: String? = null,
)

internal data class MockTab(
    val id: String,
    val docId: String,
    val title: String,
    val kind: MockDocKind,
    val isPinned: Boolean = false,
    val isModified: Boolean = false,
)

internal data class MockOutlineHeading(
    val level: Int,
    val title: String,
    val blockIndex: Int,
)

internal data class MockCollaborator(
    val initials: String,
    val name: String,
    val device: String,
    val status: String,
    val pingMs: Int,
    val colorSlot: Int,
    val isLocal: Boolean = false,
)

internal data class IslandsMockupState(
    val activeLeftActivity: ActivityItem = ActivityItem.EXPLORER,
    val isLeftIslandVisible: Boolean = true,
    val activeInspectorTab: InspectorTab = InspectorTab.OUTLINE,
    val isRightIslandVisible: Boolean = true,
    val isSplitView: Boolean = false,
    val primaryTabs: List<MockTab> = IslandsSampleData.initialPrimaryTabs,
    val activePrimaryTabId: String = "tab-hqbd",
    val secondaryTabs: List<MockTab> = IslandsSampleData.initialSecondaryTabs,
    val activeSecondaryTabId: String = "tab-arch",
    val selectedOutlineIndex: Int = 0,
) {
    val activePrimaryDocId: String
        get() =
            primaryTabs.firstOrNull { it.id == activePrimaryTabId }?.docId
                ?: primaryTabs.firstOrNull()?.docId
                ?: IslandsSampleData.DOC_HQBD

    val activeSecondaryDocId: String
        get() =
            secondaryTabs.firstOrNull { it.id == activeSecondaryTabId }?.docId
                ?: secondaryTabs.firstOrNull()?.docId
                ?: IslandsSampleData.DOC_ARCH
}

internal object IslandsSampleData {
    const val DOC_HQBD: String = "doc-6606"
    const val DOC_ARCH: String = "doc-arch"
    const val DOC_CRDT: String = "doc-crdt"
    const val DOC_UNTITLED: String = "doc-untitled"

    val treeEntries: List<MockTreeEntry> =
        listOf(
            MockTreeEntry(
                id = "root-main",
                label = "MainWorkspace",
                depth = 0,
                isRoot = true,
                isShared = true,
                badge = "Share",
            ),
            MockTreeEntry(
                id = "folder-docs",
                label = "docs",
                depth = 1,
                isFolder = true,
            ),
            MockTreeEntry(
                id = "file-hqbd",
                label = "HQBD 9000 XT.md",
                depth = 2,
                kind = MockDocKind.MARKDOWN_LD,
                docId = DOC_HQBD,
            ),
            MockTreeEntry(
                id = "file-arch",
                label = "services-architecture.md",
                depth = 2,
                isModified = true,
                kind = MockDocKind.MARKDOWN_LD,
                docId = DOC_ARCH,
            ),
            MockTreeEntry(
                id = "file-crdt",
                label = "crdt-sync-protocol.md",
                depth = 2,
                kind = MockDocKind.MARKDOWN,
                docId = DOC_CRDT,
            ),
            MockTreeEntry(
                id = "folder-drafts",
                label = "drafts",
                depth = 1,
                isFolder = true,
            ),
            MockTreeEntry(
                id = "file-untitled",
                label = "Untitled.md",
                depth = 2,
                kind = MockDocKind.MARKDOWN,
                docId = DOC_UNTITLED,
            ),
            MockTreeEntry(
                id = "root-team",
                label = "team-roadmap",
                depth = 0,
                isRoot = true,
                isShared = true,
                isExpanded = false,
                badge = "Editor",
            ),
        )

    val initialPrimaryTabs: List<MockTab> =
        listOf(
            MockTab(
                id = "tab-hqbd",
                docId = DOC_HQBD,
                title = "HQBD 9000 XT.md",
                kind = MockDocKind.MARKDOWN_LD,
            ),
            MockTab(
                id = "tab-arch",
                docId = DOC_ARCH,
                title = "services-architecture.md",
                kind = MockDocKind.MARKDOWN_LD,
                isPinned = true,
                isModified = true,
            ),
            MockTab(
                id = "tab-untitled",
                docId = DOC_UNTITLED,
                title = "Untitled.md",
                kind = MockDocKind.MARKDOWN,
            ),
        )

    val initialSecondaryTabs: List<MockTab> =
        listOf(
            MockTab(
                id = "tab-split-arch",
                docId = DOC_ARCH,
                title = "services-architecture.md",
                kind = MockDocKind.MARKDOWN_LD,
                isModified = true,
            ),
            MockTab(
                id = "tab-split-crdt",
                docId = DOC_CRDT,
                title = "crdt-sync-protocol.md",
                kind = MockDocKind.MARKDOWN,
            ),
        )

    val collaborators: List<MockCollaborator> =
        listOf(
            MockCollaborator(
                initials = "YO",
                name = "You",
                device = "device-1",
                status = "Local",
                pingMs = 0,
                colorSlot = 0,
                isLocal = true,
            ),
            MockCollaborator(
                initials = "AL",
                name = "Alice",
                device = "device-2",
                status = "Editing",
                pingMs = 12,
                colorSlot = 3,
            ),
            MockCollaborator(
                initials = "BO",
                name = "Bob",
                device = "laptop-eu",
                status = "Idle",
                pingMs = 41,
                colorSlot = 7,
            ),
        )

    fun outlineForDoc(docId: String): List<MockOutlineHeading> =
        when (docId) {
            DOC_HQBD ->
                listOf(
                    MockOutlineHeading(1, "Hyper-Quantum Bagel Defabricator 9000™", 0),
                    MockOutlineHeading(2, "Technical Specifications", 4),
                    MockOutlineHeading(2, "Operating Instructions", 7),
                    MockOutlineHeading(3, "Pre-Toast Safety Checklist", 12),
                )
            DOC_ARCH ->
                listOf(
                    MockOutlineHeading(1, "Lava", 0),
                    MockOutlineHeading(2, "Features", 2),
                    MockOutlineHeading(2, "Sync Topology", 6),
                )
            DOC_CRDT ->
                listOf(
                    MockOutlineHeading(1, "CRDT Sync Protocol", 0),
                    MockOutlineHeading(2, "Causal Compaction", 2),
                )
            else ->
                listOf(
                    MockOutlineHeading(1, "Untitled Notes", 0),
                )
        }

    fun markdownForDoc(docId: String): String =
        when (docId) {
            DOC_HQBD -> HQBD_MARKDOWN
            DOC_ARCH -> ARCH_MARKDOWN
            DOC_CRDT -> CRDT_MARKDOWN
            else -> UNTITLED_MARKDOWN
        }

    private val HQBD_MARKDOWN: String =
        """
        # Hyper-Quantum Bagel Defabricator 9000™

        The **Hyper-Quantum Bagel Defabricator 9000™** is an *interdimensional* countertop appliance designed to toast, slice, and <u>sub-atomically reassemble</u> your breakfast across parallel realities. Say goodbye to ~~uneven browning and cold butter~~ forever with zero-point thermodynamic resonance.

        For warranty inquiries and temporal displacement insurance, visit our [Customer Support Portal](https://quantum-kitchen.dev/support "Galactic Consumer Protection").

        ---

        ## Technical Specifications

        The Defabricator operates on a dual-core `tachyon-induction` grid with continuous wave-function collapse.

        ```json
        {
          "model": "HQBD-9000-XT",
          "power_output": "1.21 Gigawatts",
          "plasma_containment": "Nominal",
          "multiverse_sync_mhz": 432.88
        }
        ```

        ## Operating Instructions

        1. Place a standard multi-grain or everything bagel into the primary containment hopper.
        2. Select your desired target quantum state:
           - Superposed Toasting (both crispy and doughy until observed)
           - Retro-Causal Warmth (toasted five minutes before insertion)
        3. Engage the gravitational clutch and wait for the auditory chime.

        ### Pre-Toast Safety Checklist

        - [x] Antimatter crumb tray securely locked
        - [x] Cream cheese phase-inverter calibrated
        - [ ] Pets and small time travelers safely relocated outside the 5-meter event horizon
        - [ ] Temporal flux capacitor properly grounded

        > [!WARNING]
        > Do not operate in reverse-entropy mode while toasting frozen pastries. Past incidents resulted in warm wheat dough returning to harvest year 1994.

        > [!TIP]
        > Smear butter across the event horizon before initiating tachyon pulse for atomic-level spreadability.

        > "A triumph of domestic physics, though my kitchen now smells faintly of ozone and blueberry."
        > — *Cosmic Cuisine Review*
        """
            .trimIndent()

    private val ARCH_MARKDOWN: String =
        """
        # Lava

        P2P offline-first document sharing and collaborative editing.

        ## Features

        - Users can have **multiple devices** paired via QR code
        - Documents use an `MD-LD CRDT` combining Fugue text and Linked Data annotations
        - Organized into movable document trees across shared and personal roots

        ## Sync Topology

        > [!NOTE]
        > DirectP2P WebSocket sessions replicate deltas incrementally with causal compaction.
        """
            .trimIndent()

    private val CRDT_MARKDOWN: String =
        """
        # CRDT Sync Protocol

        Each replica maintains a monotonic Lamport clock and causal delta log.

        ## Causal Compaction

        Operations stabilize once acknowledged across trusted peer frontiers.
        """
            .trimIndent()

    private val UNTITLED_MARKDOWN: String =
        """
        # Untitled Notes

        Start typing Markdown or use `/` to insert blocks, checklists, or Linked Data assertions.
        """
            .trimIndent()
}
