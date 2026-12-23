@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

public typealias LavaIcons = io.github.ptitjes.lava.ui.icons.LavaIcons

public val LavaLogoImageVector: ImageVector
    get() = io.github.ptitjes.lava.ui.icons.LavaLogoImageVector

@Composable
public fun ExplorerIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.explorer,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun OutlineIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.outline,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SearchIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.search,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun KeyringIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.keyring,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun BacklinksIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.backlinks,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun MoreVerticalIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.moreVertical,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun MenuIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.menu,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SettingsIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.settings,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SyncIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    androidx.compose.foundation.Canvas(modifier = modifier.size(size)) {
        val strokeWidth = 1.4.dp.toPx()
        val inset = strokeWidth
        val arcSize =
            androidx.compose.ui.geometry.Size(
                this.size.width - inset * 2,
                this.size.height - inset * 2,
            )
        val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
        drawArc(
            color = tint,
            startAngle = -45f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style =
                androidx.compose.ui.graphics.drawscope.Stroke(
                    width = strokeWidth,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                ),
        )
        drawArc(
            color = tint,
            startAngle = 135f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style =
                androidx.compose.ui.graphics.drawscope.Stroke(
                    width = strokeWidth,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                ),
        )
    }
}

@Composable
public fun ChevronRightIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.chevronRight,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ChevronLeftIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.chevronLeft,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ChevronDownIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.chevronDown,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun AddIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.add,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun LockIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.lock,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ArrowForwardIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.arrowForward,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun GlobeIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.globe,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SidebarToggleIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.sidebarToggle,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun InspectorToggleIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.inspectorToggle,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CloseIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.close,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun PinIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.pin,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SplitHorizontalIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.splitHorizontal,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun SplitVerticalIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.splitVertical,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TearOffIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 14.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.tearOff,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun QrCodeIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.qrCode,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CameraIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.camera,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TorchIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.torch,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun DeviceLaptopIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.deviceLaptop,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun DevicePhoneIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.devicePhone,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TrashIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.trash,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ShieldCheckIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.shieldCheck,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun NetworkIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.network,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun RefreshIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 18.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.refresh,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ExpandAllIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.expandAll,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun CollapseAllIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    LavaVectorIcon(
        imageVector = LavaIcons.collapseAll,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun LavaLogoIcon(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    LavaVectorIcon(
        imageVector = LavaLogoImageVector,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = Color.Unspecified,
    )
}

@Composable
private fun LavaVectorIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
) {
    Image(
        painter = rememberVectorPainter(imageVector),
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = if (tint != Color.Unspecified) ColorFilter.tint(tint) else null,
    )
}
