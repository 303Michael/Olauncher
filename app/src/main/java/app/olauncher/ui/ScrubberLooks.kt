package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import app.olauncher.data.Prefs
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** The other ways of drawing the scrubber. Only the drawing differs: touch and layout stay [WaveSideBar]'s. */
class ScrubberLooks(ctx: Context, private val look: Int, private val text: Int, typeface: Typeface) {

    class State(
        val width: Int,
        val height: Int,
        val letters: List<String>,
        val top: Float,
        val bottom: Float,
        val cx: Float,
        /** Where in the letters, counted in letters: 3.5 is the middle of the fourth. */
        val position: Float,
        /** The letter under the finger, or -1 at rest. */
        val selected: Int,
        val fingerX: Float,
        val fingerY: Float,
        /** Whether the rail is drawn, or only what follows the finger. */
        val rail: Boolean,
        /** The first app under the selected letter, if known. */
        val label: String?,
    )

    private val density = ctx.resources.displayMetrics.density
    private val lightText = ColorUtils.calculateLuminance(text) > 0.5
    private val accent = Prefs(ctx).let { Palette.of(ctx, lightText, it.accentSource, it.accentHue) }
    private val panel = if (lightText) 0xEB0A0E16.toInt() else 0xF0FFFFFF.toInt()
    private val bold = Typeface.create(typeface, Typeface.BOLD)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()

    private fun dp(v: Float) = v * density

    private fun faded(color: Int, alpha: Float) = ColorUtils.setAlphaComponent(color, (255 * alpha.coerceIn(0f, 1f)).toInt())

    private fun letter(c: Canvas, s: String, x: Float, y: Float, sizeDp: Float, color: Int, face: Typeface = bold) {
        ink.textSize = dp(sizeDp)
        ink.color = color
        ink.typeface = face
        c.drawText(s, x, y - (ink.ascent() + ink.descent()) / 2f, ink)
    }

    private fun pill(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        rect.set(x - w / 2f, y - h / 2f, x + w / 2f, y + h / 2f)
        fill.color = color
        c.drawRoundRect(rect, min(w, h) / 2f, min(w, h) / 2f, fill)
    }

    fun draw(c: Canvas, s: State) {
        if (s.letters.isEmpty()) return
        // Which way is away from the letters' own edge: sideways offsets go there, so both hands work
        val inward = if (s.cx > s.width / 2f) -1f else 1f
        when (look) {
            DOTS -> dots(c, s, inward)
            BEAD -> bead(c, s, inward)
            DIAL -> dial(c, s, inward)
            WHEEL -> wheel(c, s, inward)
        }
    }

    // Up and inward from the finger, where the thumb doesn't cover it
    private fun aboveY(s: State) = (s.fingerY - dp(74f)).coerceIn(dp(36f), max(dp(36f), s.height - dp(36f)))

    private fun dots(c: Canvas, s: State, inward: Float) {
        val step = (s.bottom - s.top) / s.letters.size
        val active = s.selected >= 0
        if (s.rail) for (i in s.letters.indices) {
            val y = s.top + step * (i + 0.5f)
            val d = i + 0.5f - s.position
            val g = if (active) exp(-d * d / 3f) else 0f
            if (i == s.selected) pill(c, s.cx, y, dp(10f), dp(24f), accent.accent)
            else pill(c, s.cx, y, dp(4f + 3f * g), dp(4f + 3f * g), faded(text, 0.5f + 0.4f * g))
        }
        if (!active) return
        // A label: the letter in a circle, then the first app under it
        ink.textSize = dp(17f)
        ink.typeface = Typeface.DEFAULT
        val name = s.label?.let { TextUtils.ellipsize(it, ink, dp(150f), TextUtils.TruncateAt.END).toString() }.orEmpty()
        val w = dp(52f) + if (name.isEmpty()) 0f else ink.measureText(name) + dp(22f)
        val near = s.fingerX + inward * dp(34f) // the label's end nearest the finger
        val left = (if (inward < 0) near - w else near).coerceIn(dp(8f), max(dp(8f), s.width - w - dp(8f)))
        val y = aboveY(s)
        pill(c, left + w / 2f, y, w, dp(52f), panel)
        pill(c, left + dp(26f), y, dp(40f), dp(40f), accent.accent)
        letter(c, s.letters[s.selected], left + dp(26f), y, 20f, accent.onAccent)
        if (name.isNotEmpty()) {
            ink.textAlign = Paint.Align.LEFT
            letter(c, name, left + dp(52f) + dp(6f), y, 17f, text, Typeface.DEFAULT)
            ink.textAlign = Paint.Align.CENTER
        }
    }

    private fun bead(c: Canvas, s: State, inward: Float) {
        val by = s.top + (s.position / s.letters.size).coerceIn(0f, 1f) * (s.bottom - s.top)
        if (s.rail) {
            fill.color = faded(text, 0.35f)
            c.drawRect(s.cx - dp(1f), s.top, s.cx + dp(1f), s.bottom, fill)
            fill.color = accent.accent
            c.drawRect(s.cx - dp(1f), s.top, s.cx + dp(1f), by, fill)
        }
        if (s.selected < 0) {
            pill(c, s.cx, by, dp(8f), dp(36f), accent.accent)
            return
        }
        // The bead steps off the line, past the finger, so the thumb doesn't hide it
        val from = if (inward < 0) min(s.cx, s.fingerX) else max(s.cx, s.fingerX)
        val x = (from + inward * dp(66f)).coerceIn(dp(32f), max(dp(32f), s.width - dp(32f)))
        pill(c, x, by, dp(56f), dp(56f), accent.accent)
        letter(c, s.letters[s.selected], x, by, 26f, accent.onAccent)
    }

    private fun dial(c: Canvas, s: State, inward: Float) {
        val step = (s.bottom - s.top) / s.letters.size
        val active = s.selected >= 0
        val outer = s.cx - inward * dp(10f) // ticks line up on the side nearest the edge
        if (s.rail) for (i in s.letters.indices) {
            val y = s.top + step * (i + 0.5f)
            val d = i + 0.5f - s.position
            val g = if (active) exp(-d * d / 4f) else 0f
            val major = s.letters[i] in MAJOR
            val w = dp((if (major) 16f else 8f) + 34f * g)
            fill.color = if (i == s.selected) accent.accent else faded(text, 0.45f + 0.55f * g)
            c.drawRect(min(outer, outer + inward * w), y - dp(1f), max(outer, outer + inward * w), y + dp(1f), fill)
            if (major && !active) letter(c, s.letters[i], outer + inward * dp(26f), y, 11f, faded(text, 0.75f))
        }
        if (!active) return
        val x = (s.fingerX + inward * dp(110f)).coerceIn(dp(60f), max(dp(60f), s.width - dp(60f)))
        ink.setShadowLayer(dp(14f), 0f, dp(2f), faded(if (lightText) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), 0.7f))
        letter(c, s.letters[s.selected], x, aboveY(s) + dp(20f), 96f, accent.accent, Typeface.create("sans-serif-thin", Typeface.NORMAL))
        ink.clearShadowLayer()
    }

    private fun wheel(c: Canvas, s: State, inward: Float) {
        if (s.selected < 0) {
            // At rest only a small handle: the first and last letters with a dot between
            if (!s.rail) return
            val y = (s.top + s.bottom) / 2f
            pill(c, s.cx, y, dp(34f), dp(96f), panel)
            letter(c, s.letters.first(), s.cx, y - dp(28f), 13f, text)
            letter(c, "•", s.cx, y, 13f, text)
            letter(c, s.letters.last { it != "•" }, s.cx, y + dp(28f), 13f, text)
            return
        }
        val half = dp(146f)
        val y = s.fingerY.coerceIn(half, max(half, s.height - half))
        val x = (s.fingerX + inward * dp(90f)).coerceIn(dp(46f), max(dp(46f), s.width - dp(46f)))
        pill(c, x, y, dp(84f), half * 2f, panel)
        for (i in s.letters.indices) {
            val d = i + 0.5f - s.position
            if (abs(d) >= 3.4f) continue
            val angle = (d * 0.4f).coerceIn(-1.4f, 1.4f)
            val size = 14f + 36f * max(0f, cos(angle)).pow(4)
            val color = if (i == s.selected) accent.accent else faded(text, 1f - abs(d) / 3.6f)
            letter(c, s.letters[i], x, y + dp(128f) * sin(angle), size, color)
        }
    }

    companion object {
        const val LETTERS = 0
        const val DOTS = 1
        const val BEAD = 2
        const val DIAL = 3
        const val WHEEL = 4
        private val MAJOR = setOf("★", "A", "E", "J", "O", "T", "•")
    }
}
