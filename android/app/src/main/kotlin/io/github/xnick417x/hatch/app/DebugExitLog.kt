package io.github.xnick417x.hatch.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Debug builds only: saves Android's report of a freeze or crash from an earlier run, with the stuck or failing code, to Download/Hatch-debug-logs.
object DebugExitLog {
    private const val PREFS = "debug_exit_log"
    private const val LAST_SEEN = "last_seen"

    fun saveNewReports(context: Context) {
        if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong(LAST_SEEN, 0L)
            val reports = am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .filter { it.timestamp > lastSeen }
                .filter { it.reason == ApplicationExitInfo.REASON_ANR || it.reason == ApplicationExitInfo.REASON_CRASH || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }
            if (reports.isEmpty()) return
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Hatch-debug-logs").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
            for (info in reports) {
                val kind = when (info.reason) {
                    ApplicationExitInfo.REASON_ANR -> "not-responding"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native-crash"
                    else -> "crash"
                }
                val trace = runCatching { info.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                File(dir, "hatch-$kind-${stamp.format(Date(info.timestamp))}.txt").writeText(
                    buildString {
                        appendLine("When: ${Date(info.timestamp)}")
                        appendLine("What: $kind")
                        appendLine("Description: ${info.description}")
                        appendLine("Process: ${info.processName}")
                        appendLine()
                        append(trace ?: "(Android kept no trace for this one.)")
                    },
                )
            }
            prefs.edit().putLong(LAST_SEEN, reports.maxOf { it.timestamp }).apply()
        }
    }
}
