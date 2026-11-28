package io.github.xnick417x.hatch.ui.components

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.xnick417x.hatch.ui.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale

// Sizes, dates and durations as people read them, in the device's language.
class Formats(private val context: Context) {
    fun size(bytes: Long): String = Formatter.formatFileSize(context, bytes.coerceAtLeast(0))

    fun shortSize(bytes: Long): String = Formatter.formatShortFileSize(context, bytes.coerceAtLeast(0))

    fun speed(bytesPerSecond: Long): String = context.getString(R.string.ui_speed, shortSize(bytesPerSecond))

    // "5 min. ago" for recent times, a date otherwise.
    fun relative(millis: Long): String {
        if (millis <= 0) return ""
        val now = System.currentTimeMillis()
        return if (now - millis in 0 until DateUtils.WEEK_IN_MILLIS) {
            DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
        } else {
            date(millis)
        }
    }

    fun date(millis: Long): String =
        if (millis <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))

    fun dateTime(millis: Long): String =
        if (millis <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

    // "1 hr, 5 min", "42 sec" in English; ICU picks the unit names and the separator for the device's language.
    fun duration(seconds: Long): String {
        if (seconds < 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        // Made per call so a language change while the app runs is picked up.
        val format = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT)
        return when {
            h > 0 -> format.formatMeasures(Measure(h, MeasureUnit.HOUR), Measure(m, MeasureUnit.MINUTE))
            m > 0 -> format.formatMeasures(Measure(m, MeasureUnit.MINUTE))
            else -> format.formatMeasures(Measure(s, MeasureUnit.SECOND))
        }
    }

    fun percent(fraction: Float): String {
        val clamped = fraction.coerceIn(0f, 1f)
        val pct = clamped * 100f
        if (pct > 0f && pct < 1f) {
            val tenths = (pct * 10f).toInt().coerceAtLeast(1)
            return "${tenths / 10}.${tenths % 10}%"
        }
        return "${pct.toInt().coerceIn(0, 100)}%"
    }
}

@Composable
fun rememberFormats(): Formats {
    val context = LocalContext.current
    return remember(context) { Formats(context) }
}
