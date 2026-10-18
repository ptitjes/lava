# 12: Collaborative Header Roster, Follow Mode, and Cognitive Presence Density

**What to build:** A collaborative document header participant roster with connection halos and ping latencies, Jump and Follow viewport synchronization modes, scrollbar awareness markers, and three-tier cognitive presence density controls with Incognito reading mode.

**Blocked by:** 11: Frame-Paced Remote Caret Overlay and Spring Motion Interpolation

**Status:** resolved

- [x] Document toolbar displays an avatar cluster of active collaborators with activity halos, ping latency metrics, and overflow counters.
- [x] Single-clicking an avatar centers the viewport on that collaborator's active block with a temporary focus pulse.
- [x] Double-clicking engages continuous Follow Mode, locking viewport scrolling to the presenter's position until local scrolling or typing softly disengages it.
- [x] Scrollbar awareness markers display collaborator positions along the length of the document.
- [x] Users can toggle presence density between Full Awareness, Subtle Gutter Indicators, and Distraction-Free Focus Mode, or enable Incognito Reading to observe without broadcasting cursors.

## Resolution

### Summary of Changes
- Implemented `CollaboratorHeaderRoster` displaying active collaborators with activity halos, ping latency metrics, overflow dropdowns, and scrollbar awareness markers.
- Added Jump to Collaborator viewport focusing and continuous Follow Mode with soft disengagement upon user interaction.
- Implemented three-tier cognitive presence density controls (Full Awareness, Subtle Gutters, Focus Mode) and Incognito reading mode.
- Authored comprehensive test suites in `CollaborativeHeaderRosterAndFollowModeTest` and `CollaborativeHeaderRosterUiTest`.

### Key Files Touched
- `app/shared/src/ui/editor/CollaboratorHeaderRoster.kt`: Header avatar cluster, overflow popup, follow mode banner, and scrollbar markers.
- `app/shared/src/ui/editor/DocumentEditorView.kt`: Viewport integration for jump/follow scrolling and presence density filtering.
- `core/src/circuit/DocumentEditorContract.kt`: Circuit presenter state and event models for follow mode, roster management, and presence density.
- `core/test/CollaborativeHeaderRosterAndFollowModeTest.kt`: Unit tests for avatar roster calculation, follow mode transitions, and presence density modes.
- `app/shared/test/CollaborativeHeaderRosterUiTest.kt`: UI tests verifying avatar cluster rendering, density states, and marker positioning.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
- Command: `./kotlin test -m core -p jvm`
- Result: All tests passed with zero failures across all test suites.
