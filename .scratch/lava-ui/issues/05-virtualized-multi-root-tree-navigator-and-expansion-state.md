# 05: Virtualized Multi-Root Tree Navigator and Expansion State

**What to build:** A high-performance sidebar navigator that projects multiple independent Root hierarchies into a linearized, virtualized list with visual indentation guidelines, persistent folder expansion memory, and keyboard-driven tree traversal.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** ready-for-agent

- [ ] Multiple active Roots project into a single virtualized linearized item stream, measuring only expanded nodes for constant-time scrolling over large hierarchies.
- [ ] Visual indentation guidelines render subtle vertical connecting lines between sibling tree nodes and their parent folder.
- [ ] Folder expansion states persist across application restarts, preserving exact folder open/close topology.
- [ ] Full keyboard navigation supports arrow-key traversal, branch expansion/collapse, selection range shortcuts, and quick preview.
