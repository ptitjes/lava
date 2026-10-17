# Collaborative Presence, Remote Carets, and Multi-Peer Awareness UX

Type: grilling
Status: unclaimed
Blocked by: 04

## Question

How should real-time collaborator awareness (streaming over Kuilt's `PresenceChannel` via `EphemeralMap`) be rendered in the UI, including remote carets, selection highlights, viewport tracking, and collaborator participant rosters?

## Context & Objectives

To maximize collective awareness and team flow while minimizing visual distraction and sensory fatigue:
1. **Remote Caret & Selection Visuals**: Design the visual language for active collaborators: unique assigned color palettes, subtle vertical caret bars, smooth position interpolation between updates, animated collaborator name tags on typing/hover, and semi-transparent selection range overlays.
2. **Presence Lifecycle & Partition Healing**: Map Kuilt's dynamic presence heartbeats (1s active editing vs 15s idle background) and `EphemeralMapTracker` receive-time TTL into graceful UI transitions: subtle dimming of idle collaborator carets, smooth fade-out on disconnection or navigation away, and immediate removal upon explicit window closure.
3. **Collaborative Document Header & Navigation**: Detail the active participant roster in the document header (stacked avatar circles, connection state indicators) and implement viewport awareness interactions (e.g., "Jump to Collaborator" and continuous "Follow Collaborator" view synchronization modes).
4. **Cognitive Load & Privacy Controls**: Provide ergonomic toggles for adjusting presence visibility (full carets, subtle sidebar indicators, or distraction-free focus mode) and respecting user privacy preferences.
