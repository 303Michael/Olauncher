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
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** The other ways of drawing the scrubber. Only the drawing differs: touch and layout stay [WaveSideBar]'s. */
class ScrubberLooks(ctx: Context, private val look: Int, private val text: Int, typeface: Typeface) {

    /** What to draw. One is kept and filled in again for every frame, so drawing allocates nothing. */
    class State {
        var width = 0
        var height = 0
        var letters: List<String> = emptyList()
        var top = 0f
        var bottom = 0f
        var cx = 0f
        /** Where in the letters, counted in letters: 3.5 is the middle of the fourth. */
        var position = 0f
        /** The letter under the finger, or -1 at rest. */
        var selected = -1
        var fingerX = 0f
        var fingerY = 0f
        /** Whether the rail is drawn, or only what follows the finger. */
        var rail = true
        /** The first app under the selected letter, if known. */
        var label: String? = null
    }

    private val density = ctx.resources.displayMetrics.density
    private val lightText = ColorUtils.calculateLuminance(text) > 0.5
    private val accent = Prefs(ctx).let { Palette.of(ctx, lightText, it.accentSource, it.accentHue) }
    private val panel = if (lightText) 0xEB0A0E16.toInt() else 0xF0FFFFFF.toInt()
    private val bold = Typeface.create(typeface, Typeface.BOLD)
    private val thin = Typeface.create("sans-serif-thin", Typeface.NORMAL)
    // The label shortened to fit, kept until it changes
    private var labelFor: String? = null
    private var labelFit = ""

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
        }
    }

    // Up and inward from the finger, where the thumb doesn't cover it
    private fun aboveY(s: State) = (s.fingerY - dp(74f)).coerceIn(dp(36f), max(dp(36f), s.height - dp(36f)))

    // How far out from the letters the swelling reaches: clear of the finger, and further if the finger is
    private fun reach(s: State, inward: Float) = max(0f, (s.fingerX - s.cx) * inward) + dp(80f)

    private fun onScreen(s: State, x: Float, half: Float) = x.coerceIn(half, max(half, s.width - half))

    // The marks swell out in a wave around the current letter. This is how much of it mark [i] gets
    private fun swell(s: State, i: Int): Float {
        if (s.selected < 0) return 0f
        val d = i + 0.5f - s.position
        return exp(-d * d / 8f)
    }

    // The marks carry on past both ends and fade out, so the rail has no hard stop. [mark] gets the index the mark
    // would have, where it goes, and how much of it is left (1 at the end, 0 at the far tip)
    private inline fun carryOn(s: State, mark: (Int, Float, Float) -> Unit) {
        val step = (s.bottom - s.top) / s.letters.size
        val reach = dp(FADE_DP)
        for (n in 1..ceil(reach / step).toInt()) {
            val d = (n - 0.5f) * step
            val left = 1f - d / reach
            if (left <= 0f) break
            mark(-n, s.top - d, left)
            mark(s.letters.size - 1 + n, s.bottom + d, left)
        }
    }

    // Where the list is when nothing is touched: a wide accent hash with its letter set into it
    private fun hash(c: Canvas, mark: String, x: Float, y: Float) {
        fill.color = accent.accent
        c.drawRect(x - dp(22f), y - dp(1.5f), x - dp(9f), y + dp(1.5f), fill)
        c.drawRect(x + dp(9f), y - dp(1.5f), x + dp(22f), y + dp(1.5f), fill)
        letter(c, mark, x, y, 12f, accent.accent)
    }

    private fun dots(c: Canvas, s: State, inward: Float) {
        val step = (s.bottom - s.top) / s.letters.size
        val active = s.selected >= 0
        val out = reach(s, inward)
        // Where the list is, when nothing is being touched
        val here = if (active) Int.MIN_VALUE else s.position.toInt().coerceIn(0, s.letters.size - 1)
        fun dot(i: Int, y: Float, left: Float) {
            val g = swell(s, i)
            val x = onScreen(s, s.cx + inward * out * g, dp(6f))
            if (i == here) hash(c, s.letters[i], x, y)
            else pill(c, x, y, dp(4f + 6f * g), dp(4f + 6f * g), faded(text, (0.5f + 0.4f * g) * left))
        }
        if (s.rail) {
            for (i in s.letters.indices) if (i != s.selected) dot(i, s.top + step * (i + 0.5f), 1f)
            carryOn(s, ::dot)
        }
        if (!active) return
        val markX = onScreen(s, s.cx + inward * out, dp(28f))
        val markY = s.top + step * (s.selected + 0.5f)
        pill(c, markX, markY, dp(52f), dp(52f), accent.accent)
        // The letter and the first app under it, held in one place above the scrubber
        ink.textSize = dp(19f)
        ink.typeface = Typeface.DEFAULT
        if (s.label != labelFor) {
            labelFor = s.label
            labelFit = s.label?.let { TextUtils.ellipsize(it, ink, dp(160f), TextUtils.TruncateAt.END).toString() }.orEmpty()
        }
        val name = labelFit
        val w = dp(52f) + if (name.isEmpty()) 0f else ink.measureText(name) + dp(22f)
        val left = (if (inward < 0) s.cx + dp(20f) - w else s.cx - dp(20f)).coerceIn(dp(8f), max(dp(8f), s.width - w - dp(8f)))
        val y = (s.top - dp(FADE_DP + 30f)).coerceAtLeast(dp(30f))
        pill(c, left + w / 2f, y, w, dp(52f), panel)
        pill(c, left + dp(26f), y, dp(40f), dp(40f), accent.accent)
        letter(c, s.letters[s.selected], left + dp(26f), y, 22f, accent.onAccent)
        if (name.isNotEmpty()) {
            ink.textAlign = Paint.Align.LEFT
            letter(c, name, left + dp(58f), y, 19f, text, Typeface.DEFAULT)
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
        // The bead steps off the line, well past the finger, with a stem back to its place on the line
        val x = onScreen(s, s.cx + inward * (reach(s, inward) + dp(24f)), dp(46f))
        if (s.rail) {
            fill.color = faded(accent.accent, 0.5f)
            c.drawRect(min(x, s.cx), by - dp(1.5f), max(x, s.cx), by + dp(1.5f), fill)
        }
        pill(c, x, by, dp(88f), dp(88f), accent.accent)
        letter(c, s.letters[s.selected], x, by, 44f, accent.onAccent)
    }

    // Ticks centred on the column, the same to either side, with a few letters set into them
    private fun dial(c: Canvas, s: State, inward: Float) {
        val step = (s.bottom - s.top) / s.letters.size
        val active = s.selected >= 0
        val out = reach(s, inward)
        // The tick for the letter under the finger, or for where the list is when nothing is touched
        val here = if (active) s.selected else s.position.toInt().coerceIn(0, s.letters.size - 1)
        fun tick(i: Int, y: Float, left: Float) {
            val g = swell(s, i)
            val x = onScreen(s, s.cx + inward * out * g, dp(30f))
            val inRange = i in s.letters.indices
            // A few letters are set into their ticks, and the dot that ends the list, as on the A-Z strip
            val resting = !active && i == here
            // Only the resting mark carries a letter; the other wide ticks just mark the scale
            val mark = if (resting) s.letters[i] else null
            val major = inRange && s.letters[i] in MAJOR
            val half = dp((if (resting) 22f else if (major) 17f else 7f) + 18f * g)
            fill.color = if (i == here) accent.accent else faded(text, (0.5f + 0.5f * g) * left)
            val thick = dp(if (i == here) 2f else 1f)
            if (mark != null) {
                // The tick breaks around its letter
                c.drawRect(x - half, y - thick, x - dp(7f), y + thick, fill)
                c.drawRect(x + dp(7f), y - thick, x + half, y + thick, fill)
                letter(c, mark, x, y, if (mark == "•") 16f else 11f, if (i == here) accent.accent else faded(text, 0.9f))
            } else c.drawRect(x - half, y - thick, x + half, y + thick, fill)
        }
        if (s.rail) {
            for (i in s.letters.indices) tick(i, s.top + step * (i + 0.5f), 1f)
            carryOn(s, ::tick)
        }
        if (!active) return
        val x = onScreen(s, s.cx + inward * out, dp(56f))
        val y = (s.top + step * (s.selected + 0.5f) - dp(120f)).coerceAtLeast(dp(60f))
        ink.setShadowLayer(dp(14f), 0f, dp(2f), faded(if (lightText) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), 0.7f))
        letter(c, s.letters[s.selected], x, y, 96f, accent.accent, thin)
        ink.clearShadowLayer()
    }

    companion object {
        const val LETTERS = 0
        const val DOTS = 1
        const val BEAD = 2
        const val DIAL = 3
        private val MAJOR = setOf("★", "A", "E", "J", "O", "T", "Z", "•")
        private const val FADE_DP = 100f // how far the marks carry on past each end
    }
}
