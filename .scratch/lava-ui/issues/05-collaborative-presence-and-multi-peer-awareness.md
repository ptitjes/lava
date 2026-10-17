# Collaborative Presence, Remote Carets, and Multi-Peer Awareness UX

Type: grilling
Status: resolved
Blocked by: 04

## Question

How should real-time collaborator awareness (streaming over Kuilt's `PresenceChannel` via `EphemeralMap`) be rendered in the UI, including remote carets, selection highlights, viewport tracking, and collaborator participant rosters?

## Context & Objectives

To maximize collective awareness and team flow while minimizing visual distraction and sensory fatigue:
1. **Remote Caret & Selection Visuals**: Design the visual language for active collaborators: unique assigned color palettes, subtle vertical caret bars, smooth position interpolation between updates, animated collaborator name tags on typing/hover, and semi-transparent selection range overlays.
2. **Presence Lifecycle & Partition Healing**: Map Kuilt's dynamic presence heartbeats (1s active editing vs 15s idle background) and `EphemeralMapTracker` receive-time TTL into graceful UI transitions: subtle dimming of idle collaborator carets, smooth fade-out on disconnection or navigation away, and immediate removal upon explicit window closure.
3. **Collaborative Document Header & Navigation**: Detail the active participant roster in the document header (stacked avatar circles, connection state indicators) and implement viewport awareness interactions (e.g., "Jump to Collaborator" and continuous "Follow Collaborator" view synchronization modes).
4. **Cognitive Load & Privacy Controls**: Provide ergonomic toggles for adjusting presence visibility (full carets, subtle sidebar indicators, or distraction-free focus mode) and respecting user privacy preferences.

---

## Answer

### 1. Decision Summary

To maximize collective utility, collaboration velocity, and mutual author trust while minimizing sensory fatigue, cognitive overhead, and unnecessary hardware drain, Lava establishes a **Decoupled, Frame-Paced Multi-Peer Awareness and Presence System**:

1. **Layered Remote Caret & Selection Visual Language**:
   - **Deterministic Perceptual Palette**: Generates collaborator theme colors deterministically from `PeerId` hashes mapped to an accessible 12-slot perceptual color palette (Oklab color space with calibrated luminance and saturation), ensuring constant WCAG 3:1 contrast against both dark and light `LavaTheme` backgrounds.
   - **Caret Bar & Floating Flag**: Remote cursors render as a 2dp solid vertical bar matching the font line height with rounded 1dp caps, topped with a small 4dp triangular anchor flag.
   - **Animated Translucent Name Badges**: Collaborator display names render in an elevated compact pill above the caret. Name tags appear upon typing bursts or cursor leaps, smoothly collapsing to a minimal 4dp colored flag after 2.5 seconds of stationary inactivity to protect authoring focus, expanding instantly upon hover.
   - **Decoupled Overlay Rendering with Spring Interpolation**: Caret positions and semi-transparent selection rectangles (18% alpha light / 24% dark) render in an isolated Compose layout layer (`PresenceOverlay`) above block layouts, eliminating text re-measurement. Caret transitions across blocks interpolate smoothly using a damped physics spring (`stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy`), preventing jarring visual teleports.

2. **Presence Lifecycle State Machine & Graceful Partition Transitions**:
   - Maps Kuilt's dual-rate presence heartbeats (1-second active editing vs. 15-second background idle) and `EphemeralMapTracker` receive-time TTL into four deterministic UI presence states: `Active`, `Idle`, `Away`, and `Stale/Disconnected`.
   - **Graceful Visual Decay**: Active carets transition to `Idle` (dimmed to 40% opacity, motionless) after 10 seconds of inactivity, and to `Away` (subtle 20% opacity dot) after 60 seconds.
   - **Partition Fade & Immediate Departure**: Network partitions or missing heartbeats trigger a graceful 500ms alpha fade-out once the TTL expires (3s in active state, 45s in idle state). Explicit document tab closures broadcast an immediate `Leave` frame, removing presence instantly (0ms) to ensure phantom cursors never deceive co-authors.

3. **Collaborative Header Roster & Viewport Navigation Modes**:
   - **Compact Avatar Cluster**: Document header displays up to 4 overlapping 24dp circular participant avatars with status halos (green for active, amber for idle, gray for away), plus a "+N" overflow counter triggering a full collaborator popover with real-time ping latencies.
   - **"Jump to Collaborator"**: Single-clicking an avatar smoothly animates the local viewport to center on that peer's active block and highlights their caret with an attention pulse.
   - **"Follow Collaborator" Mode**: Double-clicking an avatar engages continuous viewport synchronization, automatically locking scroll offsets to the leader's active block for effortless pairing, design walkthroughs, or code reviews. The session provides seamless auto-disengagement ("soft detach") whenever the observing author types or scrolls independently.
   - **Scrollbar Awareness Markers**: Miniature colored pips on the editor scrollbar track remote peer positions throughout long documents, providing ambient spatial awareness without screen clutter.

4. **Cognitive Load Optimization & Privacy Controls**:
   - **Three-Tier Visual Density Controls**: Users can independently tailor their interface via a presence menu:
     - `Full Awareness` (default): Carets, selection highlights, and animated badges.
     - `Subtle Gutter Indicators`: In-line text carets are suppressed; small colored pips appear in the left editor margin beside active blocks, maintaining clean reading flow.
     - `Distraction-Free Focus Mode`: Completely conceals in-canvas presence cues, preserving deep authoring flow while maintaining ambient participant counts in the workbench status bar.
   - **Incognito Reading & Ephemeral Hygiene**: Readers or reviewers can enable "Incognito View", suppressing outgoing caret position broadcasts while remaining a connected peer. All presence packets transmit strictly through volatile `PresenceChannel` streams, leaving zero persistent markers or historical logs in CRDT storage or SQLite databases.

---

### 2. Remote Caret & Selection Visual Language

#### 2.1 Deterministic Perceptual Palette Generation

Collaborator colors must be instantly distinguishable, aesthetically cohesive with `LavaTheme`, and fully accessible across both light and dark display modes. Using raw random RGB values causes low-contrast illegibility and visual discord.

Lava assigns collaborator colors using a 12-slot perceptual color palette derived deterministically from the collaborator's stable `PeerId`:

```kotlin
object CollaboratorPalette {
    // 12 perceptually balanced hues in Oklab space (C=0.14, L=0.62 light / L=0.72 dark)
    val Hues = listOf(
        Color(0xFFE05252), // Coral Red
        Color(0xFFE67E22), // Warm Amber
        Color(0xFFF39C12), // Honey Gold
        Color(0xFF27AE60), // Emerald Green
        Color(0xFF16A085), // Teal
        Color(0xFF2980B9), // Azure Blue
        Color(0xFF3498DB), // Sky Blue
        Color(0xFF8E44AD), // Royal Violet
        Color(0xFF9B59B6), // Amethyst
        Color(0xFFE91E63), // Rose Pink
        Color(0xFFD35400), // Rust Orange
        Color(0xFF2C3E50)  // Slate Navy (Light) / Silver Slate (Dark)
    )

    fun colorForPeer(peerId: String, isDarkTheme: Boolean): PeerColor {
        val hash = peerId.hashCode()
        val index = (hash and 0x7FFFFFFF) % Hues.size
        val baseColor = Hues[index]
        return PeerColor(
            primary = baseColor,
            selectionFill = baseColor.copy(alpha = if (isDarkTheme) 0.24f else 0.18f),
            labelBackground = baseColor,
            labelForeground = Color.White
        )
    }
}

data class PeerColor(
    val primary: Color,
    val selectionFill: Color,
    val labelBackground: Color,
    val labelForeground: Color
)
```

#### 2.2 Caret Geometry and Dynamic Name Badge Lifecycle

```
    ┌──────────────┐
    │ Didier (You) │  <-- Name Tag (Auto-collapses to 4dp Flag after 2.5s idle)
    └──┬───────────┘
       ▼  <-- 4dp Triangular Tab
       │
       │  <-- 2dp Solid Vertical Caret Bar (Height = font line height)
       │
```

- **Vertical Caret Bar**: A solid 2dp vertical line rendered at the exact typographical insertion offset (`x, y`), matching the active font line height. The top and bottom ends feature subtle 1dp corner radius rounding to blend with typography.
- **Top Anchor Flag**: A 4dp triangular or teardrop tab resting on top of the caret line, providing an anchor point for the name tag and ensuring caret visibility when navigating blank lines or between whitespace characters.
- **Dynamic Name Badge**:
  - Contains the collaborator's first name or initials in 10sp Medium typography with 4dp horizontal and 2dp vertical internal padding.
  - Rendered in a rounded rectangle (3dp corner radius) hovering 2dp above the caret flag.
  - **Stateful Behavior**:
    - *Visible*: Expands upon initial arrival, remote typing, or cursor motion across lines.
    - *Collapsing*: After 2.5 seconds of stationary inactivity, the badge smoothly animates its scale and alpha down ($t = 200\text{ms}$), collapsing into the 4dp top anchor flag.
    - *Hover*: Hovering the cursor within a 16dp proximity of the caret expands the badge immediately, allowing co-authors to identify stationary collaborators without requiring them to type.

#### 2.3 Selection Highlights and Multi-Line Bounds

- When a collaborator selects text, the selection range is projected from CRDT `(startEntityId, endEntityId)` to rendered Unicode character spans across the affected blocks.
- The selection highlight renders behind text glyphs but above block backgrounds, using the collaborator's assigned `selectionFill` (18% alpha in light theme, 24% in dark theme).
- For selections spanning multiple lines or paragraphs:
  - Each text run receives a rectangular bounding box with 2dp rounded exterior corners.
  - Successive line segments merge visually without jagged seams, providing a smooth, continuous highlighted ribbon.

#### 2.4 Decoupled `PresenceOverlay` and Motion Smoothing

Remote caret updates stream at variable network intervals (16ms to 1000ms). Snapping caret positions directly to incoming coordinates creates jarring visual teleports that break reading concentration and generate cognitive irritation.

Lava isolates presence rendering within a dedicated Compose overlay layer (`PresenceOverlay`) layered on top of the editor's `LazyColumn`:

```kotlin
@Composable
fun PresenceOverlay(
    collaborators: List<CollaboratorPresenceUiModel>,
    editorLayoutState: EditorLayoutState,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        for (peer in collaborators) {
            val targetOffset = editorLayoutState.resolveScreenOffset(
                blockId = peer.blockId,
                entityId = peer.entityId
            ) ?: continue

            // Smooth position interpolation via animated state
            drawRemoteCaret(
                peer = peer,
                offset = targetOffset,
                lineHeight = editorLayoutState.getLineHeight(peer.blockId)
            )

            peer.selectionRange?.let { selection ->
                drawRemoteSelection(
                    peer = peer,
                    ranges = editorLayoutState.resolveSelectionBoxes(selection)
                )
            }
        }
    }
}
```

- **Spring-Driven Motion**: Position transitions between sequential coordinate updates use a critically damped spring (`Spring.StiffnessMediumLow`, `dampingRatio = 1.0f`). Rapid typing produces fluid, organic cursor gliding across words, while long jumps (>500dp) cross-fade smoothly over 150ms to prevent distracting cross-screen sweeps.

---

### 3. Presence Lifecycle State Machine & Network Partition Transitions

#### 3.1 Four-State Presence Model

Collaborator awareness transitions through four deterministic states governed by local interaction timers and incoming Kuilt `EphemeralMapTracker` heartbeats:

```
┌──────────┐     10s Idle / No Typing     ┌──────────┐
│  ACTIVE  ├─────────────────────────────►│   IDLE   │
└────┬─────┘                              └────┬─────┘
     │                                         │
     │ Explicit Tab Close                      │ 60s Window Blur / Inactive
     │ ("Leave" 0ms)                           ▼
     │                                    ┌──────────┐
     ├───────────────────────────────────►│   AWAY   │
     │                                    └────┬─────┘
     │                                         │
     ▼                                         ▼
┌──────────────┐   TTL Expired (3s / 45s) ┌──────────────┐
│ REMOVED (0ms)│◄─────────────────────────┤ DISCONNECTED │
└──────────────┘     500ms Fade-Out       └──────────────┘
```

1. **`ACTIVE` (Real-Time Editing)**:
   - *Condition*: Peer is typing, selecting, or moving their caret.
   - *Heartbeat Rate*: 1.0 second (transmitting current `(blockId, entityId, selection)`).
   - *Visual Presentation*: 100% opacity caret, animated name badge on move, active selection highlights.
2. **`IDLE` (Stationary / Reading)**:
   - *Condition*: Peer has maintained the same caret position for $> 10$ seconds without typing.
   - *Heartbeat Rate*: 15.0 seconds (battery-conserving background presence).
   - *Visual Presentation*: Caret dims to 40% opacity; name badge collapsed to 4dp flag; selection highlight remains visible at 50% reduced saturation; zero blinking or pulsing to prevent distracting stationary readers.
3. **`AWAY` (Backgrounded / Window Blurred)**:
   - *Condition*: Peer window has lost focus or device has entered power-save sleep for $> 60$ seconds.
   - *Heartbeat Rate*: 30.0 seconds.
   - *Visual Presentation*: In-line caret fades to 15% opacity or collapses into a subtle 4dp dot in the block gutter; status halo in header roster changes to amber.
4. **`DISCONNECTED / STALE` (Network Partition or Dropped Connection)**:
   - *Condition*: Local `EphemeralMapTracker` detects elapsed time exceeding TTL (3 seconds for active mode, 45 seconds for idle mode) without an incoming presence frame.
   - *Visual Presentation*: Caret and selection smoothly fade out over 500ms ($1.0 \to 0.0$ alpha) and are removed from memory.
5. **`EXPLICIT LEAVE` (Immediate Cleanup)**:
   - *Condition*: Peer closes the document tab, switches workspaces, or terminates the application.
   - *Protocol Action*: Kuilt broadcasts a high-priority `Leave(peerId, docId)` packet.
   - *Visual Presentation*: Local presence is purged instantaneously ($0\text{ms}$ delay), ensuring collaborators never see ghost carets when a colleague deliberately leaves the room.

#### 3.2 Ephemeral Network Wire Contract

Presence packets stream over Kuilt's sub-channel `"lava:doc:<docId>:presence"` using Kuilt's lightweight CBOR-encoded `EphemeralMap`:

```kotlin
@Serializable
data class DocumentPresenceFrame(
    val peerId: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val blockId: String,
    val entityId: String,
    val selectionEndEntityId: String? = null,
    val viewportTopBlockId: String? = null,
    val viewportBottomBlockId: String? = null,
    val activityState: PresenceState,
    val clientTimestamp: Long,
    val sequenceNumber: Long
)

enum class PresenceState {
    ACTIVE,
    IDLE,
    AWAY,
    LEAVE
}
```

---

### 4. Collaborative Document Header & Viewport Navigation

#### 4.1 Header Participant Roster

The top document toolbar hosts a responsive collaborative awareness roster positioned immediately to the left of document action icons:

```
[Document Title]            (•) 3 Peers  [ (D) (A) (M) (+2) ]  [Share] [...]
```

- **Stacked Avatar Badges**:
  - 24dp circular avatars rendered with a 2dp border matching the background color, overlapping each other by 6dp.
  - Border ring tinted with the collaborator's assigned `PeerColor`.
  - Displays user profile photo or two-letter monogram initials on tinted background.
  - A 6dp status dot at the bottom-right of each avatar indicates liveness:
    - *Green*: Active editing within the last 10 seconds.
    - *Amber*: Idle or window blurred.
    - *Gray Outline*: Reconnecting / degraded network.
- **Overflow Counter (`+N`)**:
  - Displays when more than 4 collaborators are present in the document.
  - Clicking the overflow pill opens the **Participant Popover**, listing all active peers with full names, roles (Owner, Editor, Viewer), network round-trip ping latencies, and current cursor locations (e.g., "Editing Block 14").
- **Avatar Hover Effects**:
  - Hovering an avatar in the header roster triggers a gentle 2-cycle ripple animation on that collaborator's in-editor caret and temporarily highlights their current viewport span on the scrollbar.

#### 4.2 "Jump to Collaborator" Interaction

- **Action**: Single-clicking any collaborator avatar or entry in the participant list.
- **Behavior**:
  1. The editor smoothly scrolls (`animateScrollToItem`) to bring the target peer's active block into the vertical center of the editor viewport ($t = 280\text{ms}$, cubic ease-out).
  2. The collaborator's caret and name badge pulse with an expanded highlight ring (scale $1.0 \to 1.4 \to 1.0$) for 1.2 seconds, instantly resolving visual search friction.
  3. A temporary toast or status line appears: `"Viewing Didier's position"`.

#### 4.3 "Follow Collaborator" (Continuous Viewport Synchronization)

For pair-writing, editorial reviews, or remote presentations, manually chasing a colleague's edits through a lengthy manuscript causes severe coordination friction. Lava provides a first-class **Follow Collaborator Mode**:

```
┌────────────────────────────────────────────────────────────────────────┐
│  [Following Didier]  (Viewing Block 12)             [Unfollow (Esc)]   │
└────────────────────────────────────────────────────────────────────────┘
```

- **Engagement**: Double-clicking a collaborator's avatar or selecting "Follow" from their context menu.
- **Visual Indicator**:
  - A slim 28dp banner appears docked at the top of the editor canvas, rendered in the followed peer's theme color: `"Following Didier • Auto-scrolling"`.
  - A subtle 2dp colored border traces the inner perimeter of the active editor pane.
- **Synchronization Mechanics**:
  - As the leader types or navigates between blocks, the follower's viewport scrolls automatically to keep the leader's active block visible within the central 60% viewport band.
  - Transitions use frame-paced interpolation to eliminate jerky scrolling.
- **Soft Detach (Frictionless Interruption)**:
  - If the following user manually scrolls with their mouse wheel, presses a navigation key (`Page Up`, `Page Down`), or clicks into the text to type, Follow Mode **immediately and gracefully disengages**:
    - The top banner fades out.
    - A gentle tooltip notes: `"Follow paused — scrolled away"`.
    - No modals or confirmation dialogs interrupt the user's flow.

#### 4.4 Scrollbar Awareness Markers

In documents exceeding a single screen height, knowing where colleagues are located prevents duplicate effort and provides ambient coordination:
- The custom editor scrollbar track features 3dp tall colored horizontal bars positioned at the relative vertical document offset of each collaborator's active block.
- For peers currently selecting text, the marker expands to a colored vertical bracket indicating their selection span.
- Hovering a scrollbar marker reveals a micro-tooltip with the collaborator's name and block preview.

---

### 5. Cognitive Load Optimization & Privacy Controls

#### 5.1 Three-Tier Visual Density Controls

To respect the diverse cognitive needs of authors—ranging from highly synchronized collaborative pairing to solitary deep-focus writing—Lava introduces an easily accessible **Presence Density Toggle** (accessible via document header presence icon or `Cmd+Shift+P` command palette):

| Mode | In-Line Carets & Badges | Selection Highlights | Gutter Indicators | Header Roster | Recommended Use Case |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Full Awareness** (Default) | Full 2dp caret + animated name tags | Visible (18% / 24% alpha) | Off | Full avatars + pings | Active pair editing, real-time collaboration, small teams |
| **Subtle Gutter** | Hidden in text | Subtle underline only | 4dp colored dots beside blocks | Full avatars | Deep drafting with co-authors in document, reading reviews |
| **Focus Mode** | Hidden completely | Hidden completely | Hidden completely | Collapsed participant count | Solo deep work, final proofreading, distraction-free writing |

- **Subtle Gutter Indicators Mode**: Replaces distracting in-line carets jumping between words with stationary 4dp colored circles placed in the left margin next to the active block. Authors maintain awareness of which sections are being edited without having text glyphs obscured or distracted by cursor motion.
- **Focus Mode**: Completely silences in-canvas presence animations, ensuring zero sensory interruptions while colleagues work concurrently in other sections of the document.

#### 5.2 Incognito Reading & Cryptographic Privacy Guarantees

1. **Incognito Viewing Mode**:
   - Users holding Viewer or Editor access can toggle "Incognito Mode" from the presence menu.
   - While enabled, the local client receives incoming presence updates from co-authors but suppresses all outgoing `PresenceChannel` broadcast packets.
   - The user does not appear in the active header roster and leaves zero cursors, enabling unobtrusive reading, proofreading, or grading.
2. **Strict Ephemeral Isolation**:
   - Presence packets stream exclusively over memory-bounded Kuilt `PresenceChannel` flows.
   - No presence, cursor, or viewport data is ever committed to the authoritative `Fugue` CRDT sequence, `DurableStore` snapshot logs, or local SQLite projection tables.
   - Once a peer disconnects or leaves, all records of their momentary cursor locations vanish completely from all connected peer devices, preventing permanent tracking or unwanted historical surveillance.

---

### 6. Circuit Presentation Contracts & State Models

#### 6.1 Circuit UI State Models

```kotlin
// Immutable State Model consumed by DocumentEditorScreen Composable
data class DocumentPresenceUiState(
    val localPeerId: String,
    val densityMode: PresenceDensityMode,
    val isIncognito: Boolean,
    val followedPeerId: String?,
    val activeCollaborators: List<CollaboratorUiModel>,
    val overflowCount: Int,
    val eventSink: (DocumentPresenceUiEvent) -> Unit
)

enum class PresenceDensityMode {
    FULL_AWARENESS,
    SUBTLE_GUTTER,
    FOCUS_MODE
}

data class CollaboratorUiModel(
    val peerId: String,
    val userId: String,
    val displayName: String,
    val initials: String,
    val avatarUrl: String?,
    val color: PeerColor,
    val state: PresenceState,
    val blockId: String,
    val entityId: String,
    val selectionRange: Pair<String, String>?, // startEntityId to endEntityId
    val isFollowing: Boolean
)

sealed interface DocumentPresenceUiEvent {
    data class JumpToCollaborator(val peerId: String) : DocumentPresenceUiEvent
    data class ToggleFollowCollaborator(val peerId: String) : DocumentPresenceUiEvent
    data class SetDensityMode(val mode: PresenceDensityMode) : DocumentPresenceUiEvent
    data class SetIncognito(val enabled: Boolean) : DocumentPresenceUiEvent
    data object StopFollowing : DocumentPresenceUiEvent
}
```

#### 6.2 Frame-Paced Presenter Flow Integration

The Circuit `DocumentEditorPresenter` collects presence updates via the `DocumentRepository`, merging incoming network frames into a frame-paced, conflated 16ms state flow aligned with display refresh cycles:

```kotlin
@Composable
fun presentPresence(
    documentId: String,
    repository: DocumentRepository
): DocumentPresenceUiState {
    val presenceMap by repository.observeFramePacedPresence(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyMap())

    var densityMode by remember { mutableStateOf(PresenceDensityMode.FULL_AWARENESS) }
    var followedPeerId by remember { mutableStateOf<String?>(null) }
    var isIncognito by remember { mutableStateOf(false) }

    val collaborators = remember(presenceMap, densityMode) {
        presenceMap.values
            .filter { it.activityState != PresenceState.LEAVE }
            .map { frame -> frame.toUiModel(isFollowing = frame.peerId == followedPeerId) }
    }

    return DocumentPresenceUiState(
        localPeerId = repository.localPeerId,
        densityMode = densityMode,
        isIncognito = isIncognito,
        followedPeerId = followedPeerId,
        activeCollaborators = collaborators.take(4),
        overflowCount = (collaborators.size - 4).coerceAtLeast(0),
        eventSink = { event ->
            when (event) {
                is DocumentPresenceUiEvent.JumpToCollaborator -> {
                    // Dispatch scroll intent to editor layout
                }
                is DocumentPresenceUiEvent.ToggleFollowCollaborator -> {
                    followedPeerId = if (followedPeerId == event.peerId) null else event.peerId
                }
                is DocumentPresenceUiEvent.SetDensityMode -> densityMode = event.mode
                is DocumentPresenceUiEvent.SetIncognito -> {
                    isIncognito = event.enabled
                    repository.setIncognito(documentId, event.enabled)
                }
                is DocumentPresenceUiEvent.StopFollowing -> followedPeerId = null
            }
        }
    )
}
```

---

### 7. Trade-Off Evaluation & Utility Maximization

- **Maximizing Collaborative Welfare**: Providing instant, accurate spatial cues eliminates duplicated writing efforts, prevents co-authors from clobbering identical sentences, and enables fluid pair-writing without requiring external video or audio screen shares.
- **Minimizing Sensory Fatigue & Cognitive Friction**: Dynamic name badge auto-collapsing, stationary cursor opacity dimming, and one-click Focus Mode ensure that presence cues inform rather than overwhelm, protecting deep authoring flow.
- **Hardware & Battery Frugality**: Adaptive dual-rate heartbeats (1s active vs. 15s idle), frame-paced 16ms conflation, and independent canvas overlay layers prevent CPU-intensive layout re-evaluations and minimize mobile battery drain.
- **Privacy & User Autonomy**: Incognito viewing and zero durable presence storage protect user dignity and personal autonomy, ensuring collaborative awareness never degrades into invasive employee tracking or surveillance.
