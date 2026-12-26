@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaInputOutline
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.screens.workbench.AddIcon
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged

private const val OPAQUE_ALPHA_MASK: Long = 0xFF000000L
private const val RGB_MASK: Long = 0x00FFFFFFL
private const val HEX_DIGITS = "0123456789ABCDEF"
private const val HEX_RGB_LENGTH = 6
private const val HEADER_LUMINANCE_THRESHOLD = 0.2f
private const val FULL_HUE_DEGREES = 360f
private const val HUE_SECTOR_DEGREES = 60f
private const val CHECKMARK_STROKE_DP = 2.2f
private const val CUSTOM_RING_STROKE_DP = 2.5f
private const val THUMB_STROKE_DP = 2f
private const val THUMB_OUTER_RADIUS_DP = 7f
private const val THUMB_SHADOW_ALPHA = 0.45f
private const val SWATCH_BORDER_ALPHA = 0.2f
private const val EXPAND_DURATION_MS = 220
private const val COLLAPSE_DURATION_MS = 180
private const val SAVER_PRESET_KEY = "p"
private const val SAVER_CUSTOM_KEY = "c"

private val SwatchSize = 30.dp
private val SwatchIconSize = 14.dp
private val PreviewSwatchSize = 26.dp
private val SvPlaneHeight = 112.dp
private val HueSliderTrackHeight = 22.dp
private val HairlineBorderWidth = 1.dp
private val HueGradientColors =
    listOf(
        Color(0xFFFF0000),
        Color(0xFFFFFF00),
        Color(0xFF00FF00),
        Color(0xFF00FFFF),
        Color(0xFF0000FF),
        Color(0xFFFF00FF),
        Color(0xFFFF0000),
    )
private val LightHeaderTextColor = LavaColors.Light.textOnAccent
private val DarkHeaderTextColor = Color(0xFF1A1A1A)

internal data class GroupColorPreset(
    val name: String,
    val color: Color,
)

internal val GroupColorPresets: List<GroupColorPreset> =
    listOf(
        GroupColorPreset(name = "Pink", color = Color(0xFFF06292)),
        GroupColorPreset(name = "Indigo", color = Color(0xFF7986CB)),
        GroupColorPreset(name = "Teal", color = Color(0xFF4DB6AC)),
        GroupColorPreset(name = "Amber", color = Color(0xFFFFB74D)),
        GroupColorPreset(name = "Purple", color = Color(0xFF9575CD)),
        GroupColorPreset(name = "Green", color = Color(0xFF81C784)),
    )

internal data class HsvColor(
    val hue: Float,
    val saturation: Float,
    val value: Float,
)

internal val GroupColorSelectionSaver: Saver<GroupColorSelection, Any> =
    Saver(
        save = { selection ->
            when (selection) {
                is GroupColorSelection.Preset -> "$SAVER_PRESET_KEY:${selection.index}"
                is GroupColorSelection.Custom ->
                    "$SAVER_CUSTOM_KEY:${normalizeOpaqueArgb(selection.argb)}"
            }
        },
        restore = { raw ->
            val encoded = raw as? String ?: return@Saver null
            when {
                encoded.startsWith("$SAVER_PRESET_KEY:") ->
                    encoded.removePrefix("$SAVER_PRESET_KEY:").toIntOrNull()?.let {
                        GroupColorSelection.Preset(it)
                    }
                encoded.startsWith("$SAVER_CUSTOM_KEY:") ->
                    encoded.removePrefix("$SAVER_CUSTOM_KEY:").toLongOrNull()?.let {
                        GroupColorSelection.Custom(normalizeOpaqueArgb(it))
                    }
                else -> null
            }
        },
    )

private fun normalizeOpaqueArgb(argb: Long): Long = OPAQUE_ALPHA_MASK or (argb and RGB_MASK)

private fun Color.toOpaqueArgbLong(): Long = normalizeOpaqueArgb(toArgb().toLong())

internal fun contrastingHeaderTextColor(background: Color): Color =
    if (background.luminance() > HEADER_LUMINANCE_THRESHOLD) DarkHeaderTextColor
    else LightHeaderTextColor

internal fun hsvToColor(hue: Float, saturation: Float, value: Float): Color =
    Color.hsv(
        hue = hue.coerceIn(0f, FULL_HUE_DEGREES),
        saturation = saturation.coerceIn(0f, 1f),
        value = value.coerceIn(0f, 1f),
    )

internal fun colorToHsv(color: Color): HsvColor {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min

    val hue =
        if (delta == 0f) {
            0f
        } else {
            val raw =
                when (max) {
                    r -> HUE_SECTOR_DEGREES * (((g - b) / delta) % 6f)
                    g -> HUE_SECTOR_DEGREES * (((b - r) / delta) + 2f)
                    else -> HUE_SECTOR_DEGREES * (((r - g) / delta) + 4f)
                }
            if (raw < 0f) raw + FULL_HUE_DEGREES else raw
        }
    val saturation = if (max == 0f) 0f else delta / max
    return HsvColor(hue = hue, saturation = saturation, value = max)
}

internal fun formatColorHex(argb: Long): String {
    val rgb = argb and RGB_MASK
    return buildString(capacity = HEX_RGB_LENGTH + 1) {
        append('#')
        for (shift in 20 downTo 0 step 4) {
            append(HEX_DIGITS[((rgb ushr shift) and 0xFL).toInt()])
        }
    }
}

internal fun parseColorHex(input: String): Long? {
    val clean = input.trim().removePrefix("#")
    if (clean.length != HEX_RGB_LENGTH) return null
    var value = 0L
    for (ch in clean) {
        val digit =
            when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + 10
                in 'A'..'F' -> ch - 'A' + 10
                else -> return null
            }
        value = (value shl 4) or digit.toLong()
    }
    return normalizeOpaqueArgb(value)
}

internal fun GroupColorSelection.resolveColor(): Color =
    when (this) {
        is GroupColorSelection.Preset -> GroupColorPresets[index % GroupColorPresets.size].color
        is GroupColorSelection.Custom -> Color(normalizeOpaqueArgb(argb))
    }

@Composable
internal fun GroupColorPicker(
    selection: GroupColorSelection,
    onSelectionChange: (GroupColorSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    var isCustomExpanded by rememberSaveable {
        mutableStateOf(selection is GroupColorSelection.Custom)
    }
    val selectedColor = selection.resolveColor()
    val isCustomSelected = selection is GroupColorSelection.Custom
    val expandProgress by
        animateFloatAsState(
            targetValue = if (isCustomExpanded) 1f else 0f,
            animationSpec =
                tween(
                    durationMillis =
                        if (isCustomExpanded) EXPAND_DURATION_MS else COLLAPSE_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            label = "CustomColorPanelExpand",
        )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GroupColorPresets.forEachIndexed { index, preset ->
                val isSelected = selection is GroupColorSelection.Preset && selection.index == index
                PresetColorSwatch(
                    color = preset.color,
                    label = preset.name,
                    isSelected = isSelected,
                    onClick = { onSelectionChange(GroupColorSelection.Preset(index)) },
                    modifier = Modifier.weight(1f),
                )
            }
            CustomColorSwatchButton(
                customColor = if (isCustomSelected) selectedColor else null,
                isSelected = isCustomSelected,
                isExpanded = isCustomExpanded,
                onClick = { isCustomExpanded = !isCustomExpanded },
                modifier = Modifier.weight(1f),
            )
        }

        CollapsibleCustomColorPanel(
            isExpanded = isCustomExpanded,
            expandProgress = expandProgress,
            selectedColor = selectedColor,
            onColorChange = { color ->
                onSelectionChange(GroupColorSelection.Custom(color.toOpaqueArgbLong()))
            },
            modifier = Modifier.fillMaxWidth(),
            contentPaddingTop = spacing.sm,
        )
    }
}

@Composable
private fun CollapsibleCustomColorPanel(
    isExpanded: Boolean,
    expandProgress: Float,
    selectedColor: Color,
    onColorChange: (Color) -> Unit,
    modifier: Modifier = Modifier,
    contentPaddingTop: Dp = LavaTheme.spacing.sm,
) {
    // Keep the custom panel composed while collapsed (unplaced at progress 0f with semantics
    // cleared and focus disabled) to avoid a first-frame composition spike on mobile expand.
    Box(
        modifier =
            modifier
                .clipToBounds()
                .graphicsLayer { alpha = expandProgress }
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val visibleHeight = (placeable.height * expandProgress).roundToInt()
                    layout(placeable.width, visibleHeight) {
                        if (visibleHeight > 0) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                }
                .focusProperties { canFocus = isExpanded }
                .then(if (isExpanded) Modifier else Modifier.clearAndSetSemantics {}),
    ) {
        CompactCustomColorPanel(
            currentColor = selectedColor,
            isActive = isExpanded,
            onColorChange = onColorChange,
            modifier = Modifier.padding(top = contentPaddingTop),
        )
    }
}

@Composable
private fun ColorSwatchSlot(
    contentDescription: String,
    isSelected: Boolean,
    showRing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val ringColor = if (showRing) colors.textPrimary else Color.Transparent

    Box(
        modifier =
            modifier
                .height(spacing.minTouchTarget)
                .semantics {
                    this.contentDescription = contentDescription
                    selected = isSelected
                    role = Role.Button
                }
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier.size(SwatchSize)
                    .clip(CircleShape)
                    .border(
                        width = spacing.xxs,
                        color = ringColor,
                        shape = CircleShape,
                    )
                    .padding(if (showRing) spacing.xxs + spacing.xxs else spacing.none),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

@Composable
private fun PresetColorSwatch(
    color: Color,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val checkColor = contrastingHeaderTextColor(color)

    ColorSwatchSlot(
        contentDescription = label,
        isSelected = isSelected,
        showRing = isSelected,
        onClick = onClick,
        modifier = modifier,
    ) {
        Box(
            modifier =
                Modifier.size(SwatchSize)
                    .clip(CircleShape)
                    .background(color, CircleShape)
                    .border(
                        width = HairlineBorderWidth,
                        color = colors.borderStrong.copy(alpha = SWATCH_BORDER_ALPHA),
                        shape = CircleShape,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (isSelected) {
                SwatchCheckmark(tint = checkColor, modifier = Modifier.size(SwatchIconSize))
            }
        }
    }
}

@Composable
private fun CustomColorSwatchButton(
    customColor: Color?,
    isSelected: Boolean,
    isExpanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors

    ColorSwatchSlot(
        contentDescription = "Custom color",
        isSelected = isSelected,
        showRing = isSelected || isExpanded,
        onClick = onClick,
        modifier = modifier,
    ) {
        if (customColor != null) {
            Box(
                modifier =
                    Modifier.size(SwatchSize)
                        .clip(CircleShape)
                        .background(customColor, CircleShape)
                        .border(
                            width = HairlineBorderWidth,
                            color = colors.borderStrong.copy(alpha = SWATCH_BORDER_ALPHA),
                            shape = CircleShape,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                SwatchCheckmark(
                    tint = contrastingHeaderTextColor(customColor),
                    modifier = Modifier.size(SwatchIconSize),
                )
            }
        } else {
            RainbowRingBadge()
            AddIcon(tint = colors.textSecondary, size = SwatchIconSize)
        }
    }
}

@Composable
private fun RainbowRingBadge(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier.size(SwatchSize).drawWithCache {
                val stroke = CUSTOM_RING_STROKE_DP.dp.toPx()
                val brush = Brush.sweepGradient(HueGradientColors)
                val strokeStyle = Stroke(width = stroke)
                onDrawBehind {
                    drawCircle(
                        brush = brush,
                        radius = (size.minDimension - stroke) / 2f,
                        style = strokeStyle,
                    )
                }
            },
    )
}

@Composable
private fun SwatchCheckmark(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val path =
            Path().apply {
                moveTo(size.width * 0.2f, size.height * 0.52f)
                lineTo(size.width * 0.42f, size.height * 0.74f)
                lineTo(size.width * 0.82f, size.height * 0.28f)
            }
        drawPath(
            path = path,
            color = tint,
            style =
                Stroke(
                    width = CHECKMARK_STROKE_DP.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )
    }
}

@Composable
private fun CompactCustomColorPanel(
    currentColor: Color,
    isActive: Boolean,
    onColorChange: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val initialHsv = remember { colorToHsv(currentColor) }
    var hue by rememberSaveable { mutableFloatStateOf(initialHsv.hue) }
    var saturation by rememberSaveable { mutableFloatStateOf(initialHsv.saturation) }
    var value by rememberSaveable { mutableFloatStateOf(initialHsv.value) }
    val currentArgb = currentColor.toOpaqueArgbLong()

    // Keep HSV synchronized when an external preset swatch or hex code updates the color.
    LaunchedEffect(currentArgb) {
        if (hsvToColor(hue, saturation, value).toOpaqueArgbLong() != currentArgb) {
            val next = colorToHsv(currentColor)
            if (next.saturation > 0f && next.value > 0f) {
                hue = next.hue
            }
            saturation = next.saturation
            value = next.value
        }
    }

    val panelShape = RoundedCornerShape(spacing.md)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(panelShape)
                .background(colors.surfaceContainer)
                .border(HairlineBorderWidth, colors.borderSubtle, panelShape)
                .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        SaturationValuePlane(
            hue = hue,
            saturation = saturation,
            value = value,
            onChange = { nextSat, nextVal ->
                saturation = nextSat
                value = nextVal
                onColorChange(hsvToColor(hue, nextSat, nextVal))
            },
            modifier = Modifier.fillMaxWidth().height(SvPlaneHeight),
        )

        HueSlider(
            hue = hue,
            onHueChange = { nextHue ->
                hue = nextHue
                onColorChange(hsvToColor(nextHue, saturation, value))
            },
            modifier = Modifier.fillMaxWidth().height(spacing.minTouchTarget),
        )

        CustomColorHexRow(
            currentColor = currentColor,
            isActive = isActive,
            onValidHexColor = onColorChange,
        )
    }
}

@Composable
private fun CustomColorHexRow(
    currentColor: Color,
    isActive: Boolean,
    onValidHexColor: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val currentArgb = currentColor.toOpaqueArgbLong()
    val latestCurrentArgb by rememberUpdatedState(currentArgb)
    val latestIsActive by rememberUpdatedState(isActive)
    val latestOnValidHexColor by rememberUpdatedState(onValidHexColor)
    val hexState = rememberTextFieldState(initialText = formatColorHex(currentArgb))

    LaunchedEffect(currentArgb) {
        val parsed = parseColorHex(hexState.text.toString())
        if (parsed != currentArgb) {
            hexState.setTextAndPlaceCursorAtEnd(formatColorHex(currentArgb))
        }
    }

    // Apply typed hex values without clobbering partial input or firing while collapsed.
    LaunchedEffect(hexState) {
        snapshotFlow { hexState.text.toString() }
            .distinctUntilChanged()
            .collect { raw ->
                if (!latestIsActive) return@collect
                val parsed = parseColorHex(raw) ?: return@collect
                if (parsed != latestCurrentArgb) {
                    latestOnValidHexColor(Color(parsed))
                }
            }
    }

    val hexText = hexState.text.toString()
    val isHexInvalid = hexText.isNotBlank() && parseColorHex(hexText) == null

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier.size(PreviewSwatchSize)
                    .clip(CircleShape)
                    .background(currentColor, CircleShape)
                    .border(HairlineBorderWidth, colors.borderDefault, CircleShape),
        )
        LavaTextField(
            state = hexState,
            modifier = Modifier.weight(1f).semantics { contentDescription = "Hex color" },
            placeholder = { LavaText(text = "#RRGGBB") },
            singleLine = true,
            outline = if (isHexInvalid) LavaInputOutline.Error else LavaInputOutline.Normal,
        )
    }
}

@Composable
private fun SaturationValuePlane(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (saturation: Float, value: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cornerRadius = LavaTheme.spacing.smallCornerRadius
    val hueColor = remember(hue) { hsvToColor(hue, 1f, 1f) }
    val selectedColor = remember(hue, saturation, value) { hsvToColor(hue, saturation, value) }
    val latestOnChange by rememberUpdatedState(onChange)

    Box(
        modifier =
            modifier
                .semantics { contentDescription = "Color saturation and brightness" }
                .clip(RoundedCornerShape(cornerRadius))
                .pointerInput(Unit) {
                    trackPointer { pos, bounds ->
                        val nextSat = (pos.x / bounds.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val nextVal = (1f - pos.y / bounds.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestOnChange(nextSat, nextVal)
                    }
                }
                .drawWithCache {
                    val corner = CornerRadius(cornerRadius.toPx())
                    val saturationBrush = Brush.horizontalGradient(listOf(Color.White, hueColor))
                    val valueBrush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
                    onDrawBehind {
                        drawRoundRect(brush = saturationBrush, cornerRadius = corner)
                        drawRoundRect(brush = valueBrush, cornerRadius = corner)
                        val thumbCenter =
                            Offset(x = saturation * size.width, y = (1f - value) * size.height)
                        drawPickerThumb(center = thumbCenter, fillColor = selectedColor)
                    }
                },
    )
}

@Composable
private fun HueSlider(
    hue: Float,
    onHueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cornerRadius = LavaTheme.spacing.smallCornerRadius
    val pureHueColor = remember(hue) { hsvToColor(hue, 1f, 1f) }
    val latestOnHueChange by rememberUpdatedState(onHueChange)

    Box(
        modifier =
            modifier
                .semantics { contentDescription = "Color hue" }
                .pointerInput(Unit) {
                    trackPointer { pos, bounds ->
                        val fraction = (pos.x / bounds.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestOnHueChange(fraction * FULL_HUE_DEGREES)
                    }
                }
                .drawWithCache {
                    val corner = CornerRadius(cornerRadius.toPx())
                    val trackHeight = HueSliderTrackHeight.toPx().coerceAtMost(size.height)
                    val trackTop = (size.height - trackHeight) / 2f
                    val hueBrush = Brush.horizontalGradient(HueGradientColors)
                    val thumbRadius = THUMB_OUTER_RADIUS_DP.dp.toPx()
                    onDrawBehind {
                        drawRoundRect(
                            brush = hueBrush,
                            topLeft = Offset(0f, trackTop),
                            size = Size(size.width, trackHeight),
                            cornerRadius = corner,
                        )
                        val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(0f)
                        val thumbX =
                            thumbRadius + (hue / FULL_HUE_DEGREES).coerceIn(0f, 1f) * usableWidth
                        drawPickerThumb(
                            center = Offset(thumbX, size.height / 2f),
                            fillColor = pureHueColor,
                        )
                    }
                },
    )
}

private fun DrawScope.drawPickerThumb(
    center: Offset,
    fillColor: Color,
) {
    val radius = THUMB_OUTER_RADIUS_DP.dp.toPx()
    val stroke = THUMB_STROKE_DP.dp.toPx()
    drawCircle(
        color = Color.Black.copy(alpha = THUMB_SHADOW_ALPHA),
        radius = radius + stroke * 0.5f,
        center = center,
    )
    drawCircle(color = fillColor, radius = radius - stroke * 0.5f, center = center)
    drawCircle(
        color = Color.White,
        radius = radius,
        center = center,
        style = Stroke(width = stroke),
    )
}

private suspend fun PointerInputScope.trackPointer(
    onUpdate: (Offset, IntSize) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onUpdate(down.position, size)
        down.consume()
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            onUpdate(change.position, size)
            change.consume()
        }
    }
}
