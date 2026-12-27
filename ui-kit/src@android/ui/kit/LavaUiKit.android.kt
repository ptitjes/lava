package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow

@Composable
public actual fun LavaText(
    text: String,
    modifier: Modifier,
    color: Color,
    style: TextStyle,
    maxLines: Int,
    overflow: TextOverflow,
): Unit = MaterialLavaText(text, modifier, color, style, maxLines, overflow)

@Composable
public actual fun LavaButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
): Unit = MaterialLavaButton(onClick, modifier, enabled, content)

@Composable
public actual fun LavaOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    compact: Boolean,
    content: @Composable RowScope.() -> Unit,
): Unit = MaterialLavaOutlinedButton(onClick, modifier, enabled, compact, content)

@Composable
public actual fun LavaTextButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
): Unit = MaterialLavaTextButton(onClick, modifier, enabled, content)


@Composable
public actual fun LavaTextField(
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
): Unit = MaterialLavaTextField(
    state,
    modifier,
    enabled,
    readOnly,
    placeholder,
    leadingIcon,
    trailingIcon,
    outline,
    undecorated,
    singleLine,
    onKeyboardAction,
)

@Composable
public actual fun LavaTextArea(
    state: TextFieldState,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    placeholder: @Composable (() -> Unit)?,
    outline: LavaInputOutline,
    onKeyboardAction: KeyboardActionHandler?,
): Unit = MaterialLavaTextArea(state, modifier, enabled, readOnly, placeholder, outline, onKeyboardAction)

@Composable
public actual fun LavaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    maxHeight: Dp,
    content: LavaMenuScope.() -> Unit,
): Unit = MaterialLavaDropdownMenu(expanded, onDismissRequest, modifier, maxHeight, content)

@Composable
public actual fun LavaProgressIndicator(modifier: Modifier): Unit = MaterialLavaProgressIndicator(modifier)

@Composable
public actual fun LavaSurface(
    modifier: Modifier,
    color: Color,
    contentColor: Color,
    shape: Shape,
    border: BorderStroke?,
    content: @Composable () -> Unit,
): Unit = MaterialLavaSurface(modifier, color, contentColor, shape, border, content)

@Composable
@ReadOnlyComposable
public actual fun lavaContentColor(): Color = materialLavaContentColor()

@Composable
public actual fun ProvideLavaContentColor(
    contentColor: Color,
    content: @Composable () -> Unit,
): Unit = MaterialProvideLavaContentColor(contentColor, content)

@Composable
public actual fun LavaIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
): Unit = MaterialLavaIcon(imageVector, contentDescription, modifier, tint)

@Composable
public actual fun LavaTooltip(
    tooltip: @Composable () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
): Unit = MaterialLavaTooltip(tooltip, modifier, content)

@Composable
public actual fun <T> LavaSegmentedControl(
    segments: List<LavaSegment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
): Unit = MaterialLavaSegmentedControl(segments, selected, onSelect, modifier, enabled)

@Composable
public actual fun LavaIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
): Unit = MaterialLavaIconButton(onClick, modifier, enabled, content)

@Composable
public actual fun LavaSelectableIconButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
): Unit = MaterialLavaSelectableIconButton(selected, onClick, modifier, enabled, content)

@Composable
public actual fun LavaToggleableIconButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
): Unit = MaterialLavaToggleableIconButton(checked, onCheckedChange, modifier, enabled, content)

@Composable
public actual fun LavaCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
): Unit = MaterialLavaCheckbox(checked, onCheckedChange, modifier, enabled)

@Composable
public actual fun LavaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
): Unit = MaterialLavaSwitch(checked, onCheckedChange, modifier, enabled)

@Composable
public actual fun LavaVerticallyScrollableContainer(
    scrollState: ScrollableState,
    modifier: Modifier,
    scrollbarModifier: Modifier,
    reverseLayout: Boolean,
    scrollbarEnabled: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier, content = content)
}
