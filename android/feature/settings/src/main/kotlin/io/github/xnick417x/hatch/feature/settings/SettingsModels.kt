package io.github.xnick417x.hatch.feature.settings

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

// The "space to keep free" control works in half gigabyte steps up to 20 GB. Gigabytes are decimal here because that is what Android's storage screens show, so the number people pick matches the number they see elsewhere.
object KeepFree {
    const val STEP: Long = 500_000_000L
    const val MAX: Long = 20_000_000_000L

    // Positions on the slider, counting both ends.
    const val POSITIONS: Int = (MAX / STEP).toInt()

    // What Slider calls steps: the ticks between the two ends.
    const val SLIDER_STEPS: Int = POSITIONS - 1

    // Rounds to the nearest step inside the range.
    fun snap(bytes: Long): Long {
        val clamped = bytes.coerceIn(0L, MAX)
        return ((clamped + STEP / 2) / STEP * STEP).coerceAtMost(MAX)
    }

    // Slider position for a value, from 0 to [POSITIONS]. Values outside the range sit at an end.
    fun toPosition(bytes: Long): Float = bytes.coerceIn(0L, MAX).toFloat() / STEP

    fun fromPosition(position: Float): Long =
        position.roundToInt().coerceIn(0, POSITIONS).toLong() * STEP

    // One step up or down. A value between steps, which only another version could have stored, moves to the neighbouring step rather than keeping its odd remainder forever.
    fun step(bytes: Long, delta: Int): Long {
        if (delta == 0) return bytes
        val base = bytes.coerceIn(0L, MAX)
        val index = if (delta > 0) Math.floorDiv(base, STEP) else Math.floorDiv(base + STEP - 1, STEP)
        return ((index + delta) * STEP).coerceIn(0L, MAX)
    }

    fun canDecrease(bytes: Long): Boolean = bytes > 0L
    fun canIncrease(bytes: Long): Boolean = bytes < MAX

    // The value in gigabytes, as text for the given locale: "2.5", "0", "12".
    fun gigabytes(bytes: Long, locale: Locale): String {
        val gb = BigDecimal(bytes.coerceAtLeast(0L)).divide(BigDecimal(1_000_000_000L), 2, RoundingMode.HALF_UP)
        val format = NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = 2
        }
        return format.format(gb)
    }
}

object TrashDays {
    val OPTIONS: List<Int> = listOf(7, 14, 30, 60, 90)
    const val MIN = 1
    const val MAX = 365

    // The choices to offer. A value outside the usual list stays visible and selected, so opening the menu never silently changes what was stored.
    fun optionsFor(current: Int): List<Int> = (OPTIONS + current.coerceIn(MIN, MAX)).distinct().sorted()
}

// Grid sizes as Settings stores them.
object GridSizes {
    const val SMALL = 0
    const val MEDIUM = 1
    const val LARGE = 2
    val ALL = listOf(SMALL, MEDIUM, LARGE)
}

enum class SettingsCategory { APPEARANCE, EXTRACTION, FILES, PERMISSIONS, ABOUT }

// What the About section shows; gathered once, off the main thread.
data class AboutInfo(
    // Null when the package manager could not tell.
    val appVersion: String?,
    val engineVersion: String,
    val rarIncluded: Boolean,
    val engineAvailable: Boolean,
)
