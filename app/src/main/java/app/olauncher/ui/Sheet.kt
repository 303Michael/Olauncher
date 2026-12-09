package app.olauncher.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialog
import app.olauncher.R

/** A scroll view that stops growing at [maxPx]. */
class BoundedScroll(ctx: Context, private val maxPx: Int) : ScrollView(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST))
    }
}

/**
 * The launcher's bottom sheet: menus, pickers and editors in the thumb zone, same Material look as Settings.
 * Add content top to bottom, then [show].
 */
class Sheet(private val ctx: Context) {
    val kit = SettingsKit(ctx)
    val dialog = AppCompatDialog(ctx, R.style.OlSheet)
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val sheetColor = if (kit.night) 0xFF2B2930.toInt() else 0xFFECE6F0.toInt()
        background = kit.shape(sheetColor, kit.radii(28f, 0f))
        setPadding(kit.dp(12), kit.dp(10), kit.dp(12), kit.dp(28))
    }
    var onDismiss: (() -> Unit)? = null

    init {
        val handle = View(ctx).apply { background = kit.shape(kit.outline, kit.radii(2f, 2f)) }
        root.addView(handle, LinearLayout.LayoutParams(kit.dp(32), kit.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = kit.dp(8) })
    }

    fun title(t: String) {
        root.addView(kit.tv(22f, kit.text).apply { text = t; setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(12)) })
    }

    fun label(t: String) {
        root.addView(kit.sectionLabel(t).apply { setPadding(kit.dp(12), kit.dp(14), kit.dp(12), kit.dp(4)) })
    }

    /** A menu row: closes the sheet, then runs [action]. */
    fun row(t: String, danger: Boolean = false, action: () -> Unit) {
        val v = kit.tv(16f, if (danger) kit.danger else kit.text).apply {
            text = t
            gravity = Gravity.CENTER_VERTICAL
            minHeight = kit.dp(56)
            setPadding(kit.dp(12), 0, kit.dp(12), 0)
            setOnClickListener { dismiss(); action() }
        }
        root.addView(v, LinearLayout.LayoutParams(-1, -2))
    }

    fun add(view: View, heightPx: Int? = null) {
        root.addView(view, LinearLayout.LayoutParams(-1, heightPx ?: -2))
    }

    fun addWeighted(view: View, heightPx: Int) {
        root.addView(view, LinearLayout.LayoutParams(-1, heightPx))
    }

    /** A scrolling area that never makes the sheet taller than [maxFraction] of the screen. */
    fun scrolling(content: View, maxFraction: Float = 0.6f) {
        val maxPx = (ctx.resources.displayMetrics.heightPixels * maxFraction).toInt()
        val sv = BoundedScroll(ctx, maxPx).apply { addView(content); isVerticalScrollBarEnabled = false }
        root.addView(sv, LinearLayout.LayoutParams(-1, -2))
    }

    fun field(hint: Int, value: String = "", singleLine: Boolean = true): EditText {
        val e = EditText(ctx).apply {
            setHint(hint)
            setText(value)
            if (singleLine) setSingleLine()
            setTextColor(kit.text)
            setHintTextColor(kit.muted)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
            background = kit.shape(kit.chipBg, kit.radii(28f, 28f))
            setPadding(kit.dp(20), kit.dp(14), kit.dp(20), kit.dp(14))
        }
        root.addView(e, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(8) })
        return e
    }

    fun note(t: String): TextView = kit.tv(14f, kit.muted).apply {
        text = t
        gravity = Gravity.CENTER
        setPadding(kit.dp(12), kit.dp(12), kit.dp(12), 0)
        root.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    /** Primary (filled) and optional secondary (text) buttons along the bottom. */
    fun buttons(primary: String, onPrimary: () -> Unit, secondary: String? = null, onSecondary: (() -> Unit)? = null, dismissOnPrimary: Boolean = true) {
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        if (secondary != null) {
            bar.addView(kit.tv(15f, kit.accent, true).apply {
                text = secondary
                gravity = Gravity.CENTER
                setPadding(kit.dp(20), 0, kit.dp(20), 0)
                setOnClickListener { dismiss(); onSecondary?.invoke() }
            }, LinearLayout.LayoutParams(-2, kit.dp(48)))
        }
        bar.addView(kit.tv(15f, kit.onAccentC, true).apply {
            text = primary
            gravity = Gravity.CENTER
            background = kit.shape(kit.accentC, kit.radii(24f, 24f))
            setPadding(kit.dp(24), 0, kit.dp(24), 0)
            setOnClickListener { if (dismissOnPrimary) dismiss(); onPrimary() }
        }, LinearLayout.LayoutParams(-2, kit.dp(48)).apply { marginStart = kit.dp(8) })
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(16) })
    }

    fun show(): Sheet {
        dialog.setContentView(root, ViewGroup.LayoutParams(-1, -2))
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            navigationBarColor = if (kit.night) 0xFF2B2930.toInt() else 0xFFECE6F0.toInt()
            if (android.os.Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
            setDimAmount(0.55f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
        return this
    }

    fun dismiss() = dialog.dismiss()
}
