@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public expect fun LavaText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = TextStyle.Default,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
)

@Composable
public expect fun LavaButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
)

@Composable
public expect fun LavaOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    content: @Composable RowScope.() -> Unit,
)

@Composable
public expect fun LavaTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
)

public enum class LavaInputOutline {
    Normal,
    Warning,
    Error,
}

public interface LavaMenuScope {
    public fun item(
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        destructive: Boolean = false,
        onClick: () -> Unit,
        content: @Composable () -> Unit,
    )

    public fun selectableItem(
        selected: Boolean,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        onClick: () -> Unit,
        content: @Composable () -> Unit,
    )

    public fun separator()
}

public fun LavaMenuScope.destructiveItem(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    item(
        modifier = modifier,
        enabled = enabled,
        destructive = true,
        onClick = onClick,
        content = content,
    )
}

@Composable
public expect fun LavaTextField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    outline: LavaInputOutline = LavaInputOutline.Normal,
    undecorated: Boolean = false,
    singleLine: Boolean = true,
    onKeyboardAction: KeyboardActionHandler? = null,
)

@Composable
public expect fun LavaTextArea(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    placeholder: @Composable (() -> Unit)? = null,
    outline: LavaInputOutline = LavaInputOutline.Normal,
    onKeyboardAction: KeyboardActionHandler? = null,
)

@Composable
public expect fun LavaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: Dp = Dp.Unspecified,
    content: LavaMenuScope.() -> Unit,
)

@Composable
public expect fun LavaProgressIndicator(
    modifier: Modifier = Modifier,
)

@Composable
public expect fun LavaSurface(
    modifier: Modifier = Modifier,
    color: Color = LavaTheme.colors.surface,
    contentColor: Color = LavaTheme.colors.textPrimary,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    content: @Composable () -> Unit,
)

@Composable @ReadOnlyComposable public expect fun lavaContentColor(): Color

@Composable
public expect fun ProvideLavaContentColor(
    contentColor: Color,
    content: @Composable () -> Unit,
)

@Composable
public expect fun LavaIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
)

@Composable
public expect fun LavaTooltip(
    tooltip: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
)

public data class LavaSegment<T>(
    val value: T,
    val label: String? = null,
    val tooltip: String? = null,
    val testTag: String? = null,
    val enabled: Boolean = true,
    val content: (@Composable () -> Unit)? = null,
)

@Composable
public expect fun <T> LavaSegmentedControl(
    segments: List<LavaSegment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
)

@Composable
public expect fun LavaIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
)

@Composable
public expect fun LavaSelectableIconButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
)

@Composable
public expect fun LavaToggleableIconButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
)

@Composable
public expect fun LavaCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
)

@Composable
public expect fun LavaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
)

/**
 * Vertically scrollable container that renders a native desktop vertical scrollbar (via Jewel on
 * JVM) when [scrollState] can scroll, and wraps [content] in a [Box] on other platforms.
 *
 * This container does not attach a scroll modifier itself; pass the same [scrollState] to the
 * scrollable child (such as a `LazyColumn`) inside [content].
 */
@Composable
public expect fun LavaVerticallyScrollableContainer(
    scrollState: ScrollableState,
    modifier: Modifier = Modifier,
    scrollbarModifier: Modifier = Modifier,
    reverseLayout: Boolean = false,
    scrollbarEnabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
)

@Composable
internal fun MaterialLavaText(
    text: String,
    modifier: Modifier,
    color: Color,
    style: TextStyle,
    maxLines: Int,
    overflow: TextOverflow,
) {
    val resolvedStyle =
        if (style == TextStyle.Default) {
            LocalTextStyle.current
        } else {
            LocalTextStyle.current.copy(color = Color.Unspecified).merge(style)
        }
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = resolvedStyle,
        maxLines = maxLines,
        overflow = overflow,
    )
}

@Composable
internal fun MaterialLavaButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        content = content,
    )
}

@Composable
internal fun MaterialLavaOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    compact: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    if (compact) {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.defaultMinSize(minWidth = 1.dp, minHeight = 24.dp),
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            content = content,
        )
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            content = content,
        )
    }
}

@Composable
internal fun MaterialLavaTextButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        content = content,
    )
}

@Composable
internal fun MaterialLavaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    placeholder: @Composable (() -> Unit)?,
    singleLine: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        placeholder = placeholder,
        singleLine = singleLine,
    )
}

internal sealed interface MaterialMenuEntry {
    data class Item(
        val modifier: Modifier,
        val enabled: Boolean,
        val destructive: Boolean,
        val onClick: () -> Unit,
        val content: @Composable () -> Unit,
    ) : MaterialMenuEntry

    data class SelectableItem(
        val selected: Boolean,
        val modifier: Modifier,
        val enabled: Boolean,
        val onClick: () -> Unit,
        val content: @Composable () -> Unit,
    ) : MaterialMenuEntry

    data object Separator : MaterialMenuEntry
}

@Composable
internal fun MaterialLavaTextField(
    state: TextFieldState,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    placeholder: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?,
    trailingIcon: @Composable (() -> Unit)?,
    outline: LavaInputOutline,
    undecorated: Boolean,
    singleLine: Boolean,
    onKeyboardAction: KeyboardActionHandler?,
) {
    val lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.Default
    if (undecorated) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leadingIcon?.invoke()
            BasicTextField(
                state = state,
                modifier = Modifier.weight(1f),
                enabled = enabled,
                readOnly = readOnly,
                textStyle =
                    LavaTheme.typography.bodyMedium.copy(color = LavaTheme.colors.textPrimary),
                lineLimits = lineLimits,
                onKeyboardAction = onKeyboardAction,
                cursorBrush = SolidColor(LavaTheme.colors.accentPrimary),
                decorator = { innerTextField ->
                    if (state.text.isEmpty() && placeholder != null) {
                        placeholder()
                    }
                    innerTextField()
                },
            )
            trailingIcon?.invoke()
        }
    } else {
        OutlinedTextField(
            state = state,
            modifier = modifier,
            enabled = enabled,
            readOnly = readOnly,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            isError = outline == LavaInputOutline.Error,
            lineLimits = lineLimits,
            onKeyboardAction = onKeyboardAction,
        )
    }
}

@Composable
internal fun MaterialLavaTextArea(
    state: TextFieldState,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    placeholder: @Composable (() -> Unit)?,
    outline: LavaInputOutline,
    onKeyboardAction: KeyboardActionHandler?,
) {
    OutlinedTextField(
        state = state,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        placeholder = placeholder,
        isError = outline == LavaInputOutline.Error,
        lineLimits = TextFieldLineLimits.MultiLine(),
        onKeyboardAction = onKeyboardAction,
    )
}

@Composable
internal fun MaterialLavaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    maxHeight: Dp,
    content: LavaMenuScope.() -> Unit,
) {
    val entries = buildList {
        val scope =
            object : LavaMenuScope {
                override fun item(
                    modifier: Modifier,
                    enabled: Boolean,
                    destructive: Boolean,
                    onClick: () -> Unit,
                    content: @Composable () -> Unit,
                ) {
                    add(MaterialMenuEntry.Item(modifier, enabled, destructive, onClick, content))
                }

                override fun selectableItem(
                    selected: Boolean,
                    modifier: Modifier,
                    enabled: Boolean,
                    onClick: () -> Unit,
                    content: @Composable () -> Unit,
                ) {
                    add(
                        MaterialMenuEntry.SelectableItem(
                            selected,
                            modifier,
                            enabled,
                            onClick,
                            content,
                        ),
                    )
                }

                override fun separator() {
                    add(MaterialMenuEntry.Separator)
                }
            }
        scope.content()
    }
    val menuModifier =
        if (maxHeight != Dp.Unspecified) {
            modifier.heightIn(max = maxHeight)
        } else {
            modifier
        }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = menuModifier,
    ) {
        entries.forEach { entry ->
            when (entry) {
                is MaterialMenuEntry.Item ->
                    DropdownMenuItem(
                        text = {
                            if (entry.destructive) {
                                CompositionLocalProvider(
                                    LocalContentColor provides LavaTheme.colors.error,
                                ) {
                                    entry.content()
                                }
                            } else {
                                entry.content()
                            }
                        },
                        onClick = entry.onClick,
                        modifier = entry.modifier,
                        enabled = entry.enabled,
                    )
                is MaterialMenuEntry.SelectableItem ->
                    DropdownMenuItem(
                        text = entry.content,
                        onClick = entry.onClick,
                        modifier = entry.modifier,
                        enabled = entry.enabled,
                    )
                MaterialMenuEntry.Separator -> HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun MaterialLavaProgressIndicator(modifier: Modifier) {
    CircularProgressIndicator(modifier = modifier)
}

@Composable
internal fun MaterialLavaSurface(
    modifier: Modifier,
    color: Color,
    contentColor: Color,
    shape: Shape,
    border: BorderStroke?,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = color,
        contentColor = contentColor,
        border = border,
        content = content,
    )
}

@Composable
@ReadOnlyComposable
internal fun materialLavaContentColor(): Color = LocalContentColor.current

@Composable
internal fun MaterialProvideLavaContentColor(
    contentColor: Color,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides contentColor, content = content)
}

@Composable
internal fun MaterialLavaIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
) {
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaterialLavaTooltip(
    tooltip: @Composable () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    @Suppress("DEPRECATION")
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(),
        tooltip = {
            PlainTooltip(
                shape = RoundedCornerShape(4.dp),
                containerColor = colors.surfaceElevated,
                contentColor = colors.textPrimary,
                modifier = Modifier.border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp)),
            ) {
                tooltip()
            }
        },
        state = rememberTooltipState(),
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun <T> MaterialLavaSegmentedControl(
    segments: List<LavaSegment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        SingleChoiceSegmentedButtonRow(modifier = modifier) {
            segments.forEachIndexed { index, segment ->
                val buttonModifier =
                    if (segment.testTag != null) {
                        Modifier.testTag(segment.testTag)
                    } else {
                        Modifier
                    }
                val isIconOnly = segment.content != null && segment.label == null
                val labelContent: @Composable () -> Unit = {
                    val innerContent: @Composable () -> Unit = {
                        if (segment.content != null) {
                            segment.content.invoke()
                        } else if (segment.label != null) {
                            Text(
                                text = segment.label,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (segment.tooltip != null) {
                        LavaTooltip(tooltip = { LavaText(segment.tooltip) }) {
                            innerContent()
                        }
                    } else {
                        innerContent()
                    }
                }
                SegmentedButton(
                    selected = segment.value == selected,
                    onClick = { onSelect(segment.value) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = segments.size),
                    modifier = buttonModifier,
                    enabled = enabled && segment.enabled,
                    contentPadding =
                        if (isIconOnly) {
                            PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        } else {
                            SegmentedButtonDefaults.ContentPadding
                        },
                    icon =
                        if (isIconOnly) {
                            {}
                        } else {
                            { SegmentedButtonDefaults.Icon(segment.value == selected) }
                        },
                    label = labelContent,
                )
            }
        }
    }
}

@Composable
internal fun MaterialLavaIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        content = content,
    )
}

@Composable
internal fun MaterialLavaSelectableIconButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            selected = selected,
            onClick = onClick,
            modifier = modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp),
            enabled = enabled,
            shape = RoundedCornerShape(4.dp),
            color = if (selected) colors.accentSelected else Color.Transparent,
            contentColor = if (enabled) colors.textPrimary else colors.textMuted,
        ) {
            Box(contentAlignment = Alignment.Center) {
                content()
            }
        }
    }
}

@Composable
internal fun MaterialLavaToggleableIconButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    IconToggleButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        content = content,
    )
}

@Composable
internal fun MaterialLavaCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
internal fun MaterialLavaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
public fun LavaHorizontalDivider(
    modifier: Modifier = Modifier,
    color: Color = LavaTheme.colors.borderSubtle,
    thickness: Dp = 1.dp,
) {
    HorizontalDivider(
        modifier = modifier,
        color = color,
        thickness = thickness,
    )
}
