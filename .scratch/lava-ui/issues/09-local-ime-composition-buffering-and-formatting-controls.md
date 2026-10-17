# 09: Local Ephemeral IME Composition Buffering and Multi-Modal Formatting Controls

**What to build:** An isolated local IME composition buffer that prevents uncommitted phonetic and dead-key keystrokes from flooding the CRDT, paired with a floating selection formatting toolbar, standard keyboard shortcuts, and inline Markdown auto-transforms with instant backspace reversion.

**Blocked by:** 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation

**Status:** ready-for-agent

- [ ] Uncommitted IME phonetic candidate strokes remain buffered in local transient UI state with visual underlines, broadcasting zero intermediate CRDT operations until candidate confirmation.
- [ ] Confirming an IME composition dispatches an atomic insertion batch to the document sequence.
- [ ] A floating formatting toolbar appears near non-empty text selections providing one-click styling and linking controls.
- [ ] Keyboard shortcuts instantly apply formatting without input latency.
- [ ] Typing Markdown syntax prefixes and delimiters automatically transforms block and inline styles, and pressing Backspace immediately reverts auto-transforms to literal characters.
