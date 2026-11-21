package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
) = MaterialLavaText(text, modifier, color, style, maxLines, overflow)

@Composable
public actual fun LavaButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) = MaterialLavaButton(onClick, modifier, enabled, content)

@Composable
public actual fun LavaOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) = MaterialLavaOutlinedButton(onClick, modifier, enabled, content)

@Composable
public actual fun LavaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    placeholder: @Composable (() -> Unit)?,
    singleLine: Boolean,
) = MaterialLavaTextField(value, onValueChange, modifier, enabled, readOnly, placeholder, singleLine)

@Composable
public actual fun LavaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = MaterialLavaDropdownMenu(expanded, onDismissRequest, modifier, content)

@Composable
public actual fun LavaDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) = MaterialLavaDropdownMenuItem(text, onClick, modifier, enabled)

@Composable
public actual fun LavaProgressIndicator(modifier: Modifier) = MaterialLavaProgressIndicator(modifier)

@Composable
public actual fun LavaSurface(
    modifier: Modifier,
    color: Color,
    contentColor: Color,
    shape: Shape,
    border: BorderStroke?,
    content: @Composable () -> Unit,
) = MaterialLavaSurface(modifier, color, contentColor, shape, border, content)
