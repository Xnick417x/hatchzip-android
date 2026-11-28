package io.github.xnick417x.hatch.ui.components

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.window.core.layout.WindowSizeClass

// The three widths layouts are designed for.
enum class WidthClass { COMPACT, MEDIUM, EXPANDED }

// Height matters for phones in landscape, where vertical room is short.
enum class HeightClass { COMPACT, MEDIUM, EXPANDED }

data class WindowLayout(val width: WidthClass, val height: HeightClass) {
    val isCompact get() = width == WidthClass.COMPACT
    val isExpanded get() = width == WidthClass.EXPANDED

    // A phone held sideways: wide enough for a rail, too short for big headers.
    val isShortLandscape get() = height == HeightClass.COMPACT && width != WidthClass.COMPACT
}

@Composable
fun rememberWindowLayout(): WindowLayout {
    val size = currentWindowAdaptiveInfoV2().windowSizeClass
    val width = when {
        size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> WidthClass.EXPANDED
        size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> WidthClass.MEDIUM
        else -> WidthClass.COMPACT
    }
    val height = when {
        size.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_EXPANDED_LOWER_BOUND) -> HeightClass.EXPANDED
        size.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND) -> HeightClass.MEDIUM
        else -> HeightClass.COMPACT
    }
    return WindowLayout(width, height)
}
