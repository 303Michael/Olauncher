package app.olauncher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import app.olauncher.R
import app.olauncher.data.Prefs

/** Accent colour sheet: preset swatches, two taken from the wallpaper, and a hue slider. */
object AccentPicker {

    fun show(ctx: Context, prefs: Prefs, onSaved: () -> Unit) {
        val sheet = Sheet(ctx)
        val kit = sheet.kit
        var source = prefs.accentSource
        var hue = prefs.accentHue

        sheet.title(ctx.getString(R.string.accent_color))
        val swatches = ArrayList<Pair<View, () -> Boolean>>()
        val sample = kit.tv(14f, kit.text).apply {
            text = ctx.getString(R.string.accent_sample)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(16), 0, kit.dp(16), 0)
        }
        val button = kit.tv(14f, kit.text, true).apply {
            text = ctx.getString(R.string.links_save)
            gravity = Gravity.CENTER
            setPadding(kit.dp(24), 0, kit.dp(24), 0)
        }

        fun paint() {
            val a = Palette.of(ctx, kit.night, source, hue)
            sample.background = kit.shape(a.accentC, kit.radii(20f, 20f))
            sample.setTextColor(a.onAccentC)
            button.background = kit.ripple(a.accent, kit.radii(24f, 24f))
            button.setTextColor(a.onAccent)
            swatches.forEach { (v, on) ->
                v.isSelected = on()
                v.background = kit.shape(0, kit.radii(26f, 26f), if (on()) kit.text else 0)
            }
        }

        fun dot(color: Int, label: String, on: () -> Boolean, pick: () -> Unit): View {
            val box = FrameLayout(ctx).apply {
                setPadding(kit.dp(5), kit.dp(5), kit.dp(5), kit.dp(5))
                contentDescription = label
                setOnClickListener { pick(); paint() }
            }
            box.addView(View(ctx).apply { background = kit.shape(color, kit.radii(21f, 21f)) }, FrameLayout.LayoutParams(-1, -1))
            swatches.add(box to on)
            return box
        }

        fun row(views: List<View>) {
            val line = LinearLayout(ctx).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(4), 0, kit.dp(4)) }
            views.forEach { line.addView(it, LinearLayout.LayoutParams(0, kit.dp(48), 1f)) }
            sheet.add(line)
        }
        val slider = SeekBar(ctx)
        row(Palette.presets.map { h ->
            dot(Palette.of(ctx, kit.night, Palette.HUE, h).accent, "$h°", { source == Palette.HUE && hue == h }) {
                source = Palette.HUE; hue = h; slider.progress = h
            }
        })

        fun fromWallpaper(which: Int, label: Int) = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            val d = dot(Palette.of(ctx, kit.night, which, hue).accent, ctx.getString(label), { source == which }) { source = which }
            addView(d, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
            addView(kit.tv(14f, kit.text).apply { text = ctx.getString(label); setPadding(kit.dp(8), 0, 0, 0) })
            setOnClickListener { source = which; paint() }
        }
        sheet.add(fromWallpaper(Palette.WALLPAPER, R.string.accent_wallpaper))
        sheet.add(fromWallpaper(Palette.OPPOSITE, R.string.accent_opposite))

        slider.max = 359
        slider.progress = hue
        slider.contentDescription = ctx.getString(R.string.accent_custom)
        slider.progressDrawable = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360f, 0.75f, 0.85f)) },
        ).apply { cornerRadius = kit.dp(6).toFloat(); setSize(0, kit.dp(12)) }
        slider.splitTrack = false
        slider.thumbTintList = ColorStateList.valueOf(kit.text)
        slider.setPadding(kit.dp(20), kit.dp(14), kit.dp(20), kit.dp(14))
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                source = Palette.HUE; hue = value; paint()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        sheet.add(slider)

        val bottom = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(8), 0, 0) }
        bottom.addView(sample, LinearLayout.LayoutParams(0, kit.dp(48), 1f).apply { marginEnd = kit.dp(8) })
        bottom.addView(button, LinearLayout.LayoutParams(-2, kit.dp(48)))
        button.setOnClickListener {
            prefs.accentSource = source
            prefs.accentHue = hue
            sheet.dismiss()
            onSaved()
        }
        sheet.add(bottom)
        paint()
        sheet.show()
    }
}
