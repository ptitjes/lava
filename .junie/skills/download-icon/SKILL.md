---
name: download-icon
description: Download a Material Symbols Outlined Compose Kotlin (.kt) icon and add its ImageVector property to ui-icons.
---

# Download Icon

Use this skill when adding a new icon to `ui-icons`.

## Steps

1. **Fetch the official Material Symbols Outlined Compose Kotlin file** (`24dp`, default style `opsz=24, wght=400, FILL=0, GRAD=0`):
   ```bash
   curl -sL "https://fonts.gstatic.com/render/v1/Material+Symbols+Outlined/24dp/<icon_name>.kt?var=opsz,wght,FILL,GRAD@24,400,0,0"
   ```
   Replace `<icon_name>` with the snake_case Material Symbol name (e.g. `more_vert`, `search`).
   You can adjust `var=opsz,wght,FILL,GRAD@...` if a different optical size, weight, fill, or grade is needed.

2. **Check if the icon already exists** in `ui-icons/src/LavaIcons.kt`, `ui-icons/src/EditorIcons.kt`, or `ui-icons/src/TreeIcons.kt`.

3. **Adapt and add the `ImageVector` property** to the appropriate object (`LavaIcons`, `EditorIcons`, or `TreeIcons`):
   - Keep the generated `ImageVector.Builder` path data directly (no manual SVG-to-viewport conversion needed).
   - Match the repository conventions (`public val <camelCaseName>: ImageVector by lazy { ... }`, `defaultWidth = 24.dp`, `defaultHeight = 24.dp`, `viewportWidth = 24f`, `viewportHeight = 24f`).

4. **Format the module**:
   ```bash
   ./kotlin do ktfmtFormat -m ui-icons
   ```
