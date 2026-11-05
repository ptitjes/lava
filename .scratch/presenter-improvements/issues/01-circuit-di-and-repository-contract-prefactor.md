# 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**What to build:** All Circuit screens and presenters resolve exclusively through Metro `@CircuitInject` multi-bindings in `AppGraph` without redundant manual composite factories or duplicate manual factory classes, unused dependencies are removed from presenter constructors, and presenters interact solely with domain repository contracts without downcasting to concrete implementations.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `AppGraph` builds the `Circuit` instance solely from Metro-injected `Presenter.Factory` and `Ui.Factory` multi-bound sets without manually constructing composite presenter or UI factory wrappers.
- [ ] Redundant manual `Presenter.Factory` and `Ui.Factory` classes on the Network Diagnostics screen/presenter are removed in favor of `@CircuitInject` generation.
- [ ] Unused constructor dependencies (`AccessRepository` and `IdentityRepository`) and dead share-root dialog state are removed from the Tree Navigator presenter.
- [ ] Domain repository interfaces expose the methods required by presenters (synchronous cached title lookup, `DocumentSession` acquisition, and `Root Content Key` provisioning for shared roots) so no presenter performs unsafe or safe downcasts (`as? Lava*`) to concrete repository classes.
- [ ] Multiplatform dependency graph verification and all existing Circuit presenter test suites pass.
