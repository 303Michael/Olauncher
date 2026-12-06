package app.olauncher.ui

import android.graphics.Typeface
import app.olauncher.R
import app.olauncher.data.Prefs

/** Typeface choices. The key is an Android system font family name. */
object Fonts {
    class Option(val key: String, val label: Int, val style: Int)

    val options = listOf(
        Option("", R.string.font_default, 0),
        Option("sans-serif-thin", R.string.font_thin, R.style.FontThin),
        Option("sans-serif", R.string.font_regular, R.style.FontRegular),
        Option("sans-serif-medium", R.string.font_medium, R.style.FontMedium),
        Option("sans-serif-condensed", R.string.font_condensed, R.style.FontCondensed),
        Option("serif", R.string.font_serif, R.style.FontSerif),
        Option("monospace", R.string.font_monospace, R.style.FontMonospace),
        Option("casual", R.string.font_casual, R.style.FontCasual),
        Option("cursive", R.string.font_cursive, R.style.FontCursive),
    )

    fun overlayStyle(key: String): Int = options.firstOrNull { it.key == key }?.style ?: 0

    /** The family in effect: the chosen one, else the theme default (light, or regular when bold is on). */
    fun family(prefs: Prefs): String =
        prefs.fontFamily.ifEmpty { if (prefs.boldFont) "sans-serif" else "sans-serif-light" }

    fun typeface(prefs: Prefs, style: Int = Typeface.NORMAL): Typeface = Typeface.create(family(prefs), style)
}
