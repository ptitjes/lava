@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.screens.editor.toolbar

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.resources.Res
import io.github.ptitjes.lava.resources.ic_callout
import io.github.ptitjes.lava.resources.ic_checklist
import io.github.ptitjes.lava.resources.ic_code
import io.github.ptitjes.lava.resources.ic_content_copy
import io.github.ptitjes.lava.resources.ic_content_cut
import io.github.ptitjes.lava.resources.ic_content_paste
import io.github.ptitjes.lava.resources.ic_edit
import io.github.ptitjes.lava.resources.ic_filter_center_focus
import io.github.ptitjes.lava.resources.ic_format_clear
import io.github.ptitjes.lava.resources.ic_format_list_bulleted
import io.github.ptitjes.lava.resources.ic_format_list_numbered
import io.github.ptitjes.lava.resources.ic_format_quote
import io.github.ptitjes.lava.resources.ic_groups
import io.github.ptitjes.lava.resources.ic_link
import io.github.ptitjes.lava.resources.ic_redo
import io.github.ptitjes.lava.resources.ic_select_all
import io.github.ptitjes.lava.resources.ic_undo
import io.github.ptitjes.lava.resources.ic_view_sidebar
import io.github.ptitjes.lava.resources.ic_visibility
import io.github.ptitjes.lava.resources.ic_visibility_off
import org.jetbrains.compose.resources.painterResource

/**
 * Material Design vector icons for editor action toolbars, inline action bars, and presence density
 * controls.
 */
@Composable
public fun UndoIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_undo),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun RedoIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_redo),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun LinkIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_link),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ClearFormattingIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_format_clear),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun BulletListIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_format_list_bulleted),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun OrderedListIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_format_list_numbered),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TaskListIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_checklist),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun QuoteIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_format_quote),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CalloutIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_callout),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CodeBlockIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_code),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CutIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_content_cut),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CopyIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_content_copy),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun PasteIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_content_paste),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SelectAllIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_select_all),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun EditModeIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_edit),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ViewModeIcon(
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    Icon(
        painter = painterResource(Res.drawable.ic_visibility),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun PresenceDensityIcon(
    density: PresenceDensity,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    val drawableRes =
        when (density) {
            PresenceDensity.FullAwareness -> Res.drawable.ic_groups
            PresenceDensity.SubtleGutter -> Res.drawable.ic_view_sidebar
            PresenceDensity.DistractionFree -> Res.drawable.ic_filter_center_focus
        }
    Icon(
        painter = painterResource(drawableRes),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun IncognitoIcon(
    isIncognito: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 14.dp,
) {
    val drawableRes =
        if (isIncognito) Res.drawable.ic_visibility_off else Res.drawable.ic_visibility
    Icon(
        painter = painterResource(drawableRes),
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}
