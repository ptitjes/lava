package io.github.ptitjes.lava.ui.kit

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

public enum class LavaWidthClass {
    Compact,
    Medium,
    Expanded;

    public companion object {
        public fun fromWidth(width: Dp): LavaWidthClass =
            when {
                width < 600.dp -> Compact
                width < 840.dp -> Medium
                else -> Expanded
            }
    }
}

@Immutable
public data class LavaUiCapabilities(
    val widthClass: LavaWidthClass = LavaWidthClass.Expanded,
    val isTouchPlatform: Boolean = defaultIsTouchPlatform,
) {
    public val isCompact: Boolean
        get() = widthClass == LavaWidthClass.Compact

    public val isMedium: Boolean
        get() = widthClass == LavaWidthClass.Medium

    public val isExpanded: Boolean
        get() = widthClass == LavaWidthClass.Expanded
}

internal expect val defaultIsTouchPlatform: Boolean

public val LocalLavaUiCapabilities: ProvidableCompositionLocal<LavaUiCapabilities> =
    staticCompositionLocalOf {
        LavaUiCapabilities()
    }
