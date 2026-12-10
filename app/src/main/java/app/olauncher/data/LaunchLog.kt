package app.olauncher.data

import android.content.Context
import androidx.core.content.edit
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.min

/**
 * What was opened through the launcher and when, used to suggest apps. It stays on the phone: it has
 * its own prefs file so settings backups don't carry it.
 */
object LaunchLog {
    private const val FILE = "launch_log"
    private const val KEY = "launches"
    private const val KEEP = 500
    private const val DAY = 24 * 60 // minutes

    /** How an entry of the app list is identified, here and in the favorites. */
    fun keyOf(app: AppModel): String =
        if (app is AppModel.PinnedShortcut) app.identity else app.appPackage + "|" + app.user.toString()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun record(ctx: Context, app: AppModel) {
        val entries = prefs(ctx).getString(KEY, "").orEmpty().split('\n').filter { it.isNotEmpty() }
        val line = keyOf(app) + "\t" + System.currentTimeMillis() / 60000
        prefs(ctx).edit { putString(KEY, (entries.takeLast(KEEP - 1) + line).joinToString("\n")) }
    }

    /** Drops what is known about one app, so it stops being suggested until it is used again. */
    fun forget(ctx: Context, key: String) {
        val kept = prefs(ctx).getString(KEY, "").orEmpty().split('\n').filter { it.substringBeforeLast('\t') != key }
        prefs(ctx).edit { putString(KEY, kept.joinToString("\n")) }
    }

    /** Keys, best first: recent opens count most, and so do opens around this time of day. */
    fun ranked(ctx: Context): List<String> {
        val now = System.currentTimeMillis() / 60000
        val offset = Calendar.getInstance().let { it.timeZone.getOffset(it.timeInMillis) / 60000 }
        val timeOfDay = ((now + offset) % DAY).toInt()
        val score = HashMap<String, Double>()
        for (line in prefs(ctx).getString(KEY, "").orEmpty().split('\n')) {
            val tab = line.lastIndexOf('\t')
            if (tab < 0) continue
            val at = line.substring(tab + 1).toLongOrNull() ?: continue
            val age = (now - at).coerceAtLeast(0) / DAY.toDouble()
            if (age > 30) continue
            val apart = abs(((at + offset) % DAY).toInt() - timeOfDay)
            val nearNow = if (min(apart, DAY - apart) <= 90) 3.0 else 1.0
            val key = line.substring(0, tab)
            score[key] = (score[key] ?: 0.0) + nearNow / (1.0 + age / 7.0)
        }
        return score.entries.sortedByDescending { it.value }.map { it.key }
    }
}
