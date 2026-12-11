package app.olauncher.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialog
import app.olauncher.R
import app.olauncher.data.Prefs
import app.olauncher.helper.hideStatusBar
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import kotlin.math.abs

/** A scroll view that stops growing at [maxPx]. */
class BoundedScroll(ctx: Context, private val maxPx: Int) : ScrollView(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        // Also give way when the parent has less room than that, e.g. with the keyboard up
        val room = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) maxPx else minOf(maxPx, MeasureSpec.getSize(h))
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST))
    }
}

/**
 * The body of a sheet: a downward drag that starts on its heading (the handle, the title, and whatever
 * else sits above a list or the first menu row) pulls the sheet down, and far or fast enough closes it.
 */
internal class PullPanel(ctx: Context, private val onPulledAway: () -> Unit) : LinearLayout(ctx) {
    /** The first view that is not part of the heading. */
    var body: View? = null

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val density = ctx.resources.displayMetrics.density
    private var armed = false
    private var pulling = false
    private var downX = 0f
    private var downY = 0f
    private var startY = 0f
    private var tracker: VelocityTracker? = null

    init { isClickable = true }

    // Screen coordinates throughout: the sheet moves under the finger, so its own would jump about
    private fun track(e: MotionEvent) {
        val copy = MotionEvent.obtain(e)
        copy.offsetLocation(e.rawX - e.x, e.rawY - e.y)
        tracker?.addMovement(copy)
        copy.recycle()
    }

    private fun down(e: MotionEvent) {
        pulling = false
        downX = e.rawX
        downY = e.rawY
        // Stop where the rows start: a tap that slips a little on one must still count
        val heading = body?.top ?: height
        // A tall menu that is scrolled down scrolls back first
        armed = e.y < heading && ((parent as? ScrollView)?.scrollY ?: 0) == 0
        tracker?.recycle()
        tracker = if (armed) VelocityTracker.obtain() else null
        if (armed) track(e)
    }

    private fun startsPull(e: MotionEvent): Boolean {
        val dx = e.rawX - downX
        val dy = e.rawY - downY
        // Claim it from a surrounding scroll view before that one reaches its own threshold
        if (!armed || dy < slop / 2f || dy < abs(dx)) return false
        pulling = true
        startY = e.rawY
        parent.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(e)
            MotionEvent.ACTION_MOVE -> { if (armed) track(e); return pulling || startsPull(e) }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (armed) track(e)
                if (!pulling) startsPull(e)
                if (pulling) translationY = (e.rawY - startY).coerceAtLeast(0f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!pulling) {
                if (e.actionMasked == MotionEvent.ACTION_UP && abs(e.rawX - downX) < slop && abs(e.rawY - downY) < slop) performClick()
            } else {
                pulling = false
                tracker?.computeCurrentVelocity(1000)
                val speed = tracker?.yVelocity ?: 0f
                val far = translationY > minOf(height * 0.3f, 120 * density)
                val flung = speed > 900 * density && translationY > slop
                if (e.actionMasked == MotionEvent.ACTION_UP && speed > -300 * density && (far || flung))
                    animate().translationY(height.toFloat()).setDuration(160).withEndAction(onPulledAway).start()
                else animate().translationY(0f).setDuration(160).start()
            }
        }
        return true
    }
}

/** One line of a sheet menu. */
class MenuItem(
    val title: String,
    val danger: Boolean = false,
    val icon: Drawable? = null,
    val checked: Boolean = false,
    val typeface: Typeface? = null,
    val action: () -> Unit,
)

/**
 * The launcher's bottom sheet: menus, pickers and editors in the thumb zone, same Material look as Settings.
 * Add content top to bottom, then [show].
 */
class Sheet(private val ctx: Context) {
    companion object {
        private val open = mutableListOf<Sheet>()

        /** Sheets are windows of the activity: close them when it goes to the background or is rebuilt. */
        fun dismissAll() = open.toList().forEach { it.dismiss() }
    }

    val kit = SettingsKit(ctx)
    val dialog = AppCompatDialog(ctx, R.style.OlSheet)
    private val root = PullPanel(ctx) {
        // It has already slid away; the usual exit animation would show it a second time
        dialog.window?.setWindowAnimations(0)
        dismiss()
    }.apply {
        orientation = LinearLayout.VERTICAL
        val sheetColor = if (kit.night) 0xFF2B2930.toInt() else 0xFFECE6F0.toInt()
        background = kit.shape(sheetColor, kit.radii(28f, 0f))
        setPadding(kit.dp(12), kit.dp(10), kit.dp(12), kit.dp(24))
    }
    var onDismiss: (() -> Unit)? = null
    private var ownScroller = false

    init {
        val handle = View(ctx).apply { background = kit.shape(kit.outline, kit.radii(2f, 2f)) }
        root.addView(handle, LinearLayout.LayoutParams(kit.dp(32), kit.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = kit.dp(8) })
    }

    /** Marks where the heading ends, for pulling the sheet down. */
    private fun startBody(view: View) {
        if (root.body != null) return
        root.body = view
        // With no title the handle is all there is to take hold of, so give it more room
        if (root.childCount == 1) (root.getChildAt(0).layoutParams as LinearLayout.LayoutParams).bottomMargin = kit.dp(18)
    }

    fun title(t: String) {
        root.addView(kit.tv(22f, kit.text).apply { text = t; setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(12)) })
    }

    fun label(t: String) {
        root.addView(kit.sectionLabel(t).apply { setPadding(kit.dp(12), kit.dp(14), kit.dp(12), kit.dp(4)) })
    }

    val rowColor = if (kit.night) 0xFF37343E.toInt() else 0xFFFFFBFE.toInt()

    /** What the menu is about: an icon and a name. */
    fun header(t: String, icon: Drawable?) {
        val line = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(12))
        }
        if (icon != null) line.addView(ImageView(ctx).apply { setImageDrawable(icon) },
            LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)).apply { marginEnd = kit.dp(16) })
        line.addView(kit.tv(20f, kit.text).apply { text = t; maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    /** Menu rows as grouped cards, a gap between groups. A tap closes the sheet, then runs the row. */
    fun menu(vararg groups: List<MenuItem>) {
        groups.filter { it.isNotEmpty() }.forEachIndexed { g, items ->
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            startBody(box)
            items.forEachIndexed { i, item ->
                val row = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = kit.dp(52)
                    setPadding(kit.dp(16), 0, kit.dp(16), 0)
                    background = kit.ripple(rowColor, kit.radii(if (i == 0) 20f else 4f, if (i == items.lastIndex) 20f else 4f))
                    setOnClickListener { dismiss(); item.action() }
                }
                if (item.icon != null) row.addView(ImageView(ctx).apply { setImageDrawable(item.icon) },
                    LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(16) })
                row.addView(kit.tv(16f, if (item.danger) kit.danger else kit.text).apply {
                    text = item.title
                    item.typeface?.let { typeface = it; textSize = 20f }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (item.checked) {
                    row.addView(kit.tv(18f, kit.accent, true).apply { text = "✓" })
                    row.isSelected = true
                }
                box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = kit.dp(2) })
            }
            root.addView(box, LinearLayout.LayoutParams(-1, -2).apply { if (g > 0) topMargin = kit.dp(8) })
        }
    }

    /** A paragraph of explanation under the title. */
    fun message(t: String) {
        root.addView(kit.tv(15f, kit.muted).apply { text = t; setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(4)) },
            LinearLayout.LayoutParams(-1, -2))
    }

    fun add(view: View, heightPx: Int? = null) {
        startBody(view)
        root.addView(view, LinearLayout.LayoutParams(-1, heightPx ?: -2))
    }

    /** A list that scrolls itself: [heightPx] tall, shorter when the keyboard leaves less room. */
    fun addWeighted(view: View, heightPx: Int) {
        ownScroller = true
        startBody(view)
        root.addView(view, LinearLayout.LayoutParams(-1, heightPx, 1f))
    }

    /** A scrolling area that never makes the sheet taller than [maxFraction] of the screen. */
    fun scrolling(content: View, maxFraction: Float = 0.6f) {
        val maxPx = (ctx.resources.displayMetrics.heightPixels * maxFraction).toInt()
        val sv = BoundedScroll(ctx, maxPx).apply { addView(content); isVerticalScrollBarEnabled = false }
        ownScroller = true
        startBody(sv)
        root.addView(sv, LinearLayout.LayoutParams(-1, -2, 1f))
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
        Fonts.applyImported(Prefs(ctx), e)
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
                background = kit.ripple(0, kit.radii(24f, 24f))
                setOnClickListener { dismiss(); onSecondary?.invoke() }
            }, LinearLayout.LayoutParams(-2, kit.dp(48)))
        }
        bar.addView(kit.tv(15f, kit.onAccentC, true).apply {
            text = primary
            gravity = Gravity.CENTER
            background = kit.ripple(kit.accentC, kit.radii(24f, 24f))
            setPadding(kit.dp(24), 0, kit.dp(24), 0)
            setOnClickListener { if (dismissOnPrimary) dismiss(); onPrimary() }
        }, LinearLayout.LayoutParams(-2, kit.dp(48)).apply { marginStart = kit.dp(8) })
        startBody(bar)
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(16) })
    }

    fun show(): Sheet {
        // Tall menus (many shortcuts, a small screen) scroll rather than run off the top. A sheet with a
        // list of its own must not, or dragging the list would scroll the whole sheet instead.
        // Such a sheet also gets a window that stays full size, and makes room for the keyboard itself:
        // resizing the window for it could leave the buttons underneath.
        val steady = ownScroller && Build.VERSION.SDK_INT >= 30
        val content: View = when {
            steady -> FrameLayout(ctx).apply {
                setOnClickListener { dismiss() }
                addView(root, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            }
            ownScroller -> root
            else -> ScrollView(ctx).apply { addView(root); isVerticalScrollBarEnabled = false }
        }
        val height = if (steady) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        dialog.setContentView(content, ViewGroup.LayoutParams(-1, height))
        dialog.setOnDismissListener { open.remove(this); onDismiss?.invoke() }
        val window = dialog.window ?: return this
        window.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, height)
            setGravity(Gravity.BOTTOM)
            navigationBarColor = 0
            // Without this a full-size dialog gets a solid black bar behind the navigation buttons
            if (steady) addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            if (Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
            setDimAmount(0.55f)
            setSoftInputMode(
                if (steady) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
            if (ctx.isEinkDisplay() || ctx.isSystemAnimationsDisabled()) setWindowAnimations(0)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            // Reach the bottom edge, behind the navigation bar, but still sit on top of the keyboard
            window.attributes = window.attributes.apply {
                fitInsetsTypes = WindowInsets.Type.statusBars() or (if (steady) 0 else WindowInsets.Type.ime())
            }
            // The dialog's own insets report no navigation bar here, so ask the window manager for its height
            val bar = ctx.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
                .getInsets(WindowInsets.Type.navigationBars()).bottom
            root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, kit.dp(12) + bar)
            // Ask the top view: the dialog's own wrappers use the insets up before the content sees them
            if (steady) window.decorView.setOnApplyWindowInsetsListener { v, insets ->
                val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
                content.setPadding(0, 0, 0, keyboard)
                root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, kit.dp(12) + if (keyboard > 0) 0 else bar)
                v.onApplyWindowInsets(insets)
            }
        }
        val hideBar = !Prefs(ctx).showStatusBar
        if (hideBar) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        open.add(this)
        dialog.show()
        if (hideBar) {
            window.hideStatusBar()
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        return this
    }

    fun dismiss() = dialog.dismiss()
}
