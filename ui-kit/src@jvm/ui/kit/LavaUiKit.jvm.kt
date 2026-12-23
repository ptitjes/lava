@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.kit

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import io.github.ptitjes.lava.ui.util.shortcutKey
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.foundation.theme.LocalContentColor
import org.jetbrains.jewel.ui.Outline
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.IconButton
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.OutlinedSlimButton
import org.jetbrains.jewel.ui.component.PopupMenu
import org.jetbrains.jewel.ui.component.SegmentedControl
import org.jetbrains.jewel.ui.component.SegmentedControlButtonData
import org.jetbrains.jewel.ui.component.SelectableIconButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.ToggleableIconButton
import org.jetbrains.jewel.ui.component.Tooltip
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.component.separator
import org.jetbrains.jewel.ui.component.styling.ButtonColors
import org.jetbrains.jewel.ui.component.styling.ButtonStyle
import org.jetbrains.jewel.ui.theme.outlinedButtonStyle

@Composable
public actual fun LavaText(
    text: String,
    modifier: Modifier,
    color: Color,
    style: TextStyle,
    maxLines: Int,
    overflow: TextOverflow,
) {
    val resolvedStyle =
        if (style == TextStyle.Default) {
            JewelTheme.defaultTextStyle
        } else {
            JewelTheme.defaultTextStyle.copy(color = Color.Unspecified).merge(style)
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
public actual fun LavaButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    DefaultButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
public actual fun LavaOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    compact: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    if (compact) {
        OutlinedSlimButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}

@Composable
public actual fun LavaTextButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LavaTheme.colors
    val baseStyle = JewelTheme.outlinedButtonStyle
    val textButtonStyle =
        ButtonStyle(
            colors =
                ButtonColors(
                    background = SolidColor(Color.Transparent),
                    backgroundDisabled = SolidColor(Color.Transparent),
                    backgroundFocused = SolidColor(colors.surfaceElevated),
                    backgroundPressed = SolidColor(colors.surfaceElevated),
                    backgroundHovered = SolidColor(colors.surfaceContainer),
                    content = colors.accentPrimary,
                    contentDisabled = colors.textMuted,
                    contentFocused = colors.accentHover,
                    contentPressed = colors.accentHover,
                    contentHovered = colors.accentHover,
                    border = SolidColor(Color.Transparent),
                    borderDisabled = SolidColor(Color.Transparent),
                    borderFocused = SolidColor(colors.borderFocus),
                    borderPressed = SolidColor(Color.Transparent),
                    borderHovered = SolidColor(Color.Transparent),
                ),
            metrics = baseStyle.metrics,
            focusOutlineAlignment = baseStyle.focusOutlineAlignment,
        )

    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        style = textButtonStyle,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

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
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    TextField(
        state = state,
        modifier =
            modifier.lavaTextFieldClipboard(
                state,
                enabled,
                readOnly,
                singleLine,
                clipboard,
                coroutineScope,
            ),
        enabled = enabled,
        readOnly = readOnly,
        onKeyboardAction = onKeyboardAction,
        outline = outline.toJewelOutline(),
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        undecorated = undecorated,
    )
}

@Composable
public actual fun LavaTextArea(
    state: TextFieldState,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    placeholder: @Composable (() -> Unit)?,
    outline: LavaInputOutline,
    onKeyboardAction: KeyboardActionHandler?,
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    TextArea(
        state = state,
        modifier =
            modifier.lavaTextFieldClipboard(
                state,
                enabled,
                readOnly,
                singleLine = false,
                clipboard,
                coroutineScope,
            ),
        enabled = enabled,
        readOnly = readOnly,
        onKeyboardAction = onKeyboardAction,
        outline = outline.toJewelOutline(),
        placeholder = placeholder,
    )
}

private fun LavaInputOutline.toJewelOutline(): Outline =
    when (this) {
        LavaInputOutline.Normal -> Outline.None
        LavaInputOutline.Warning -> Outline.Warning
        LavaInputOutline.Error -> Outline.Error
    }

private fun Modifier.lavaTextFieldClipboard(
    state: TextFieldState,
    enabled: Boolean,
    readOnly: Boolean,
    singleLine: Boolean,
    clipboard: Clipboard,
    coroutineScope: CoroutineScope,
): Modifier {
    val canEdit = !readOnly && enabled
    return onPreviewKeyEvent { event ->
        when (event.toTextFieldAction()) {
            TextFieldKeyAction.SelectAll -> {
                state.edit { selectAll() }
                true
            }

            TextFieldKeyAction.Copy -> {
                state.copySelection(clipboard, coroutineScope)
                true
            }

            TextFieldKeyAction.Cut -> {
                if (canEdit) state.cutSelection(clipboard, coroutineScope)
                canEdit
            }

            TextFieldKeyAction.Paste -> {
                if (canEdit) state.pasteFromClipboard(clipboard, coroutineScope, singleLine)
                canEdit
            }

            null -> false
        }
    }
}

private enum class TextFieldKeyAction {
    SelectAll,
    Copy,
    Cut,
    Paste,
}

private val directKeyActions =
    mapOf(
        Key.Copy to TextFieldKeyAction.Copy,
        Key.Cut to TextFieldKeyAction.Cut,
        Key.Paste to TextFieldKeyAction.Paste,
    )

private val commandKeyActions =
    mapOf(
        Key.A to TextFieldKeyAction.SelectAll,
        Key.C to TextFieldKeyAction.Copy,
        Key.X to TextFieldKeyAction.Cut,
        Key.V to TextFieldKeyAction.Paste,
    )

@OptIn(ExperimentalComposeUiApi::class)
private fun KeyEvent.toTextFieldAction(): TextFieldKeyAction? {
    if (type != KeyEventType.KeyDown) return null
    directKeyActions[key]?.let {
        return it
    }
    val isCommand = (isCtrlPressed || isMetaPressed) && !isAltPressed && !isShiftPressed
    return if (isCommand) commandKeyActions[shortcutKey()] else null
}

private fun TextFieldState.copySelection(
    clipboard: Clipboard,
    coroutineScope: CoroutineScope,
) {
    val selection = selection
    if (selection.collapsed) return
    val selectedText = text.subSequence(selection.min, selection.max).toString()
    coroutineScope.launch {
        clipboard.setClipEntry(createClipEntry(selectedText))
    }
}

private fun TextFieldState.cutSelection(
    clipboard: Clipboard,
    coroutineScope: CoroutineScope,
) {
    val selection = selection
    if (selection.collapsed) return
    copySelection(clipboard, coroutineScope)
    edit { replace(selection.min, selection.max, "") }
}

private fun TextFieldState.pasteFromClipboard(
    clipboard: Clipboard,
    coroutineScope: CoroutineScope,
    singleLine: Boolean,
) {
    coroutineScope.launch {
        val rawPasted = clipboard.readText()
        val pastedText =
            if (singleLine) rawPasted?.replace("\r", "")?.replace("\n", "") else rawPasted
        if (!pastedText.isNullOrEmpty()) {
            edit { replace(selection.min, selection.max, pastedText) }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private suspend fun Clipboard.readText(): String? {
    val transferable = getClipEntry()?.nativeClipEntry as? Transferable ?: return null
    if (!transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) return null
    return try {
        transferable.getTransferData(DataFlavor.stringFlavor) as? String
    } catch (_: UnsupportedFlavorException) {
        null
    } catch (_: IOException) {
        null
    }
}

@Composable
public actual fun LavaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    maxHeight: Dp,
    content: LavaMenuScope.() -> Unit,
) {
    if (!expanded) return
    PopupMenu(
        onDismissRequest = {
            onDismissRequest()
            true
        },
        horizontalAlignment = Alignment.Start,
        modifier = modifier,
        maxHeight = maxHeight,
    ) {
        val jewelScope = this
        val scope =
            object : LavaMenuScope {
                override fun item(
                    modifier: Modifier,
                    enabled: Boolean,
                    destructive: Boolean,
                    onClick: () -> Unit,
                    content: @Composable () -> Unit,
                ) {
                    jewelScope.selectableItem(
                        selected = false,
                        enabled = enabled,
                        onClick = onClick,
                    ) {
                        val wrappedContent: @Composable () -> Unit = {
                            if (destructive) {
                                ProvideLavaContentColor(LavaTheme.colors.error) {
                                    content()
                                }
                            } else {
                                content()
                            }
                        }
                        if (modifier != Modifier) {
                            Box(modifier = modifier) { wrappedContent() }
                        } else {
                            wrappedContent()
                        }
                    }
                }

                override fun selectableItem(
                    selected: Boolean,
                    modifier: Modifier,
                    enabled: Boolean,
                    onClick: () -> Unit,
                    content: @Composable () -> Unit,
                ) {
                    jewelScope.selectableItem(
                        selected = selected,
                        enabled = enabled,
                        onClick = onClick,
                    ) {
                        if (modifier != Modifier) {
                            Box(modifier = modifier) { content() }
                        } else {
                            content()
                        }
                    }
                }

                override fun separator() {
                    jewelScope.separator()
                }
            }
        scope.content()
    }
}

@Composable
public actual fun LavaProgressIndicator(modifier: Modifier) {
    CircularProgressIndicator(modifier = modifier)
}

@Composable
public actual fun LavaSurface(
    modifier: Modifier,
    color: Color,
    contentColor: Color,
    shape: Shape,
    border: BorderStroke?,
    content: @Composable () -> Unit,
) {
    val surfaceModifier =
        modifier.clip(shape).background(color, shape).let {
            if (border != null) it.border(border, shape) else it
        }

    Box(modifier = surfaceModifier) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

@Composable
@ReadOnlyComposable
public actual fun lavaContentColor(): Color = LocalContentColor.current

@Composable
public actual fun ProvideLavaContentColor(
    contentColor: Color,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides contentColor, content = content)
}

@Composable
public actual fun LavaIcon(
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
public actual fun LavaTooltip(
    tooltip: @Composable () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Tooltip(
        tooltip = tooltip,
        modifier = modifier,
        content = content,
    )
}

@Composable
public actual fun <T> LavaSegmentedControl(
    segments: List<LavaSegment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    val buttons = segments.map { segment ->
        SegmentedControlButtonData(
            selected = segment.value == selected,
            content = {
                val segmentModifier =
                    if (segment.testTag != null) {
                        Modifier.testTag(segment.testTag)
                    } else {
                        Modifier
                    }
                val innerContent: @Composable () -> Unit = {
                    Box(modifier = segmentModifier) {
                        if (segment.content != null) {
                            segment.content.invoke()
                        } else if (segment.label != null) {
                            Text(segment.label)
                        }
                    }
                }
                if (segment.tooltip != null) {
                    LavaTooltip(tooltip = { LavaText(segment.tooltip) }) {
                        innerContent()
                    }
                } else {
                    innerContent()
                }
            },
            onSelect = { onSelect(segment.value) },
        )
    }
    SegmentedControl(
        buttons = buttons,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
public actual fun LavaIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    ) {
        content()
    }
}

@Composable
public actual fun LavaSelectableIconButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    SelectableIconButton(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    ) {
        content()
    }
}

@Composable
public actual fun LavaToggleableIconButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    ToggleableIconButton(
        value = checked,
        onValueChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    ) {
        content()
    }
}

@Composable
public actual fun LavaCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange ?: {},
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
public actual fun LavaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    val colors = LavaTheme.colors
    val trackColor =
        when {
            !enabled && checked -> colors.accentPrimary.copy(alpha = 0.45f)
            !enabled -> colors.surfaceElevated.copy(alpha = 0.45f)
            checked -> colors.accentPrimary
            else -> colors.surfaceElevated
        }
    val thumbOffset by animateDpAsState(targetValue = if (checked) 16.dp else 2.dp)
    val clickModifier =
        if (onCheckedChange != null) {
            Modifier.clickable(
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .size(width = 36.dp, height = 20.dp)
                .clip(RoundedCornerShape(50))
                .background(trackColor)
                .then(
                    if (!checked) {
                        Modifier.border(1.dp, colors.borderDefault, RoundedCornerShape(50))
                    } else {
                        Modifier
                    },
                )
                .then(clickModifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier =
                Modifier.offset(x = thumbOffset)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (enabled) 1f else 0.7f)),
        )
    }
}

@Composable
public actual fun LavaVerticallyScrollableContainer(
    scrollState: ScrollableState,
    modifier: Modifier,
    scrollbarModifier: Modifier,
    reverseLayout: Boolean,
    scrollbarEnabled: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    VerticallyScrollableContainer(
        scrollState = scrollState,
        modifier = modifier,
        scrollbarModifier = scrollbarModifier,
        reverseLayout = reverseLayout,
        scrollbarEnabled = scrollbarEnabled,
        content = content,
    )
}
