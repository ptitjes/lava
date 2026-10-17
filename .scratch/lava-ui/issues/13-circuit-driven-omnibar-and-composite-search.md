# 13: Circuit-Driven Omnibar with Utility-Calibrated Composite Search

**What to build:** A keyboard-driven Quick Switcher and Omnibar modal triggered via `Cmd+P` / `Cmd+K`, executing debounced composite searches over full-text FTS indices, title prefixes, and path aliases with utility-calibrated ranking and command palette execution.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** ready-for-agent

- [ ] Omnibar modal opens instantly via `Cmd+P` or `Cmd+K` and provides sub-millisecond search suggestions with debounced query execution.
- [ ] Search results rank candidates using composite utility scoring combining exact title prefix, word boundary matches, path alias filters (`@`), normalized BM25 relevance, recency decay, and offline pinned boosts.
- [ ] Search results render highlighted match snippets extracted from full-text indices.
- [ ] Typing `>` switches to command palette mode for keyboard-driven workbench actions and configuration commands.
