package app.olauncher.ui

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Window
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import app.olauncher.R
import app.olauncher.data.Prefs

/** The accent used by menus and settings, derived from one hue so that every part of it stays readable. */
data class Accent(val accent: Int, val accentC: Int, val onAccentC: Int, val onAccent: Int)

object Palette {
    const val HUE = 0 // the hue picked by the user
    const val WALLPAPER = 1
    const val OPPOSITE = 2 // the colour across the wheel from the wallpaper's

    val presets = listOf(340, 8, 28, 140, 185, 215, 265)

    fun sheetColor(night: Boolean) = if (night) 0xFF2B2930.toInt() else 0xFFECE6F0.toInt()

    fun of(ctx: Context, night: Boolean, source: Int, hue: Int): Accent {
        val found = if (source == HUE) null else wallpaperHsl(ctx, source)
        val h = found?.get(0) ?: hue.toFloat()
        // A greyscale wallpaper gives a grey accent, not a made-up colour
        val strength = found?.let { (it[1] / 0.5f).coerceIn(0.08f, 1f) } ?: 1f
        fun hsl(s: Float, l: Float) = ColorUtils.HSLToColor(floatArrayOf(h, s * strength, l))

        val surface = sheetColor(night)
        // Lightness is nudged until the accent reads clearly on a sheet: some hues are far brighter than others
        var light = if (night) 0.84f else 0.35f
        val saturation = if (night) 1f else 0.6f
        while (ColorUtils.calculateContrast(hsl(saturation, light), surface) < 4.5 && light in 0.05f..0.95f)
            light += if (night) 0.02f else -0.02f
        val accent = hsl(saturation, light)
        return if (night) Accent(accent, hsl(0.45f, 0.30f), hsl(1f, 0.92f), hsl(0.6f, 0.16f))
        else Accent(accent, hsl(1f, 0.92f), hsl(0.6f, 0.20f), Color.WHITE)
    }

    private fun wallpaperHsl(ctx: Context, source: Int): FloatArray? {
        val color = try {
            when {
                // The system's own wallpaper palette (what Wallpaper & style picks)
                Build.VERSION.SDK_INT >= 31 -> ctx.getColor(
                    if (source == OPPOSITE) android.R.color.system_accent3_500 else android.R.color.system_accent1_500
                )
                Build.VERSION.SDK_INT >= 27 -> WallpaperManager.getInstance(ctx)
                    .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
                else -> null
            }
        } catch (_: Exception) {
            null
        } ?: return null
        val out = FloatArray(3)
        ColorUtils.colorToHSL(color, out)
        if (source == OPPOSITE && Build.VERSION.SDK_INT < 31) out[0] = (out[0] + 180f) % 360f
        return out
    }

    // ---- home and app list text, which don't follow the light / dark theme ----

    /** Whether text over the wallpaper should be dark, for a [Prefs.TEXT_WHITE]-style choice. */
    fun darkText(ctx: Context, choice: Int): Boolean = when (choice) {
        Prefs.TEXT_WHITE -> false
        Prefs.TEXT_BLACK -> true
        else -> Build.VERSION.SDK_INT >= 31 && try {
            val colors = WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            colors != null && colors.colorHints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        } catch (_: Exception) {
            false
        }
    }

    /** [ctx] with the text, shadow and shade colours for that choice. */
    fun overWallpaper(ctx: Context, choice: Int): Context =
        ContextThemeWrapper(ctx, if (darkText(ctx, choice)) R.style.OverWallpaperBlack else R.style.OverWallpaperWhite)

    /** Status and navigation bar icons: dark ones over a light background. */
    fun barIcons(window: Window, dark: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = dark
            isAppearanceLightNavigationBars = dark
        }
    }
}
