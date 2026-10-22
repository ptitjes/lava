# Compose Components & Design Tokens

Guidelines and architectural invariants for authoring Jetpack Compose Multiplatform UI components, applying design tokens, and writing clean semantic UI tests.

## Theme Token Conformance & Magic Numbers

Lava maintains a consistent multiplatform visual hierarchy via centralized design tokens exposed on `LavaTheme`.

### 1. Eliminate Magic Numbers
- **Tokenized Spacing & Sizing**: Derive all paddings, margins, gaps, and structural dimensions from `LavaTheme.spacing` (`spacing.xs`, `spacing.sm`, `spacing.md`, `spacing.lg`, `spacing.titleBarHeightDesktop`, etc.). Avoid hardcoded `dp` literals.
- **Palette Conformance**: Reference colors exclusively through `LavaTheme.colors` (`colors.surface`, `colors.surfaceElevated`, `colors.borderDefault`, `colors.accentPrimary`, `colors.textPrimary`, etc.). Avoid raw `Color(0x...)` or framework defaults.
- **Typography Styles**: Apply text styling strictly from `LavaTheme.typography` (`typography.titleMedium`, `typography.bodyMedium`, `typography.labelSmall`, `typography.codeMono`, etc.). Avoid inline `sp` font size or line height overrides.
- **Semantic Constants**: When an element requires a unique, non-token dimension (such as an animation path or domain-specific ratio), declare a named, private `val` with clear semantic intent at the file level.

```kotlin
// Preferred: Token-driven styling
Box(
    modifier = modifier
        .fillMaxWidth()
        .background(LavaTheme.colors.surfaceElevated)
        .padding(LavaTheme.spacing.md),
) {
    Text(
        text = title,
        style = LavaTheme.typography.titleMedium,
        color = LavaTheme.colors.textPrimary,
    )
}
```

---

## Component Factoring & Reusability

To maintain a cohesive design system and minimize duplication across screens:

1. **Shared Primitives (`io.github.ptitjes.lava.ui.components`)**: Extract recurring UI elements—such as buttons, pill badges, action banners, collapsible drawers, splitters, status indicators, and modal dialogs—into the `io.github.ptitjes.lava.ui.components` package.
2. **Modifier Propagation**: Every composable component must accept an optional `modifier: Modifier = Modifier` parameter and apply it to its root layout element. This allows parent containers and test harnesses to position, pad, or decorate the component without altering its internal logic.
3. **Stateless Visual Primitives**: Separate stateful screen presenters from stateless rendering components. Render purely from input state data classes and route user actions through event sink lambdas.

---

## Clean Semantic UI Testing

UI tests should interact with the component hierarchy in the same manner as assistive technologies and end users.

### 1. Semantic-First Node Selection
Query nodes using natural user-facing semantics:
- **Text & Labels**: `onNodeWithText("...")`, `hasText("...")`
- **Content Descriptions**: `onNodeWithContentDescription("...")`, `hasContentDescription("...")`
- **Roles & States**: `hasRole(...)`, `isToggleable()`, `isSelected()`

### 2. Zero Hardcoded Test Tags in Production
- **Clean Compose Trees**: Do not place `.testTag("...")` modifiers inside production component implementations. This prevents test metadata from polluting the runtime semantic tree of the running application.
- **External Test Tag Injection**: When testing non-text or abstract UI elements where semantic matchers are insufficient, inject test tags from the test case via the component's `modifier` parameter:

```kotlin
// In test suite
runComposeUiTest {
    setContent {
        LavaTheme {
            ActionCard(
                state = cardState,
                modifier = Modifier.testTag("target_action_card"),
            )
        }
    }

    onNodeWithTag("target_action_card").performClick()
}
```

---

## Authoritative References

- **Design System & Shell Anatomy**: [`docs/adr/0009-shell-layout-workbench-and-design-system.md`](../adr/0009-shell-layout-workbench-and-design-system.md)
- **UI Architecture & Circuit**: [`docs/adr/0008-ui-architecture-circuit-and-crdt-state-binding.md`](../adr/0008-ui-architecture-circuit-and-crdt-state-binding.md)
- **Theme Definitions**: `app/shared/src/ui/theme/` (`LavaTheme.kt`, `LavaColors.kt`, `LavaSpacing.kt`, `LavaTypography.kt`)
