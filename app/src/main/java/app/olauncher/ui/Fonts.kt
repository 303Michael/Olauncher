package app.olauncher.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.olauncher.R
import app.olauncher.data.Prefs
import java.io.File

/**
 * Typeface choices. The saved key is an Android system font family name, or "file:" and a file name
 * for a font that was imported into the launcher's own storage.
 */
object Fonts {
    class Option(val key: String, val label: Int, val style: Int)
    class Imported(val key: String, val name: String, val file: File)
    class TooBig : Exception()

    private const val IMPORTED = "file:"
    private const val MAX_BYTES = 30L * 1024 * 1024
    private val cache = HashMap<String, Typeface>()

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

    /** Imported fonts have no name a theme can use; their text is set one view at a time. */
    fun overlayStyle(key: String): Int = options.firstOrNull { it.key == key }?.style ?: 0

    fun imported(prefs: Prefs): List<Imported> = prefs.fontsDir.listFiles().orEmpty()
        .filter { it.isFile && !it.name.startsWith(".") }
        .map { Imported(IMPORTED + it.name, it.name.substringBeforeLast('.'), it) }
        .sortedBy { it.name.lowercase() }

    /** The saved choice, or "" (default) when its file is gone, e.g. after restoring on another phone. */
    fun current(prefs: Prefs): String {
        val key = prefs.fontFamily
        return if (key.startsWith(IMPORTED) && fileOf(prefs) == null) "" else key
    }

    private fun fileOf(prefs: Prefs): File? {
        val key = prefs.fontFamily
        if (!key.startsWith(IMPORTED)) return null
        return File(prefs.fontsDir, key.removePrefix(IMPORTED)).takeIf { it.isFile }
    }

    fun load(file: File): Typeface? = try {
        cache.getOrPut("${file.path}:${file.lastModified()}:${file.length()}") { Typeface.createFromFile(file) }
    } catch (_: Exception) {
        null
    }

    /** The system family in effect: the chosen one, else the theme default (light, or regular when bold is on). */
    fun family(prefs: Prefs): String =
        prefs.fontFamily.takeUnless { it.startsWith(IMPORTED) }.orEmpty()
            .ifEmpty { if (prefs.boldFont) "sans-serif" else "sans-serif-light" }

    fun typeface(prefs: Prefs, style: Int = Typeface.NORMAL): Typeface {
        val own = fileOf(prefs)?.let { load(it) } ?: return Typeface.create(family(prefs), style)
        // A single file has no weights to choose from, so the bold switch thickens it
        return Typeface.create(own, if (style == Typeface.NORMAL && prefs.boldFont) Typeface.BOLD else style)
    }

    /** Gives an imported font to [view] and everything in it. System fonts come through the theme instead. */
    fun applyImported(prefs: Prefs, view: View) {
        if (fileOf(prefs) == null) return
        if (view is TextView) view.typeface = typeface(prefs, view.typeface?.style ?: Typeface.NORMAL)
        if (view is ViewGroup) for (i in 0 until view.childCount) applyImported(prefs, view.getChildAt(i))
    }

    /** Copies a font file in and returns its key, or null if it isn't a font. Not for the main thread. */
    fun import(context: Context, prefs: Prefs, uri: Uri): String? {
        val dir = prefs.fontsDir.apply { mkdirs() }
        val temp = File(dir, ".importing")
        return try {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw TooBig()
                        out.write(buffer, 0, n)
                    }
                }
            }
            val target = File(dir, fileName(context, uri))
            if (isFont(temp) && temp.renameTo(target)) IMPORTED + target.name else null
        } finally {
            temp.delete()
        }
    }

    private fun fileName(context: Context, uri: Uri): String {
        val shown = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        return shown.orEmpty().replace(Regex("[/\\\\:\\x00-\\x1f]"), "_").trim().trimStart('.').takeLast(80)
            .ifEmpty { "font.ttf" }
    }

    // Typeface.createFromFile can answer a bad file with the default font, so look for ourselves
    private fun isFont(file: File): Boolean {
        val head = ByteArray(4)
        if (file.inputStream().use { it.read(head) } < 4) return false
        val tag = String(head, Charsets.ISO_8859_1)
        if (tag != "\u0000\u0001\u0000\u0000" && tag != "OTTO" && tag != "true" && tag != "ttcf") return false
        return try {
            if (Build.VERSION.SDK_INT >= 29) android.graphics.fonts.Font.Builder(file).build()
            else Typeface.createFromFile(file)
            true
        } catch (_: Exception) {
            false
        }
    }
}
