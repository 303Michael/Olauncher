package app.olauncher.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import app.olauncher.R
import app.olauncher.data.Prefs

/** Builds the Material 3 style rows of the settings screen: stepper, switch, segmented buttons, chevron. */
class SettingsKit(private val ctx: Context) {
    private val d = ctx.resources.displayMetrics.density
    private val typeface: Typeface = Fonts.typeface(Prefs(ctx))
    val night = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    // Menus follow the light / dark theme, whatever colour the text over the wallpaper is
    val text = if (night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val muted = (text and 0x00FFFFFF) or 0xB3000000.toInt()
    val rowBg = if (night) 0xF2211F26.toInt() else 0xF2F3EDF2.toInt()
    val chipBg = (text and 0x00FFFFFF) or 0x33000000
    val outline = (text and 0x00FFFFFF) or 0x66000000
    private val palette = Prefs(ctx).let { Palette.of(ctx, night, it.accentSource, it.accentHue) }
    val accent = palette.accent
    val accentC = palette.accentC
    val onAccentC = palette.onAccentC
    val danger = if (night) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
    val onAccent = palette.onAccent

    fun dp(v: Int) = (v * d).toInt()

    fun tv(size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        typeface = if (bold) Typeface.create(this@SettingsKit.typeface, Typeface.BOLD) else this@SettingsKit.typeface
    }

    fun shape(color: Int, r: FloatArray, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadii = r
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    /** [shape] that lights up under the finger. A see-through shape still ripples within its outline. */
    fun ripple(color: Int, r: FloatArray, stroke: Int = 0) = RippleDrawable(
        ColorStateList.valueOf((text and 0x00FFFFFF) or 0x33000000), shape(color, r, stroke), shape(-1, r)
    )

    fun radii(top: Float, bottom: Float) =
        floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom).map { it * d }.toFloatArray()

    fun sectionLabel(t: String): View = tv(14f, accent, true).apply {
        text = t
        setPadding(dp(16), dp(20), dp(16), dp(8))
    }

    /** Puts the rows into a grouped list: big outer corners, small ones between neighbours. */
    fun group(parent: LinearLayout, rows: List<View>) {
        rows.forEachIndexed { i, v ->
            val first = i == 0
            val last = i == rows.lastIndex
            val r = radii(if (first) 24f else 6f, if (last) 24f else 6f)
            v.background = if (v.hasOnClickListeners()) ripple(rowBg, r) else shape(rowBg, r)
            parent.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(2) })
        }
    }

    private fun base(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(64)
        setPadding(dp(16), dp(10), dp(16), dp(10))
    }

    private fun titles(title: String, sub: String?): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(tv(16f, text).apply { this.text = title })
        if (!sub.isNullOrEmpty()) addView(tv(13f, muted).apply { this.text = sub; setPadding(0, dp(2), 0, 0) })
    }

    private fun rowOf(title: String, sub: String?, trailing: View?, onTap: (() -> Unit)? = null, onLong: (() -> Unit)? = null): LinearLayout =
        base().apply {
            addView(titles(title, sub), LinearLayout.LayoutParams(0, -2, 1f))
            if (trailing != null) addView(trailing, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
            if (onTap != null) setOnClickListener { onTap() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }

    fun switchRow(title: String, sub: String?, get: () -> Boolean, set: (Boolean) -> Unit): View {
        val sw = SwitchCompat(ctx).apply {
            isChecked = get()
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(onAccent, muted)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(accent, chipBg)
            )
            contentDescription = title
            isClickable = false
        }
        return rowOf(title, sub, sw, onTap = {
            set(!get())
            sw.isChecked = get()
        })
    }

    /** A value with a chevron: opens a picker or a screen. */
    fun chevronRow(title: String, value: () -> String?, dim: () -> Boolean = { false }, onTap: () -> Unit, onLong: (() -> Unit)? = null): View {
        val chev = tv(22f, muted).apply { this.text = "›" }
        val row = rowOf(title, value(), chev, onTap, onLong)
        row.alpha = if (dim()) 0.5f else 1f
        return row
    }

    /** A row showing a colour, which opens its picker. */
    fun colorRow(title: String, color: Int, onTap: () -> Unit): View = rowOf(
        title, null, View(ctx).apply {
            background = shape(color, radii(14f, 14f))
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        }, onTap,
    ).apply { getChildAt(1).layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(12) } }

    fun actionRow(title: String, onTap: () -> Unit): View = rowOf(title, null, tv(22f, muted).apply { text = "›" }, onTap)

    fun stepperRow(title: String, get: () -> Int, set: (Int) -> Unit, min: Int, max: Int, step: Int, fmt: (Int) -> String = { it.toString() }): View {
        val value = tv(16f, text, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(40)
            this.text = fmt(get())
        }
        fun button(sym: String, delta: Int) = tv(22f, text).apply {
            this.text = sym
            gravity = Gravity.CENTER
            contentDescription = (if (delta < 0) "Decrease " else "Increase ") + title
            background = ripple(0, radii(22f, 22f))
            setOnClickListener {
                val v = (get() + delta).coerceIn(min, max)
                if (v != get()) { set(v) }
                value.text = fmt(get())
            }
        }
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(chipBg, radii(22f, 22f))
            addView(button("−", -step), LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(value, LinearLayout.LayoutParams(-2, dp(44)))
            addView(button("+", step), LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        return rowOf(title, null, pill)
    }

    /** Title with a row of segmented buttons under it. [set] may refuse; the selection always follows [get]. */
    fun segmentedRow(title: String, labels: List<String>, get: () -> Int, set: (Int) -> Unit): View {
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val cells = labels.map { tv(14f, text, true).apply { gravity = Gravity.CENTER; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(4), 0, dp(4), 0) } }
        fun refresh() {
            cells.forEachIndexed { i, c ->
                val on = i == get()
                c.text = (if (on) "✓ " else "") + labels[i]
                c.setTextColor(if (on) onAccentC else text)
                val r = if (i == 0) floatArrayOf(22f, 22f, 0f, 0f, 0f, 0f, 22f, 22f)
                else if (i == cells.lastIndex) floatArrayOf(0f, 0f, 22f, 22f, 22f, 22f, 0f, 0f)
                else FloatArray(8)
                c.background = ripple(if (on) accentC else 0, r.map { it * d }.toFloatArray(), outline)
            }
        }
        cells.forEachIndexed { i, c ->
            c.setOnClickListener { set(i); refresh() }
            bar.addView(c, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = -dp(1) })
        }
        refresh()
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(14))
            addView(tv(16f, text).apply { this.text = title; setPadding(0, 0, 0, dp(10)) })
            addView(bar, LinearLayout.LayoutParams(-1, -2))
        }
    }

    /** One item of the bottom section bar. */
    fun navItem(icon: Int, label: String, onTap: () -> Unit): Pair<View, (Boolean) -> Unit> {
        val pill = android.widget.ImageView(ctx).apply {
            setImageResource(icon)
            scaleType = android.widget.ImageView.ScaleType.CENTER
        }
        val cap = tv(12f, muted, true).apply { text = label; gravity = Gravity.CENTER }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(8))
            contentDescription = label
            background = ripple(0, radii(24f, 24f))
            addView(pill, LinearLayout.LayoutParams(dp(64), dp(32)))
            addView(cap, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
            setOnClickListener { onTap() }
        }
        val select = { on: Boolean ->
            pill.background = if (on) shape(accentC, radii(16f, 16f)) else null
            pill.imageTintList = ColorStateList.valueOf(if (on) onAccentC else muted)
            cap.setTextColor(if (on) text else muted)
        }
        select(false)
        return box to select
    }

    fun cardBackground() = shape(rowBg, radii(28f, 28f))

    fun barBackground() = shape(
        if (night) 0xF0211F26.toInt() else 0xF0F3EDF2.toInt(), radii(28f, 28f)
    )
}
