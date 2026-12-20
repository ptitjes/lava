@file:Suppress("MatchingDeclarationName")

package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ptitjes.lava.ui.theme.LavaTheme

public interface LavaDialogHost {
    @Composable
    public fun Dialog(
        onDismissRequest: () -> Unit,
        title: String,
        subtitle: String?,
        width: Dp,
        modifier: Modifier,
        content: @Composable () -> Unit,
    )
}

public val LocalLavaDialogHost: ProvidableCompositionLocal<LavaDialogHost?> =
    staticCompositionLocalOf {
        null
    }

@Composable
public fun LavaDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    width: Dp = 440.dp,
    content: @Composable () -> Unit,
) {
    LavaBackHandler(enabled = true, onBack = onDismissRequest)
    val host = LocalLavaDialogHost.current
    if (host != null) {
        host.Dialog(
            onDismissRequest = onDismissRequest,
            title = title,
            subtitle = subtitle,
            width = width,
            modifier = modifier,
            content = content,
        )
    } else {
        val colors = LavaTheme.colors
        val typography = LavaTheme.typography
        val spacing = LavaTheme.spacing
        Dialog(
            onDismissRequest = onDismissRequest,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            LavaSurface(
                modifier =
                    modifier
                        .widthIn(max = width)
                        .fillMaxWidth()
                        .padding(spacing.lg)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                onDismissRequest()
                                true
                            } else {
                                false
                            }
                        },
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.borderDefault),
            ) {
                Column(modifier = Modifier.padding(spacing.xl)) {
                    LavaText(
                        text = title,
                        style = typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    if (subtitle != null) {
                        Spacer(modifier = Modifier.height(spacing.xs))
                        LavaText(
                            text = subtitle,
                            style = typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.height(spacing.md))
                    content()
                }
            }
        }
    }
}
