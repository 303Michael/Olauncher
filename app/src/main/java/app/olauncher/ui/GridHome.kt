package app.olauncher.ui

import app.olauncher.data.shortcutIdentity
import android.widget.PopupWindow
import android.os.Build
import android.graphics.drawable.ColorDrawable
import android.graphics.Color
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.GridItem
import app.olauncher.data.GridStore
import app.olauncher.data.LinkRow
import app.olauncher.data.Prefs
import app.olauncher.helper.getColorFromAttr
import app.olauncher.helper.deletePinnedShortcut
import app.olauncher.helper.getUserHandleFromString
import app.olauncher.helper.isSystemApp
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.openWallpaperPicker
import app.olauncher.helper.uninstall
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * The grid home: swipeable pages of apps and widgets, and an optional dock.
 * Lives inside HomeFragment when Home style is Grid.
 */
class GridHome(
    context: Context,
    private val prefs: Prefs,
    private val viewModel: MainViewModel,
    private val host: AppWidgetHost,
    private val cb: Callbacks,
    private val widgetViews: WidgetViews,
) : FrameLayout(context) {

    /**
     * Widget views kept by the home fragment, so they outlive this view: the home is rebuilt each time the
     * app list closes, and making every widget again (and telling it its size again) is slow and makes it flicker.
     */
    class WidgetViews {
        val views = HashMap<Int, AppWidgetHostView>()
        val sizes = HashMap<Int, Pair<Int, Int>>()
        fun forget(id: Int) {
            views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            sizes.remove(id)
        }
    }

    /** Releases a widget id for good, and the view that showed it. */
    private fun deleteWidget(id: Int) {
        host.deleteAppWidgetId(id)
        widgetViews.forget(id)
    }

    interface Callbacks {
        fun pickApp(flag: Int)
        fun openAllApps()
        fun openSettings()
        fun launchBind(intent: Intent)
        fun launchConfigure(intent: Intent)
        fun configureInProfile(widgetId: Int)
        fun swipeLeft()
        fun swipeRight()
        fun swipeDown()
    }

    private val store = GridStore(prefs)
    private val awm = AppWidgetManager.getInstance(context)
    private val density = resources.displayMetrics.density
    private val textColor = context.getColorFromAttr(R.attr.primaryColor)
    private val kit = SettingsKit(context)
    private val surface = Palette.sheetColor(kit.night)
    private var barTop = 0
    private var barBottom = 0
    private val pages = HashMap<Int, PageView>()
    private val pager = ViewPager2(context)
    private val dots = TextView(context)
    private val dockRow = LinearLayout(context)
    private val content = LinearLayout(context)

    private fun dp(v: Int) = (v * density).toInt()

    // ---- moving items already on the pages ----

    private var dragItem: GridItem? = null
    private var dragView: View? = null
    private var ghost: ImageView? = null
    private var highlight: View? = null
    private val removeBar = TextView(context)
    private var needCancel = false
    private var lastX = 0f
    private var lastY = 0f
    private var edgeSide = 0
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragMoved = false
    private val edgeRun = object : Runnable {
        override fun run() {
            val next = pager.currentItem + edgeSide
            if (dragItem != null && edgeSide != 0 && next in 0 until prefs.homePages) {
                pager.setCurrentItem(next, true)
                postDelayed(this, 900)
            }
        }
    }

    private var dragFromDock = false

    private fun startDrag(item: GridItem, view: View, fromDock: Boolean = false) {
        if (dragItem != null) return // a widget and what lies under it can both time the same hold
        if (placing() || dragItem != null || view.width == 0 || view.height == 0) return
        dragItem = item
        dragView = view
        dragFromDock = fromDock
        needCancel = true
        dragStartX = lastX; dragStartY = lastY; dragMoved = false
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        try { view.draw(android.graphics.Canvas(bmp)) } catch (_: Exception) {}
        ghost = ImageView(context).apply {
            setImageBitmap(bmp)
            alpha = 0.85f
            scaleX = 1.1f; scaleY = 1.1f
        }
        addView(ghost, LayoutParams(view.width, view.height))
        highlight = View(context).also { addView(it, LayoutParams(1, 1)) }
        removeBar.gravity = Gravity.CENTER_VERTICAL
        removeBar.textSize = 15f
        removeBar.compoundDrawablePadding = dp(10)
        removeBar.setPadding(dp(24), 0, dp(28), 0)
        removeBar.elevation = dp(6).toFloat()
        Fonts.applyImported(prefs, removeBar)
        paintRemove(false)
        removeBar.visibility = View.INVISIBLE // a hold that doesn't move opens the menu instead
        addView(removeBar, LayoutParams(-2, dp(56), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = max(barTop, dp(28)) + dp(8)
        })
        view.alpha = 0.25f
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        moveDrag()
    }

    private fun overRemove() = removeBar.width > 0 &&
        lastX >= removeBar.left && lastX <= removeBar.right && lastY >= removeBar.top && lastY <= removeBar.bottom

    private fun paintRemove(over: Boolean) {
        val fg = if (!over) kit.text else if (kit.night) 0xFF690005.toInt() else Color.WHITE
        removeBar.setText(if (over) R.string.release_to_remove else R.string.grid_remove)
        removeBar.setTextColor(fg)
        removeBar.background = kit.shape(if (over) kit.danger else surface, kit.radii(28f, 28f))
        val icon = context.getDrawable(R.drawable.ic_trash)?.mutate()?.apply { setTint(fg) }
        removeBar.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
    }

    // Removing a shortcut from the home also unpins it, so it does not reappear in the app list
    private fun unpinIfShortcut(item: GridItem) {
        if (item.type != "shortcut") return
        if (shortcutIdentity(item.pkg, item.shortcutId, item.user) in prefs.shortcutsInList) return
        try {
            context.deletePinnedShortcut(item.pkg, item.shortcutId, getUserHandleFromString(context, item.user))
        } catch (_: Exception) {}
    }

    private fun dockTop(): Float {
        val a = IntArray(2); val b = IntArray(2)
        dockRow.getLocationOnScreen(a); getLocationOnScreen(b)
        return (a[1] - b[1]).toFloat()
    }

    private fun overDock(): Boolean {
        val item = dragItem ?: return false
        return prefs.dockEnabled && item.type != "widget" && item.type != "links" && dockRow.visibility == View.VISIBLE && lastY >= dockTop()
    }

    // Where in the dock the dragged icon would be inserted
    private fun dockIndex(): Int {
        val others = store.dock.take(prefs.dockSlots).filter { it !== dragItem }
        val slots = others.size + 1
        val inner = dockRow.width - dockRow.paddingLeft - dockRow.paddingRight
        val w = inner.toFloat() / slots
        return ((lastX - dockRow.left - dockRow.paddingLeft) / w).toInt().coerceIn(0, others.size)
    }

    private fun dockHasRoom() = dragFromDock || store.dock.size < prefs.dockSlots

    private fun step(item: GridItem) = if (item.isWidget) 1f / prefs.widgetSnap else 1f

    private fun snap(value: Float, step: Float) = Math.round(value / step) * step

    // Page, column, row the dragged item would drop into, or null when not valid
    private fun dragTarget(): FloatArray? {
        val item = dragItem ?: return null
        val pv = pages[pager.currentItem] ?: return null
        val a = IntArray(2); val b = IntArray(2)
        pv.getLocationOnScreen(a); getLocationOnScreen(b)
        val fx = lastX + b[0] - a[0]
        val fy = lastY + b[1] - a[1]
        val cx = snap(fx / pv.cellW() - item.sx / 2f, step(item)).coerceIn(0f, prefs.gridCols - item.sx)
        val cy = snap(fy / pv.cellH() - item.sy / 2f, step(item)).coerceIn(0f, prefs.gridRows - item.sy)
        return floatArrayOf(pager.currentItem.toFloat(), cx, cy)
    }

    private fun moveDrag() {
        val item = dragItem ?: return
        val g = ghost ?: return
        if (abs(lastX - dragStartX) > tapSlop * 2 || abs(lastY - dragStartY) > tapSlop * 2) dragMoved = true
        g.translationX = lastX - g.layoutParams.width / 2f
        g.translationY = lastY - g.layoutParams.height / 2f
        val h = highlight ?: return
        val t = dragTarget()
        val pv = pages[pager.currentItem]
        if (overDock() && !overRemove()) {
            val others = store.dock.take(prefs.dockSlots).count { it !== item }
            val slots = others + 1
            val inner = dockRow.width - dockRow.paddingLeft - dockRow.paddingRight
            val w = inner.toFloat() / slots
            val lp = h.layoutParams
            lp.width = w.toInt(); lp.height = dockRow.height
            h.layoutParams = lp
            h.translationX = dockRow.left + dockRow.paddingLeft + dockIndex() * w
            h.translationY = dockTop()
            h.setBackgroundColor(if (dockHasRoom()) 0x55FFFFFF else 0x55FF4040)
            h.visibility = View.VISIBLE
        } else if (t == null || pv == null || overRemove()) {
            h.visibility = View.GONE
        } else {
            val a = IntArray(2); val b = IntArray(2)
            pv.getLocationOnScreen(a); getLocationOnScreen(b)
            val lp = h.layoutParams
            lp.width = (pv.cellW() * item.sx).toInt(); lp.height = (pv.cellH() * item.sy).toInt()
            h.layoutParams = lp
            h.translationX = a[0] - b[0] + t[1] * pv.cellW()
            h.translationY = a[1] - b[1] + t[2] * pv.cellH()
            h.setBackgroundColor(if (store.canPlace(item, t[0].toInt(), t[1], t[2], item.sx, item.sy)) 0x55FFFFFF else 0x55FF4040)
            h.visibility = View.VISIBLE
        }
        if (overRemove() != removeBar.isSelected) {
            removeBar.isSelected = overRemove()
            paintRemove(removeBar.isSelected)
        }
        if (dragMoved) removeBar.visibility = View.VISIBLE else { h.visibility = View.GONE; return }
        val side = if (lastX < dp(36)) -1 else if (lastX > width - dp(36)) 1 else 0
        if (side != edgeSide) {
            removeCallbacks(edgeRun)
            edgeSide = side
            if (side != 0) postDelayed(edgeRun, 500)
        }
    }

    private fun endDrag(drop: Boolean) {
        val item = dragItem ?: return
        removeCallbacks(edgeRun)
        edgeSide = 0
        val justHeld = drop && !dragMoved
        val inDock = dragFromDock
        if (drop && !justHeld) {
            if (overRemove() && (item.type == "widget" || item.type == "links")) {
                removeWithUndo(item)
            } else if (overRemove()) {
                unpinIfShortcut(item)
                store.items.remove(item)
                store.dock.remove(item)
                store.save()
            } else if (overDock()) {
                if (dockHasRoom()) {
                    val idx = dockIndex()
                    store.items.remove(item)
                    store.dock.remove(item)
                    store.dock.add(idx.coerceAtMost(store.dock.size), item)
                    store.save()
                }
            } else {
                val t = dragTarget()
                if (t != null && store.canPlace(item, t[0].toInt(), t[1], t[2], item.sx, item.sy)) {
                    item.page = t[0].toInt(); item.x = t[1]; item.y = t[2]
                    if (dragFromDock) store.dock.remove(item)
                    // What was just dropped goes on top
                    store.items.remove(item)
                    store.items.add(item)
                    store.save()
                }
            }
        }
        ghost?.let { removeView(it) }
        highlight?.let { removeView(it) }
        removeView(removeBar)
        removeBar.isSelected = false
        ghost = null; highlight = null; dragView = null; dragItem = null
        renderDock()
        pages.values.forEach { it.render() }
        catchUpEdits()
        // Held and let go without moving: a widget goes into resize mode, everything else opens its menu
        if (justHeld) when (item.type) {
            "widget" -> showWidgetMenu(item)
            "links" -> showLinksMenu(item)
            else -> showIconMenu(item, inDock)
        }
    }

    // ---- resizing a widget ----

    private var rzItem: GridItem? = null
    private var rzFrame: View? = null
    private val rzHandles = ArrayList<View>()
    private var rzBar: LinearLayout? = null
    private var rzActive = -1

    private fun rzOrigin(): Pair<IntArray, IntArray>? {
        val pv = pages[rzItem?.page ?: return null] ?: return null
        val a = IntArray(2); val b = IntArray(2)
        pv.getLocationOnScreen(a); getLocationOnScreen(b)
        return a to b
    }

    private fun startResize(item: GridItem) {
        if (item.page != pager.currentItem) return
        rzItem = item
        val frame = View(context)
        frame.background = android.graphics.drawable.GradientDrawable().apply {
            setStroke(dp(2), 0xFFFFFFFF.toInt()); setColor(0x22FFFFFF)
        }
        addView(frame, LayoutParams(1, 1))
        rzFrame = frame
        repeat(4) {
            val h = View(context)
            h.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFFFFFFFF.toInt()); setStroke(dp(2), 0xFF202020.toInt())
            }
            addView(h, LayoutParams(dp(26), dp(26)))
            rzHandles.add(h)
        }
        val bar = card(
            context.getString(R.string.resize_title), context.getString(R.string.resize_note),
            listOf(cardButton(R.string.grid_done, true) { endResize() }),
        ) { endResize() }
        addView(bar, LayoutParams(-1, -2, Gravity.BOTTOM))
        rzBar = bar
        rzLayout()
        // A widget low on the page would be hidden under the card: start it at the top instead
        bar.post {
            val handle = rzHandles.getOrNull(3) ?: return@post
            if (handle.translationY + dp(26) > bar.top) moveCard(bar, true)
        }
    }

    // ---- bottom cards (resize, placement) ----

    /** A small sheet that leaves the home screen usable. Tapping it moves it to the other edge. */
    private fun card(title: String, note: String, buttons: List<TextView>, onPulledAway: () -> Unit): LinearLayout {
        val box = PullPanel(context, onPulledAway)
        box.orientation = LinearLayout.VERTICAL
        box.elevation = dp(6).toFloat()
        box.addView(
            View(context).apply { background = kit.shape(kit.outline, kit.radii(2f, 2f)) },
            LinearLayout.LayoutParams(dp(32), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10) })
        box.addView(kit.tv(18f, kit.text).apply { text = title; setPadding(dp(8), 0, dp(8), 0) })
        box.addView(kit.tv(13f, kit.muted).apply { text = note; setPadding(dp(8), dp(4), dp(8), dp(14)) })
        val row = LinearLayout(context)
        box.body = row
        buttons.forEachIndexed { i, b ->
            row.addView(b, LinearLayout.LayoutParams(0, dp(56), 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
        dressCard(box, false)
        box.setOnClickListener { moveCard(box, (box.layoutParams as LayoutParams).gravity == Gravity.BOTTOM) }
        return box
    }

    private fun cardButton(label: Int, primary: Boolean, action: () -> Unit) = kit.tv(15f, if (primary) kit.onAccent else kit.text, true).apply {
        setText(label)
        gravity = Gravity.CENTER
        background = kit.ripple(if (primary) kit.accent else kit.chipBg, kit.radii(28f, 28f))
        setOnClickListener { action() }
    }

    private fun dressCard(box: View, atTop: Boolean) {
        box.background = kit.shape(surface, if (atTop) kit.radii(0f, 28f) else kit.radii(28f, 0f))
        box.setPadding(
            dp(16), if (atTop) max(barTop, dp(28)) + dp(8) else dp(12),
            dp(16), if (atTop) dp(16) else max(barBottom, dp(12)) + dp(12),
        )
    }

    private fun moveCard(box: View, toTop: Boolean) {
        val lp = box.layoutParams as LayoutParams
        lp.gravity = if (toTop) Gravity.TOP else Gravity.BOTTOM
        box.layoutParams = lp
        dressCard(box, toTop)
    }

    private fun onCard(card: View?, y: Float) =
        card != null && card.visibility == View.VISIBLE && y >= card.top && y <= card.bottom

    private fun rzLayout() {
        val item = rzItem ?: return
        val pv = pages[item.page] ?: return
        val (a, b) = rzOrigin() ?: return
        val l = a[0] - b[0] + item.x * pv.cellW()
        val t = a[1] - b[1] + item.y * pv.cellH()
        val w = item.sx * pv.cellW()
        val h = item.sy * pv.cellH()
        rzFrame?.let {
            val lp = it.layoutParams; lp.width = w.toInt(); lp.height = h.toInt(); it.layoutParams = lp
            it.translationX = l; it.translationY = t
        }
        val hs = dp(13)
        val centers = listOf(l to t + h / 2, l + w / 2 to t, l + w to t + h / 2, l + w / 2 to t + h)
        rzHandles.forEachIndexed { i, v -> v.translationX = centers[i].first - hs; v.translationY = centers[i].second - hs }
    }

    private fun rzHit(): Int {
        var best = -1
        var bestD = dp(36).toFloat()
        rzHandles.forEachIndexed { i, v ->
            val cx = v.translationX + dp(13); val cy = v.translationY + dp(13)
            val d = Math.hypot((lastX - cx).toDouble(), (lastY - cy).toDouble()).toFloat()
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    private fun rzMove() {
        val item = rzItem ?: return
        val pv = pages[item.page] ?: return
        val (a, b) = rzOrigin() ?: return
        val cx = snap((lastX + b[0] - a[0]) / pv.cellW(), step(item))
        val cy = snap((lastY + b[1] - a[1]) / pv.cellH(), step(item))
        var l = item.x; var t = item.y
        var r = item.x + item.sx; var bt = item.y + item.sy
        // Never smaller than one cell
        when (rzActive) {
            0 -> l = cx.coerceIn(0f, max(0f, r - 1))
            1 -> t = cy.coerceIn(0f, max(0f, bt - 1))
            2 -> r = cx.coerceIn(minOf(l + 1, prefs.gridCols.toFloat()), prefs.gridCols.toFloat())
            3 -> bt = cy.coerceIn(minOf(t + 1, prefs.gridRows.toFloat()), prefs.gridRows.toFloat())
        }
        if (store.canPlace(item, item.page, l, t, r - l, bt - t)) {
            item.x = l; item.y = t; item.sx = r - l; item.sy = bt - t
            rzLayout()
        }
    }

    private fun endResize() {
        rzFrame?.let { removeView(it) }
        rzHandles.forEach { removeView(it) }
        rzBar?.let { removeView(it) }
        rzFrame = null; rzBar = null; rzHandles.clear()
        rzItem = null; rzActive = -1
        store.save()
        pages.values.forEach { it.render() }
        catchUpEdits()
    }

    // ---- widget menu ----

    private var popup: PopupWindow? = null

    fun dismissMenu() {
        popup?.dismiss()
        popup = null
    }

    // Opens beside the widget, like Nova's, not as a bottom sheet
    private fun showWidgetMenu(item: GridItem) {
        val pv = pages[item.page] ?: return
        dismissMenu()
        val list = LinearLayout(context)
        list.orientation = LinearLayout.VERTICAL
        list.background = kit.shape(surface, kit.radii(20f, 20f))
        list.setPadding(0, dp(8), 0, dp(8))
        fun row(label: Int, icon: Int, action: () -> Unit) {
            val t = kit.tv(16f, kit.text)
            t.setText(label)
            t.gravity = Gravity.CENTER_VERTICAL
            t.setPadding(dp(20), 0, dp(20), 0)
            t.compoundDrawablePadding = dp(16)
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(
                context.getDrawable(icon)?.mutate()?.apply { setTint(kit.text) }, null, null, null)
            t.background = kit.ripple(0, kit.radii(0f, 0f))
            t.setOnClickListener { dismissMenu(); action() }
            list.addView(t, LinearLayout.LayoutParams(-1, dp(52)))
        }
        row(R.string.widget_resize, R.drawable.ic_resize) { startResize(item) }
        awm.getAppWidgetInfo(item.widgetId)?.let { info ->
            row(R.string.menu_app_info, R.drawable.ic_info) { openAppInfo(context, info.profile, info.provider.packageName) }
        }
        if (store.overlapsAny(item)) {
            row(R.string.bring_front, R.drawable.ic_to_front) { restack(item, true) }
            row(R.string.send_back, R.drawable.ic_to_back) { restack(item, false) }
        }
        val w = dp(220)
        list.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val loc = IntArray(2)
        pv.getLocationOnScreen(loc)
        val left = (loc[0] + (item.x + item.sx / 2f) * pv.cellW() - w / 2f).toInt().coerceIn(dp(8), max(dp(8), width - w - dp(8)))
        var top = (loc[1] + (item.y + item.sy) * pv.cellH()).toInt() + dp(4)
        if (top + list.measuredHeight > resources.displayMetrics.heightPixels - dp(48))
            top = (loc[1] + item.y * pv.cellH()).toInt() - list.measuredHeight - dp(4)
        popup = PopupWindow(list, w, list.measuredHeight, true).apply {
            elevation = dp(8).toFloat()
            setBackgroundDrawable(ColorDrawable(0))
            showAtLocation(this@GridHome, Gravity.NO_GRAVITY, left, max(top, dp(40)))
        }
    }

    private fun restack(item: GridItem, front: Boolean) {
        store.restack(item, front)
        redraw()
    }

    // ---- removing a widget, with a way back ----

    private var removed: GridItem? = null
    private var removedAt = 0
    private var undoBar: View? = null
    private val forget = Runnable { commitRemoval() }

    // The widget's id is only released once undo is gone: releasing it can't be reversed
    private fun removeWithUndo(item: GridItem) {
        commitRemoval()
        removedAt = store.items.indexOf(item).coerceAtLeast(0)
        store.items.remove(item)
        store.dock.remove(item)
        store.save()
        removed = item
        val bar = LinearLayout(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.elevation = dp(6).toFloat()
        bar.background = kit.shape(surface, kit.radii(28f, 28f))
        bar.setPadding(dp(24), 0, dp(8), 0)
        bar.addView(kit.tv(15f, kit.text).apply { setText(R.string.widget_removed) })
        bar.addView(kit.tv(15f, kit.accent, true).apply {
            setText(R.string.undo)
            gravity = Gravity.CENTER
            setPadding(dp(20), 0, dp(20), 0)
            background = kit.ripple(0, kit.radii(22f, 22f))
            setOnClickListener { undoRemoval() }
        }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(16) })
        addView(bar, LayoutParams(-2, dp(56), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = max(barBottom, dp(12)) + dp(12)
        })
        undoBar = bar
        postDelayed(forget, 6000)
    }

    private fun clearUndo() {
        removeCallbacks(forget)
        undoBar?.let { removeView(it) }
        undoBar = null
        removed = null
    }

    fun commitRemoval() {
        val item = removed
        clearUndo()
        if (item?.type == "widget") deleteWidget(item.widgetId)
    }

    private fun undoRemoval() {
        val item = removed ?: return
        // Back where it was, or the nearest free spot if something has moved in
        val spot = if (store.canPlace(item, item.page, item.x, item.y, item.sx, item.sy)) floatArrayOf(item.x, item.y)
        else store.findFree(item.page, item.sx, item.sy, item.x, item.y)
        if (spot == null) {
            Toast.makeText(context, R.string.grid_no_room, Toast.LENGTH_SHORT).show()
            return
        }
        clearUndo()
        item.x = spot[0]; item.y = spot[1]
        store.items.add(removedAt.coerceAtMost(store.items.size), item)
        store.save()
        redraw()
    }

    // Releases widget ids that nothing refers to any more, which would otherwise keep updating unseen
    private fun releaseOrphans() {
        if (Build.VERSION.SDK_INT < 26 || store.unreadable) return
        val keep = store.items.filter { it.type == "widget" }.map { it.widgetId }.toMutableSet()
        keep.add(viewModel.pendingWidgetId)
        removed?.let { keep.add(it.widgetId) }
        host.appWidgetIds.filter { it !in keep }.forEach { deleteWidget(it) }
    }

    override fun onDetachedFromWindow() {
        dismissMenu()
        commitRemoval()
        super.onDetachedFromWindow()
    }

    // ---- placing something chosen in the app list ----

    private val tapSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var banner: View? = null
    private var placeDownX = 0f
    private var placeDownY = 0f
    private var placeDown = false

    private fun placing() = viewModel.placeApp != null || viewModel.placeWidget != null

    private fun refreshPlacement() {
        banner?.let { removeView(it) }
        banner = null
        val app = viewModel.placeApp
        val widget = viewModel.placeWidget
        if (app == null && widget == null) return
        val name = app?.appLabel ?: widget!!.loadLabel(context.packageManager).toString()
        val buttons = mutableListOf(cardButton(R.string.grid_cancel, false) { clearPlacement() })
        if (app != null && prefs.dockEnabled) buttons.add(cardButton(R.string.grid_to_dock, true) { placeInDock() })
        banner = card(context.getString(R.string.place_title, name), context.getString(R.string.place_note), buttons) { clearPlacement() }
        addView(banner, LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun clearPlacement() {
        viewModel.placeApp = null
        viewModel.placeWidget = null
        refreshPlacement()
    }

    private fun placeInDock() {
        val app = viewModel.placeApp ?: return
        if (store.dock.size >= prefs.dockSlots) {
            Toast.makeText(context, R.string.grid_dock_full, Toast.LENGTH_SHORT).show()
            return
        }
        store.dock.add(GridItem.fromApp(app))
        store.save()
        clearPlacement()
        renderDock()
    }

    private fun placeAt(rawX: Float, rawY: Float) {
        val page = pager.currentItem
        val pv = pages[page] ?: return
        val loc = IntArray(2)
        pv.getLocationOnScreen(loc)
        val cx = ((rawX - loc[0]) / pv.cellW()).toInt().coerceIn(0, prefs.gridCols - 1)
        val cy = ((rawY - loc[1]) / pv.cellH()).toInt().coerceIn(0, prefs.gridRows - 1)
        val app = viewModel.placeApp
        val widget = viewModel.placeWidget
        if (app != null) {
            val spot = store.findFree(page, 1f, 1f, cx.toFloat(), cy.toFloat())
            if (spot == null) {
                Toast.makeText(context, R.string.grid_no_room, Toast.LENGTH_SHORT).show()
                return
            }
            store.items.add(GridItem.fromApp(app, page, spot[0], spot[1]))
            store.save()
            clearPlacement()
            pv.render()
        } else if (widget != null) {
            clearPlacement()
            startAddWidget(widget, page, cx, cy)
        }
    }

    init {
        content.orientation = LinearLayout.VERTICAL
        // Read before the pager reports page 0 on creation, which would overwrite it
        val savedPage = viewModel.homePage.coerceIn(0, prefs.homePages - 1)
        pager.adapter = PageAdapter()
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                viewModel.homePage = position
                updateDots(position)
            }
        })
        // Jumping to the remembered page before the pager has been laid out leaves it blank
        pager.doOnLayout { pager.setCurrentItem(savedPage, false) }
        content.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))

        dots.gravity = Gravity.CENTER
        dots.setTextColor(textColor)
        dots.textSize = 12f * prefs.fontScaleNav / 100f
        dots.typeface = Fonts.typeface(prefs)
        dots.alpha = 0.6f
        content.addView(dots, LinearLayout.LayoutParams(-1, dp(20)))

        dockRow.gravity = Gravity.CENTER
        dockRow.setPadding(dp(12), dp(4), dp(12), dp(4))
        dockRow.setOnLongClickListener { showDockMenu(); true }
        content.addView(dockRow, LinearLayout.LayoutParams(-1, dp(72)))

        addView(content, LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            content.setPadding(0, max(bars.top, dp(28)) + dp(12), 0, max(bars.bottom, dp(12)))
            barTop = bars.top
            barBottom = bars.bottom
            insets
        }
        content.setPadding(0, dp(40), 0, dp(16))

        refreshPlacement()
        updateDots(0)
        renderDock()
    }

    // ---- public hooks used by HomeFragment ----

    fun onResume() {
        // Coming back from an app usually changes nothing: then leave the pages (and their widgets) as they are
        val before = prefs.gridLayout
        if (dragItem == null && rzItem == null && !linksEditing) store.reload()
        releaseOrphans()
        takeHomeEdits(redraw = false)
        consumePendingPick()
        refreshPlacement()
        if (prefs.gridLayout != before) redraw()
    }

    fun showFirstPage() {
        dismissMenu()
        if (pager.currentItem != 0) pager.setCurrentItem(0, true)
    }

    fun onBindResult(ok: Boolean) {
        val info = viewModel.pendingWidgetInfo
        if (ok && info != null) configureOrFinish(info) else dropPendingWidget()
    }

    fun onConfigureResult(ok: Boolean) {
        if (ok) finishWidget() else dropPendingWidget()
    }

    private fun dropPendingWidget() {
        val id = viewModel.pendingWidgetId
        if (id != -1) deleteWidget(id)
        viewModel.pendingWidgetId = -1
        viewModel.pendingWidgetInfo = null
    }

    private fun consumePendingPick() {
        val app = viewModel.pendingPick ?: return
        viewModel.pendingPick = null
        val target = viewModel.pendingTarget ?: return
        viewModel.pendingTarget = null
        if (target[0] == -2) {
            // Found by where it sits: the list of items can have changed while the app list was open
            val at = viewModel.pendingLinksAt ?: return
            viewModel.pendingLinksAt = null
            val owner = store.items.firstOrNull { it.type == "links" && it.page == at[0].toInt() && it.x == at[1] && it.y == at[2] } ?: return
            owner.links.add(LinkRow.fromApp(app))
            store.save()
            post { showLinksEditor(owner) }
            return
        }
        if (store.dock.size >= prefs.dockSlots) {
            Toast.makeText(context, R.string.grid_dock_full, Toast.LENGTH_SHORT).show()
            return
        }
        store.dock.add(GridItem.fromApp(app))
        store.save()
    }

    // ---- gestures: swipe up/down, and left/right when there is a single page ----

    private var downX = 0f
    private var downY = 0f
    private var ignoreGesture = false
    private var onWidget = false // down and sideways swipes are the widget's
    private var upIsWidgets = false // the widget under the finger scrolls, so up is its too

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastX = ev.x; lastY = ev.y
        if (rzItem != null) {
            val inBar = onCard(rzBar, ev.y)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    rzActive = if (inBar) -1 else rzHit()
                    if (inBar) return super.dispatchTouchEvent(ev)
                    if (rzActive == -1) {
                        // Tapping outside the frame finishes resizing
                        val f = rzFrame
                        val outside = f == null || lastX < f.translationX || lastX > f.translationX + f.layoutParams.width ||
                            lastY < f.translationY || lastY > f.translationY + f.layoutParams.height
                        if (outside) endResize()
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> { if (rzActive != -1) rzMove(); return true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (inBar && rzActive == -1) return super.dispatchTouchEvent(ev)
                    if (rzActive != -1) {
                        rzActive = -1
                        store.save()
                        pages.values.forEach { it.render() }
                        rzLayout()
                    }
                    return true
                }
            }
            return inBar && super.dispatchTouchEvent(ev)
        }
        if (dragItem != null) {
            if (needCancel) {
                needCancel = false
                val c = MotionEvent.obtain(ev)
                c.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(c)
                c.recycle()
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> moveDrag()
                MotionEvent.ACTION_UP -> endDrag(true)
                MotionEvent.ACTION_CANCEL -> endDrag(false)
            }
            return true
        }
        if (placing()) {
            val inPager = ev.y >= pager.top && ev.y <= pager.bottom
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    placeDownX = ev.rawX; placeDownY = ev.rawY
                    placeDown = inPager && !onCard(banner, ev.y)
                }
                MotionEvent.ACTION_UP -> if (placeDown &&
                    abs(ev.rawX - placeDownX) < tapSlop && abs(ev.rawY - placeDownY) < tapSlop
                ) {
                    placeDown = false
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    placeAt(ev.rawX, ev.rawY)
                    return true
                }
            }
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y
                // Pulling a card down is not a swipe on the home screen
                ignoreGesture = onCard(banner, ev.y) || onCard(rzBar, ev.y)
                val page = pages[pager.currentItem]
                onWidget = page?.widgetAt(ev.x, ev.y - pager.top) == true
                upIsWidgets = page != null && scrollsAt(page, ev.rawX, ev.rawY)
            }

            // Open the list while the finger is still going up, and let it carry on as a scrub
            MotionEvent.ACTION_MOVE -> if (!ignoreGesture && !upIsWidgets && prefs.swipeUpScrubs &&
                ev.pointerCount == 1 && dragItem == null && rzItem == null && !placing()
            ) {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (-dy > dp(prefs.swipeUpDistanceDp) && -dy > abs(dx) * 1.5f) {
                    ignoreGesture = true
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    viewModel.scrubRawX = ev.rawX; viewModel.scrubRawY = ev.rawY
                    viewModel.swipeScrub = true
                    viewModel.scrubActive = true
                    cb.openAllApps()
                    return true
                }
            }

            MotionEvent.ACTION_UP -> if (!ignoreGesture) {
                val dx = ev.x - downX
                val dy = ev.y - downY
                val far = dp(80)
                if (dy < 0 && -dy > abs(dx) * 1.5f) {
                    if (!upIsWidgets && -dy > dp(prefs.swipeUpDistanceDp)) {
                        // Or a widget under the whole swipe would take the lift as a tap
                        val cancel = MotionEvent.obtain(ev)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        cb.openAllApps()
                        return true
                    }
                } else if (onWidget) {
                    // nothing: the widget had this one
                } else if (dy > far && dy > abs(dx) * 1.5f) {
                    cb.swipeDown()
                } else if (prefs.homePages == 1 && abs(dx) > far && abs(dx) > abs(dy) * 1.5f) {
                    if (dx < 0) cb.swipeLeft() else cb.swipeRight()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    // Whether anything under this screen point scrolls up and down (lists, calendars, card stacks)
    private fun scrollsAt(v: View, x: Float, y: Float): Boolean {
        if (v.visibility != View.VISIBLE) return false
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        if (x < at[0] || x >= at[0] + v.width || y < at[1] || y >= at[1] + v.height) return false
        if (v.canScrollVertically(1) || v.canScrollVertically(-1) || v is android.widget.StackView) return true
        return v is ViewGroup && (0 until v.childCount).any { scrollsAt(v.getChildAt(it), x, y) }
    }

    // ---- pages ----

    private fun updateDots(current: Int) {
        val n = prefs.homePages
        dots.text = if (n > 1) (0 until n).joinToString("  ") { if (it == current) "●" else "○" } else ""
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageAdapter.VH>() {
        inner class VH(val page: PageView) : RecyclerView.ViewHolder(page)

        override fun getItemCount() = prefs.homePages

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val p = PageView()
            p.layoutParams = ViewGroup.LayoutParams(-1, -1)
            return VH(p)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.page.index = position
            pages[position] = holder.page
            holder.page.render()
        }

        override fun onViewRecycled(holder: VH) {
            if (pages[holder.page.index] === holder.page) pages.remove(holder.page.index)
        }
    }

    private inner class PageView : ViewGroup(context) {
        var index = 0
        private var touchX = 0f
        private var touchY = 0f
        private val hint = TextView(context).apply {
            setText(R.string.grid_empty_hint)
            setTextColor(textColor)
            alpha = 0.5f
            gravity = Gravity.CENTER
            textSize = 14f
        }.also { Fonts.applyImported(prefs, it) }

        private val cols get() = prefs.gridCols
        private val rows get() = prefs.gridRows
        fun cellW() = width.toFloat() / cols
        fun cellH() = height.toFloat() / rows

        init {
            setOnLongClickListener {
                // A widget that ignores touches lets them fall through to the page; its own timer handles the hold
                if (widgetItemAt(touchX, touchY) == null) {
                    val cx = (touchX / cellW()).toInt().coerceIn(0, cols - 1)
                    val cy = (touchY / cellH()).toInt().coerceIn(0, rows - 1)
                    showPageMenu(index, cx, cy)
                }
                true
            }
        }

        // Widgets swallow long-presses, so time them here and take over the gesture
        private var widgetLongPress: Runnable? = null
        private var widgetLongPressFired = false
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop

        private fun cancelWidgetLongPress() {
            widgetLongPress?.let { removeCallbacks(it) }
            widgetLongPress = null
        }

        // Ends the hold here, not in onInterceptTouchEvent: that stops being called when the widget
        // under the finger takes no touches, and a plain tap would then turn into a drag
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE ->
                    if (abs(ev.x - touchX) > slop || abs(ev.y - touchY) > slop) cancelWidgetLongPress()

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancelWidgetLongPress()
            }
            return super.dispatchTouchEvent(ev)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchX = ev.x; touchY = ev.y
                    cancelWidgetLongPress()
                    widgetLongPressFired = false
                    widgetItemAt(ev.x, ev.y)?.let { item ->
                        val r = Runnable {
                            widgetLongPressFired = true
                            val v = (0 until childCount).map { getChildAt(it) }.firstOrNull { it.tag === item }
                            if (v != null) startDrag(item, v) else confirmRemove(item)
                        }
                        widgetLongPress = r
                        postDelayed(r, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                    }
                }
            }
            return widgetLongPressFired
        }

        // The widget under the finger, unless something else is drawn over it there
        private fun widgetItemAt(x: Float, y: Float): GridItem? {
            for (i in childCount - 1 downTo 0) {
                val c = getChildAt(i)
                val item = c.tag as? GridItem ?: continue
                if (x >= c.left && x < c.right && y >= c.top && y < c.bottom)
                    return if (c is AppWidgetHostView) item else null
            }
            return null
        }

        fun widgetAt(x: Float, y: Float) = widgetItemAt(x, y) != null

        fun render() {
            removeAllViews()
            val visible = store.items.filter {
                it.page == index && it.x + it.sx <= cols && it.y + it.sy <= rows
            }
            for (item in visible) {
                val v = when (item.type) {
                    "widget" -> widgetView(item)
                    "links" -> linksView(item)
                    else -> appView(item)
                }
                if (v != null) addView(v)
            }
            hint.visibility = if (childCount == 0) View.VISIBLE else View.GONE
            addView(hint)
            requestLayout()
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val w = MeasureSpec.getSize(widthSpec)
            val h = MeasureSpec.getSize(heightSpec)
            setMeasuredDimension(w, h)
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                val item = c.tag as? GridItem
                if (item == null) {
                    c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
                } else {
                    // Use the size being measured, not width/height, which are still 0 on a first pass
                    c.measure(
                        MeasureSpec.makeMeasureSpec((w.toFloat() / cols * item.sx).toInt(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec((h.toFloat() / rows * item.sy).toInt(), MeasureSpec.EXACTLY),
                    )
                }
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                val item = c.tag as? GridItem
                if (item == null) {
                    val x = (width - c.measuredWidth) / 2
                    val y = (height - c.measuredHeight) / 2
                    c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                } else {
                    val x = (cellW() * item.x).toInt()
                    val y = (cellH() * item.y).toInt()
                    c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                    if (c is AppWidgetHostView) {
                        val size = Pair((c.measuredWidth / density).toInt(), (c.measuredHeight / density).toInt())
                        if (widgetViews.sizes[item.widgetId] != size) {
                            widgetViews.sizes[item.widgetId] = size
                            c.updateAppWidgetSize(null, size.first, size.second, size.first, size.second)
                        }
                    }
                }
            }
        }

        private fun appView(item: GridItem): View {
            val model = item.toAppModel(context)
            val col = LinearLayout(context)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            col.tag = item
            val icon = ImageView(context)
            icon.setImageDrawable(AppIcons.load(context, model))
            col.addView(icon, LinearLayout.LayoutParams(dp(prefs.gridIconDp), dp(prefs.gridIconDp)))
            if (prefs.gridLabels) {
                val label = TextView(context)
                label.text = item.label
                label.setTextColor(textColor)
                label.textSize = 11f * prefs.fontScaleHome / 100f
                label.typeface = Fonts.typeface(prefs)
                label.maxLines = 1
                label.ellipsize = android.text.TextUtils.TruncateAt.END
                label.gravity = Gravity.CENTER
                label.setPadding(dp(2), dp(2), dp(2), 0)
                col.addView(label, LinearLayout.LayoutParams(-2, -2))
            }
            col.contentDescription = item.label
            col.setOnClickListener { viewModel.selectedApp(model, Constants.FLAG_LAUNCH_APP) }
            col.setOnLongClickListener { startDrag(item, col); true }
            return col
        }

        private fun linksView(item: GridItem): View {
            val col = LinearLayout(context)
            col.orientation = LinearLayout.VERTICAL
            col.tag = item
            col.setPadding(dp(item.pad + 1), dp(item.pad / 2), dp(item.pad + 1), dp(item.pad / 2))
            val grav = when (item.align) { 1 -> Gravity.CENTER_HORIZONTAL; 2 -> Gravity.END; else -> Gravity.START }
            fun text(label: String, dim: Boolean): TextView = TextView(context).apply {
                this.text = label
                setTextColor(textColor)
                textSize = item.textSp * prefs.fontScaleHome / 100f
                typeface = Fonts.typeface(prefs)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = grav or Gravity.CENTER_VERTICAL
                setPadding(0, dp(item.pad), 0, dp(item.pad))
                // A row is at least this tall; the text sits in the middle of it
                minHeight = (paint.getFontMetrics().let { it.descent - it.ascent } * item.lineHeight / 100f).toInt() + 2 * dp(item.pad)
                if (dim) alpha = 0.5f
                setOnLongClickListener { startDrag(item, col); true }
            }
            if (item.links.isEmpty()) {
                col.addView(text(context.getString(R.string.links_empty), true), LinearLayout.LayoutParams(-1, -2))
            }
            for (row in item.links) {
                val tv = text(row.label, false)
                tv.setOnClickListener { openLink(row) }
                col.addView(tv, LinearLayout.LayoutParams(-1, -2))
            }
            col.setOnLongClickListener { startDrag(item, col); true }
            return col
        }

        // A widget whose id was never bound to a provider (or whose app is gone): keep it visible so it can be removed
        private fun brokenWidgetView(item: GridItem): View = TextView(context).apply {
            text = context.getString(R.string.widget_unavailable)
            setTextColor(textColor)
            alpha = 0.5f
            gravity = Gravity.CENTER
            textSize = 13f
            tag = item
            setOnLongClickListener { startDrag(item, this); true }
        }.also { Fonts.applyImported(prefs, it) }

        private fun widgetView(item: GridItem): View? {
            val id = item.widgetId
            val info = awm.getAppWidgetInfo(id) ?: run {
                widgetViews.forget(id)
                return brokenWidgetView(item)
            }
            // The one made before, unless its app now gives the widget from somewhere else
            val hv = widgetViews.views[id]?.takeIf { it.appWidgetInfo?.provider == info.provider }
                ?: host.createView(context.applicationContext, id, info).also {
                    widgetViews.forget(id)
                    widgetViews.views[id] = it
                }
            (hv.parent as? ViewGroup)?.removeView(hv)
            hv.tag = item // a new object after every reload
            return hv
        }
    }

    // ---- dock ----

    private fun renderDock() {
        dockRow.removeAllViews()
        dockRow.visibility = if (prefs.dockEnabled) View.VISIBLE else View.GONE
        if (!prefs.dockEnabled) return
        for (item in store.dock.take(prefs.dockSlots)) {
            val model = item.toAppModel(context)
            val icon = ImageView(context)
            icon.setImageDrawable(AppIcons.load(context, model))
            icon.contentDescription = item.label
            icon.setOnClickListener { viewModel.selectedApp(model, Constants.FLAG_LAUNCH_APP) }
            icon.setOnLongClickListener { startDrag(item, icon, fromDock = true); true }
            dockRow.addView(icon, LinearLayout.LayoutParams(0, dp(prefs.gridIconDp), 1f))
        }
    }

    // ---- menus ----

    private fun showPageMenu(page: Int, x: Int, y: Int) {
        if (placing()) return
        val n = prefs.homePages
        fun s(res: Int) = context.getString(res)
        val pageItems = mutableListOf(MenuItem(s(R.string.grid_page_add)) { addPageAfter(page) })
        if (page > 0) pageItems += MenuItem(s(R.string.grid_page_left)) { swapPages(page, page - 1) }
        if (page < n - 1) pageItems += MenuItem(s(R.string.grid_page_right)) { swapPages(page, page + 1) }
        if (n > 1) pageItems += MenuItem(s(R.string.grid_page_delete), danger = true) { confirmDeletePage(page) }
        val sheet = Sheet(context)
        sheet.menu(
            listOf(MenuItem(s(R.string.grid_add_widget)) { showWidgetPicker(page, x, y) }),
            pageItems,
            listOf(
                MenuItem(s(R.string.wallpaper)) { openWallpaperPicker(context) },
                MenuItem(s(R.string.grid_settings)) { cb.openSettings() },
            ),
        )
        sheet.show()
    }

    // Held an icon: the app's own shortcuts, then what can be done with this icon
    private fun showIconMenu(item: GridItem, inDock: Boolean) {
        if (placing()) return
        val model = item.toAppModel(context)
        val isApp = item.type == "app"
        fun s(res: Int) = context.getString(res)

        val edit = mutableListOf(MenuItem(s(R.string.rename)) {
            AppMenus.rename(context, item.label) { name ->
                item.label = name.ifEmpty { AppMenus.originalName(context, item.pkg, model.user) }.ifEmpty { item.label }
                store.save()
                redraw()
            }
        })
        val widgets = if (isApp) AppMenus.widgetsOf(context, item.pkg, model.user) else emptyList()
        if (widgets.isNotEmpty()) edit += MenuItem(s(R.string.grid_widgets)) {
            WidgetPicker(context, prefs).show(item.label, widgets) {
                viewModel.placeWidget = it
                viewModel.placeApp = null
                refreshPlacement()
            }
        }
        edit += MenuItem(s(R.string.menu_app_info)) { openAppInfo(context, model.user, item.pkg) }

        // Taking an icon off the home is done by dragging it to the Remove pill
        val remove = mutableListOf<MenuItem>()
        if (isApp && model.user == android.os.Process.myUserHandle() && !context.isSystemApp(item.pkg, model.user))
            remove += MenuItem(s(R.string.delete), danger = true) { context.uninstall(item.pkg) }

        val sheet = Sheet(context)
        sheet.header(item.label, AppIcons.load(context, model))
        sheet.menu(if (isApp) AppMenus.shortcuts(context, item.pkg, model.user) else emptyList(), edit, remove)
        sheet.show()
    }

    private fun redraw() {
        renderDock()
        pages.values.forEach { it.render() }
    }

    // ---- apps uninstalled while the launcher runs ----

    // Changes from outside wait while something on the home holds on to items: a drag, a resize, the links editor
    private var linksEditing = false
    private var editsWaiting = false

    /** Takes uninstalled apps off the home: their icons, dock places, link rows and widgets. */
    fun takeHomeEdits(redraw: Boolean = true) {
        if (dragItem != null || rzItem != null || linksEditing) {
            editsWaiting = true
            return
        }
        editsWaiting = false
        val removed = viewModel.takeRemovedPackages()
        val moved = viewModel.takeMovedEntries()
        if ((removed.isEmpty() && moved.isEmpty()) || store.unreadable) {
            if (redraw) redraw() // apps were updated: their icons may have changed
            return
        }
        val own = android.os.Process.myUserHandle().toString()
        fun sameUser(user: String, itemUser: String) = itemUser == user || (itemUser.isEmpty() && user == own)
        var changed = false
        // Entries an app update renamed: keep their new name, so the next launch goes straight there
        for ((pkg, user, old, new) in moved) {
            for (i in store.items + store.dock) if (i.type == "app" && i.pkg == pkg && i.cls == old && sameUser(user, i.user)) {
                i.cls = new; changed = true
            }
            for (owner in store.items) for (row in owner.links) if (row.kind == "app" && row.pkg == pkg && row.cls == old && sameUser(user, row.user)) {
                row.cls = new; changed = true
            }
        }
        for ((pkg, user) in removed) {
            fun icon(i: GridItem) = (i.type == "app" || i.type == "shortcut") && i.pkg == pkg && sameUser(user, i.user)
            changed = store.items.removeAll { icon(it) } or changed
            changed = store.dock.removeAll { icon(it) } or changed
            for (owner in store.items) if (owner.type == "links")
                changed = owner.links.removeAll { (it.kind == "app" || it.kind == "shortcut") && it.pkg == pkg && sameUser(user, it.user) } or changed
            // A widget whose provider went with it: free its id too
            val deadWidgets = store.items.filter { it.type == "widget" && it.pkg == pkg && awm.getAppWidgetInfo(it.widgetId) == null }
            deadWidgets.forEach { deleteWidget(it.widgetId) }
            changed = store.items.removeAll(deadWidgets.toSet()) or changed
        }
        if (changed) store.save()
        if (redraw) redraw()
    }

    private fun catchUpEdits() {
        if (editsWaiting) takeHomeEdits()
    }

    // ---- pages: add, delete, reorder ----

    private fun pagesChanged(goTo: Int) {
        store.save()
        val target = goTo.coerceIn(0, prefs.homePages - 1)
        viewModel.homePage = target
        pages.clear()
        pager.adapter?.notifyDataSetChanged()
        pager.setCurrentItem(target, false)
        updateDots(target)
        pager.post { pages.values.forEach { it.render() } }
    }

    private fun addPageAfter(page: Int) {
        if (prefs.homePages >= 6) {
            Toast.makeText(context, R.string.grid_page_max, Toast.LENGTH_SHORT).show()
            return
        }
        store.items.filter { it.page > page }.forEach { it.page++ }
        prefs.homePages = prefs.homePages + 1
        pagesChanged(page + 1)
    }

    private fun swapPages(a: Int, b: Int) {
        commitRemoval()
        store.items.forEach {
            if (it.page == a) it.page = b else if (it.page == b) it.page = a
        }
        pagesChanged(b)
    }

    private fun confirmDeletePage(page: Int) {
        val sheet = Sheet(context)
        sheet.title(context.getString(R.string.grid_page_delete))
        sheet.note(context.getString(R.string.grid_page_delete_confirm))
        sheet.buttons(context.getString(R.string.grid_delete), {
            val gone = store.items.filter { it.page == page }
            gone.filter { it.type == "widget" }.forEach { deleteWidget(it.widgetId) }
            gone.forEach { unpinIfShortcut(it) }
            store.items.removeAll(gone.toSet())
            store.items.filter { it.page > page }.forEach { it.page-- }
            commitRemoval()
            prefs.homePages = prefs.homePages - 1
            pagesChanged(page)
        }, context.getString(R.string.grid_cancel))
        sheet.show()
    }

    private fun showDockMenu() {
        if (placing()) return
        val sheet = Sheet(context)
        sheet.menu(
            listOf(MenuItem(context.getString(R.string.grid_add_to_dock)) {
                if (store.dock.size >= prefs.dockSlots) {
                    Toast.makeText(context, R.string.grid_dock_full, Toast.LENGTH_SHORT).show()
                } else {
                    viewModel.pendingTarget = intArrayOf(-1, 0, 0)
                    cb.pickApp(Constants.FLAG_PICK_DOCK)
                }
            }),
            listOf(MenuItem(context.getString(R.string.grid_settings)) { cb.openSettings() }),
        )
        sheet.show()
    }

    private fun confirmRemove(item: GridItem, fromDock: Boolean = false) {
        if (placing()) return
        val sheet = Sheet(context)
        if (item.label.isNotEmpty()) sheet.title(item.label)
        sheet.menu(listOf(MenuItem(context.getString(R.string.grid_remove), danger = true) {
            if (item.type == "widget" || item.type == "links") removeWithUndo(item)
            else {
                unpinIfShortcut(item)
                if (fromDock) store.dock.remove(item) else store.items.remove(item)
                store.save()
            }
            redraw()
        }))
        sheet.show()
    }

    // ---- widgets ----

    private fun showWidgetPicker(page: Int, x: Int, y: Int) {
        WidgetPicker(context, prefs).show(context.getString(R.string.grid_add_widget)) {
            if (it == null) addLinksWidget(page, x, y) else startAddWidget(it, page, x, y)
        }
    }

    // ---- text links widget ----

    private fun addLinksWidget(page: Int, x: Int, y: Int) {
        val sx = minOf(3, prefs.gridCols).toFloat()
        val sy = minOf(2, prefs.gridRows).toFloat()
        val spot = store.findFree(page, sx, sy, x.toFloat(), y.toFloat())
        if (spot == null) {
            Toast.makeText(context, R.string.grid_no_room, Toast.LENGTH_SHORT).show()
            return
        }
        val item = GridItem(type = "links", page = page, x = spot[0], y = spot[1], sx = sx, sy = sy)
        store.items.add(item)
        store.save()
        pages[page]?.render()
        showLinksEditor(item)
    }

    private fun openLink(row: LinkRow) {
        try {
            when (row.kind) {
                "url" -> context.startActivity(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse(row.target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "phone" -> context.startActivity(
                    Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + row.target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                else -> viewModel.selectedApp(row.toAppModel(context), Constants.FLAG_LAUNCH_APP)
            }
        } catch (_: Exception) {
            Toast.makeText(context, R.string.links_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLinksMenu(item: GridItem) {
        val sheet = Sheet(context)
        sheet.title(context.getString(R.string.links_widget_name))
        sheet.menu(
            listOf(
                MenuItem(context.getString(R.string.links_edit)) { showLinksEditor(item) },
                MenuItem(context.getString(R.string.grid_resize)) { startResize(item) },
            ),
            if (!store.overlapsAny(item)) emptyList() else listOf(
                MenuItem(context.getString(R.string.bring_front)) { restack(item, true) },
                MenuItem(context.getString(R.string.send_back)) { restack(item, false) },
            ),
        )
        sheet.show()
    }

    private fun showLinksEditor(item: GridItem) {
        val box = LinearLayout(context)
        box.orientation = LinearLayout.VERTICAL
        val sheet = Sheet(context)
        sheet.title(context.getString(R.string.links_edit))
        sheet.scrolling(box, 0.62f)
        sheet.buttons(context.getString(R.string.grid_done), {})
        sheet.onDismiss = {
            linksEditing = false
            store.save()
            pages.values.forEach { it.render() }
            catchUpEdits()
        }
        fillLinksEditor(box, item, sheet)
        linksEditing = true
        sheet.show()
    }

    private fun fillLinksEditor(box: LinearLayout, item: GridItem, sheet: Sheet) {
        box.removeAllViews()
        val kit = sheet.kit
        fun refresh() = fillLinksEditor(box, item, sheet)
        fun iconButton(sym: String, desc: String, onClick: () -> Unit) = kit.tv(20f, kit.text).apply {
            text = sym
            contentDescription = desc
            gravity = Gravity.CENTER
            background = kit.ripple(0, kit.radii(22f, 22f))
            setOnClickListener { onClick() }
        }
        val rows = ArrayList<View>()
        item.links.forEachIndexed { i, row ->
            val line = LinearLayout(context)
            line.gravity = Gravity.CENTER_VERTICAL
            line.minimumHeight = kit.dp(56)
            line.setPadding(kit.dp(16), 0, kit.dp(4), 0)
            line.addView(kit.tv(16f, kit.text).apply {
                text = row.label
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                background = kit.ripple(0, kit.radii(16f, 16f))
                setOnClickListener { promptLink(item, row, row.kind) { refresh() } }
            }, LinearLayout.LayoutParams(0, kit.dp(56), 1f))
            line.addView(iconButton("↑", "Move up") { if (i > 0) { item.links.add(i - 1, item.links.removeAt(i)); refresh() } }, LinearLayout.LayoutParams(kit.dp(44), kit.dp(48)))
            line.addView(iconButton("↓", "Move down") { if (i < item.links.size - 1) { item.links.add(i + 1, item.links.removeAt(i)); refresh() } }, LinearLayout.LayoutParams(kit.dp(44), kit.dp(48)))
            line.addView(iconButton("✕", "Remove") { item.links.removeAt(i); refresh() }, LinearLayout.LayoutParams(kit.dp(44), kit.dp(48)))
            rows += line
        }
        if (item.links.isEmpty()) rows += kit.tv(15f, kit.muted).apply {
            text = context.getString(R.string.links_empty)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = kit.dp(56)
            setPadding(kit.dp(16), 0, kit.dp(16), 0)
        }
        kit.group(box, rows)

        box.addView(kit.sectionLabel(context.getString(R.string.sheet_add)))
        kit.group(box, listOf(
            kit.actionRow(context.getString(R.string.links_add_app)) {
                viewModel.pendingTarget = intArrayOf(-2, 0, 0)
                viewModel.pendingLinksAt = floatArrayOf(item.page.toFloat(), item.x, item.y)
                sheet.dismiss()
                cb.pickApp(Constants.FLAG_PICK_GRID)
            },
            kit.actionRow(context.getString(R.string.links_add_url)) { promptLink(item, null, "url") { refresh() } },
        ))

        box.addView(kit.sectionLabel(context.getString(R.string.sheet_look)))
        val sizes = intArrayOf(14, 18, 22, 28, 34)
        val heights = intArrayOf(100, 120, 140, 160, 200, 250)
        val pads = intArrayOf(0, 2, 5, 8, 12, 16, 24)
        val aligns = context.resources.getStringArray(R.array.links_alignments)
        kit.group(box, listOf(
            kit.stepperRow(context.getString(R.string.links_text_size_title), { item.textSp }, { v -> item.textSp = v }, 10, 48, 2),
            kit.stepperRow(context.getString(R.string.links_line_height_title), { item.lineHeight }, { v -> item.lineHeight = v }, 80, 300, 10),
            kit.stepperRow(context.getString(R.string.links_padding_title), { item.pad }, { v -> item.pad = v }, 0, 32, 1),
            kit.segmentedRow(context.getString(R.string.links_align_title), aligns.toList(), { item.align.coerceIn(0, 2) }, { v -> item.align = v }),
        ))
    }

    /** Ask for the text (and address or number) of a row, adding it to [item] or renaming [existing]. */
    /** Ask for the text (and address or number) of a row, adding it to [item] or renaming [existing]. */
    private fun promptLink(item: GridItem, existing: LinkRow?, kind: String, done: () -> Unit) {
        val sheet = Sheet(context)
        sheet.title(context.getString(if (existing == null) R.string.links_add_url else R.string.links_label))
        val label = sheet.field(R.string.links_label, existing?.label.orEmpty())
        var target: android.widget.EditText? = null
        if (kind == "url" || kind == "phone") {
            target = sheet.field(if (kind == "url") R.string.links_address else R.string.links_number, existing?.target.orEmpty())
            target.inputType = if (kind == "url") android.text.InputType.TYPE_TEXT_VARIATION_URI
            else android.text.InputType.TYPE_CLASS_PHONE
        }
        sheet.buttons(context.getString(R.string.links_save), {
            var addr = target?.text?.toString()?.trim().orEmpty()
            if (kind == "url" && addr.isNotEmpty() && !addr.contains(":")) addr = "https://$addr"
            var text = label.text.toString().trim()
            if (text.isEmpty()) text = if (kind == "app" || kind == "shortcut") existing?.label.orEmpty() else addr
            if (kind != "app" && kind != "shortcut" && addr.isEmpty()) return@buttons
            if (text.isEmpty()) return@buttons
            if (existing != null) {
                existing.label = text
                if (target != null) existing.target = addr
            } else {
                item.links.add(LinkRow(kind, text, target = addr))
            }
            done()
        }, context.getString(R.string.grid_cancel))
        sheet.show()
    }

    private fun startAddWidget(info: AppWidgetProviderInfo, page: Int, x: Int, y: Int) {
        val id = host.allocateAppWidgetId()
        viewModel.pendingWidgetId = id
        viewModel.pendingWidgetInfo = info
        viewModel.pendingWidgetCell = intArrayOf(page, x, y)
        if (awm.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            configureOrFinish(info)
        } else {
            cb.launchBind(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            })
        }
    }

    private fun configureOrFinish(info: AppWidgetProviderInfo) {
        val configure = info.configure
        if (configure == null) {
            finishWidget()
            return
        }
        try {
            // A work widget's setup screen lives in the work profile; only the widget host can open it there
            val id = viewModel.pendingWidgetId
            if (info.profile != android.os.Process.myUserHandle()) cb.configureInProfile(id)
            else cb.launchConfigure(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                component = configure
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            })
        } catch (e: Exception) {
            finishWidget() // some widgets can't be set up by a third-party home; keep their defaults
        }
    }

    private fun finishWidget() {
        val info = viewModel.pendingWidgetInfo ?: return
        val pendingId = viewModel.pendingWidgetId
        val pendingCell = viewModel.pendingWidgetCell
        viewModel.pendingWidgetId = -1
        viewModel.pendingWidgetInfo = null
        if (pendingId == -1) return
        val page = pages[pendingCell[0]]
        val cw = page?.cellW()?.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels / prefs.gridCols.toFloat())
        val ch = page?.cellH()?.takeIf { it > 0 } ?: (resources.displayMetrics.heightPixels * 0.7f / prefs.gridRows)
        val sx = ceil(info.minWidth / cw).coerceIn(1f, prefs.gridCols.toFloat())
        val sy = ceil(info.minHeight / ch).coerceIn(1f, prefs.gridRows.toFloat())
        val spot = store.findFree(pendingCell[0], sx, sy, pendingCell[1].toFloat(), pendingCell[2].toFloat())
        if (spot == null) {
            deleteWidget(pendingId)
            Toast.makeText(context, R.string.grid_no_room, Toast.LENGTH_SHORT).show()
            return
        }
        store.items.add(
            GridItem(
                type = "widget", page = pendingCell[0], x = spot[0], y = spot[1], sx = sx, sy = sy,
                pkg = info.provider.packageName, widgetId = pendingId,
            )
        )
        store.save()
        pages.values.forEach { it.render() }
    }
}
