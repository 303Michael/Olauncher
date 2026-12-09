package app.olauncher.ui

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
import app.olauncher.helper.isPackageInstalled
import app.olauncher.helper.isSystemApp
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.uninstall
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * The grid home: swipeable pages of apps and widgets, an optional dock, and an edge A-Z
 * strip that opens the app list at a letter. Lives inside HomeFragment when Home style is Grid.
 */
class GridHome(
    context: Context,
    private val prefs: Prefs,
    private val viewModel: MainViewModel,
    private val host: AppWidgetHost,
    private val cb: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun pickApp(flag: Int)
        fun openAllApps()
        fun openAppsAtLetter(letter: String)
        fun openSettings()
        fun launchBind(intent: Intent)
        fun launchConfigure(intent: Intent)
        fun swipeLeft()
        fun swipeRight()
        fun swipeDown()
    }

    private val store = GridStore(prefs)
    private val awm = AppWidgetManager.getInstance(context)
    private val density = resources.displayMetrics.density
    private val textColor = context.getColorFromAttr(R.attr.primaryColor)
    private val pages = HashMap<Int, PageView>()
    private val pager = ViewPager2(context)
    private val dots = TextView(context)
    private val dockRow = LinearLayout(context)
    private val strip = WaveSideBar(context)
    private val content = LinearLayout(context)
    private var lastLetter: String? = null

    // Widget being added: its id and where it should go
    private var pendingId = -1
    private var pendingInfo: AppWidgetProviderInfo? = null
    private var pendingCell = intArrayOf(0, 0, 0)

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
        removeBar.setText(R.string.grid_remove)
        removeBar.gravity = Gravity.CENTER
        removeBar.setTextColor(0xFFFFFFFF.toInt())
        removeBar.setBackgroundColor(0xE6202020.toInt())
        removeBar.textSize = 16f
        removeBar.setPadding(0, max(dp(28), 0) + dp(24), 0, dp(16))
        removeBar.visibility = View.INVISIBLE // a hold that doesn't move opens the menu instead
        addView(removeBar, LayoutParams(-1, -2, Gravity.TOP))
        view.alpha = 0.25f
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        moveDrag()
    }

    private fun overRemove() = lastY <= removeBar.bottom

    // Removing a shortcut from the home also unpins it, so it does not reappear in the app list
    private fun unpinIfShortcut(item: GridItem) {
        if (item.type != "shortcut") return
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

    // Page, column, row the dragged item would drop into, or null when not valid
    private fun dragTarget(): IntArray? {
        val item = dragItem ?: return null
        val pv = pages[pager.currentItem] ?: return null
        val a = IntArray(2); val b = IntArray(2)
        pv.getLocationOnScreen(a); getLocationOnScreen(b)
        val fx = lastX + b[0] - a[0]
        val fy = lastY + b[1] - a[1]
        val cx = Math.round(fx / pv.cellW() - item.sx / 2f).coerceIn(0, prefs.gridCols - item.sx)
        val cy = Math.round(fy / pv.cellH() - item.sy / 2f).coerceIn(0, prefs.gridRows - item.sy)
        return intArrayOf(pager.currentItem, cx, cy)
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
            removeBar.alpha = 0.7f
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
            removeBar.alpha = if (overRemove()) 1f else 0.7f
        } else {
            removeBar.alpha = 0.7f
            val a = IntArray(2); val b = IntArray(2)
            pv.getLocationOnScreen(a); getLocationOnScreen(b)
            val lp = h.layoutParams
            lp.width = (pv.cellW() * item.sx).toInt(); lp.height = (pv.cellH() * item.sy).toInt()
            h.layoutParams = lp
            h.translationX = a[0] - b[0] + t[1] * pv.cellW()
            h.translationY = a[1] - b[1] + t[2] * pv.cellH()
            h.setBackgroundColor(if (store.isFree(t[0], t[1], t[2], item.sx, item.sy, item)) 0x55FFFFFF else 0x55FF4040)
            h.visibility = View.VISIBLE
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
            if (overRemove()) {
                if (item.type == "widget") host.deleteAppWidgetId(item.widgetId)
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
                if (t != null && store.isFree(t[0], t[1], t[2], item.sx, item.sy, item)) {
                    item.page = t[0]; item.x = t[1]; item.y = t[2]
                    if (dragFromDock) { store.dock.remove(item); store.items.add(item) }
                    store.save()
                }
            }
        }
        ghost?.let { removeView(it) }
        highlight?.let { removeView(it) }
        removeView(removeBar)
        ghost = null; highlight = null; dragView = null; dragItem = null
        renderDock()
        pages.values.forEach { it.render() }
        // Held and let go without moving: a widget goes into resize mode, everything else opens its menu
        if (justHeld) when (item.type) {
            "widget" -> startResize(item)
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
        val bar = LinearLayout(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(0xE6202020.toInt())
        bar.setPadding(dp(16), max(dp(28), 0) + dp(16), dp(8), dp(10))
        val t = TextView(context).apply { setText(R.string.grid_resize_hint); setTextColor(0xFFFFFFFF.toInt()); textSize = 14f }
        bar.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        for ((label, action) in listOf<Pair<Int, () -> Unit>>(
            R.string.grid_remove to { rzRemove() },
            R.string.grid_done to { endResize() },
        )) {
            val tv = TextView(context)
            tv.setText(label); tv.setTextColor(0xFFFFFFFF.toInt()); tv.textSize = 14f
            tv.setPadding(dp(14), dp(8), dp(14), dp(8))
            tv.setOnClickListener { action() }
            bar.addView(tv)
        }
        addView(bar, LayoutParams(-1, -2, Gravity.TOP))
        rzBar = bar
        rzLayout()
    }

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
        val cx = Math.round((lastX + b[0] - a[0]) / pv.cellW())
        val cy = Math.round((lastY + b[1] - a[1]) / pv.cellH())
        var l = item.x; var t = item.y
        var r = item.x + item.sx; var bt = item.y + item.sy
        when (rzActive) {
            0 -> l = cx.coerceIn(0, r - 1)
            1 -> t = cy.coerceIn(0, bt - 1)
            2 -> r = cx.coerceIn(l + 1, prefs.gridCols)
            3 -> bt = cy.coerceIn(t + 1, prefs.gridRows)
        }
        if (store.isFree(item.page, l, t, r - l, bt - t, item)) {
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
    }

    private fun rzRemove() {
        val item = rzItem ?: return
        if (item.type == "widget") host.deleteAppWidgetId(item.widgetId)
        store.items.remove(item)
        endResize()
    }

    // ---- placing something chosen in the app list ----

    private val tapSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val banner = LinearLayout(context)
    private val bannerText = TextView(context)
    private val bannerDock = TextView(context)
    private var placeDownX = 0f
    private var placeDownY = 0f
    private var placeDown = false

    private fun placing() = viewModel.placeApp != null || viewModel.placeWidget != null

    private fun buildBanner() {
        banner.orientation = LinearLayout.HORIZONTAL
        banner.gravity = Gravity.CENTER_VERTICAL
        banner.setBackgroundColor(0xE6202020.toInt())
        banner.setPadding(dp(16), dp(10), dp(8), dp(10))
        bannerText.setTextColor(0xFFFFFFFF.toInt())
        bannerText.textSize = 14f
        banner.addView(bannerText, LinearLayout.LayoutParams(0, -2, 1f))
        for ((tv, label) in listOf(bannerDock to R.string.grid_to_dock, TextView(context) to R.string.grid_cancel)) {
            tv.setText(label)
            tv.setTextColor(0xFFFFFFFF.toInt())
            tv.textSize = 14f
            tv.setPadding(dp(14), dp(8), dp(14), dp(8))
            banner.addView(tv)
        }
        bannerDock.setOnClickListener { placeInDock() }
        (banner.getChildAt(2) as TextView).setOnClickListener { clearPlacement() }
        banner.visibility = View.GONE
        addView(banner, LayoutParams(-1, -2, Gravity.TOP))
    }

    private fun refreshPlacement() {
        val app = viewModel.placeApp
        val widget = viewModel.placeWidget
        if (app == null && widget == null) { banner.visibility = View.GONE; return }
        val name = app?.appLabel ?: widget!!.loadLabel(context.packageManager).toString()
        bannerText.text = context.getString(R.string.grid_place_app, name)
        bannerDock.visibility = if (app != null && prefs.dockEnabled) View.VISIBLE else View.GONE
        banner.visibility = View.VISIBLE
        banner.bringToFront()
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
            val spot = store.findFree(page, 1, 1, cx, cy)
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

        strip.topPercent = prefs.scrubberTop
        strip.bottomPercent = prefs.scrubberBottom
        strip.onRangeChanged = { t, b -> prefs.scrubberTop = t; prefs.scrubberBottom = b }
        strip.onLetterSelected = { lastLetter = it }
        if (prefs.edgeStripInstant) strip.onScrubStart = { letter ->
            viewModel.scrubActive = true
            viewModel.openOriginX = lastX; viewModel.openOriginY = lastY
            cb.openAppsAtLetter(letter)
        }
        strip.onReleased = { lastLetter?.let { viewModel.openOriginX = lastX; viewModel.openOriginY = lastY; cb.openAppsAtLetter(it) } }
        strip.visibility = View.GONE
        addView(strip, LayoutParams(dp(220), -1, Gravity.END))

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            content.setPadding(0, max(bars.top, dp(28)) + dp(12), 0, max(bars.bottom, dp(12)))
            banner.setPadding(dp(16), max(bars.top, dp(28)) + dp(8), dp(8), dp(10))
            insets
        }
        content.setPadding(0, dp(40), 0, dp(16))

        buildBanner()
        refreshPlacement()
        updateDots(0)
        renderDock()
    }

    // ---- public hooks used by HomeFragment ----

    fun setLetters(apps: List<AppModel>?) {
        val letters = LinkedHashSet<String>()
        for (app in apps.orEmpty()) {
            if (app is AppModel.PrivateSpaceHeader) break
            if (app.appLabel.isEmpty()) continue
            val c = app.appLabel.first()
            letters.add(if (c.isLetter()) c.uppercaseChar().toString() else "#")
        }
        strip.letters = letters.toList()
        strip.visibility = if (prefs.edgeStripOnHome && letters.isNotEmpty()) View.VISIBLE else View.GONE
    }

    fun onResume() {
        if (dragItem == null && rzItem == null) store.reload()
        dropUninstalled()
        consumePendingPick()
        refreshPlacement()
        renderDock()
        pages.values.forEach { it.render() }
    }

    fun showFirstPage() {
        if (pager.currentItem != 0) pager.setCurrentItem(0, true)
    }

    fun onBindResult(ok: Boolean) {
        val info = pendingInfo
        if (ok && info != null) configureOrFinish(info) else if (pendingId != -1) host.deleteAppWidgetId(pendingId)
    }

    fun onConfigureResult(ok: Boolean) {
        if (ok) finishWidget() else if (pendingId != -1) host.deleteAppWidgetId(pendingId)
    }

    private fun consumePendingPick() {
        val app = viewModel.pendingPick ?: return
        viewModel.pendingPick = null
        val target = viewModel.pendingTarget ?: return
        viewModel.pendingTarget = null
        if (target[0] == -2) {
            val owner = store.items.getOrNull(target[1]) ?: return
            owner.links.add(LinkRow.fromApp(app))
            store.save()
            post { showLinksEditor(owner) }
            return
        }
        store.dock.add(GridItem.fromApp(app))
        store.save()
    }

    // ---- gestures: swipe up/down, and left/right when there is a single page ----

    private var downX = 0f
    private var downY = 0f
    private var ignoreGesture = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastX = ev.x; lastY = ev.y
        if (rzItem != null) {
            val inBar = rzBar?.let { ev.y <= it.bottom } == true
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
            val inPager = ev.y >= pager.top && ev.y <= pager.bottom &&
                !(strip.visibility == View.VISIBLE && strip.hitsStrip(ev.x - strip.left, ev.y - strip.top))
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    placeDownX = ev.rawX; placeDownY = ev.rawY
                    placeDown = inPager && !(banner.visibility == View.VISIBLE && ev.y <= banner.bottom)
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
                ignoreGesture = strip.isEditing ||
                    (strip.visibility == View.VISIBLE && strip.hitsStrip(ev.x - strip.left, ev.y - strip.top)) ||
                    pages[pager.currentItem]?.widgetAt(ev.x, ev.y - pager.top) == true
            }

            MotionEvent.ACTION_UP -> if (!ignoreGesture) {
                val dx = ev.x - downX
                val dy = ev.y - downY
                val far = dp(80)
                if (abs(dy) > far && abs(dy) > abs(dx) * 1.5f) {
                    if (dy < 0) { if (prefs.swipeUpOpensList) { viewModel.openOriginX = ev.x; viewModel.openOriginY = ev.y; cb.openAllApps() } } else cb.swipeDown()
                } else if (prefs.homePages == 1 && abs(dx) > far && abs(dx) > abs(dy) * 1.5f) {
                    if (dx < 0) cb.swipeLeft() else cb.swipeRight()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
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
        private val lastWidgetSize = HashMap<Int, Pair<Int, Int>>()
        private val hint = TextView(context).apply {
            setText(R.string.grid_empty_hint)
            setTextColor(textColor)
            alpha = 0.5f
            gravity = Gravity.CENTER
            textSize = 14f
        }

        private val cols get() = prefs.gridCols
        private val rows get() = prefs.gridRows
        fun cellW() = width.toFloat() / cols
        fun cellH() = height.toFloat() / rows

        init {
            setOnLongClickListener {
                val cx = (touchX / cellW()).toInt().coerceIn(0, cols - 1)
                val cy = (touchY / cellH()).toInt().coerceIn(0, rows - 1)
                showPageMenu(index, cx, cy)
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

                MotionEvent.ACTION_MOVE ->
                    if (abs(ev.x - touchX) > slop || abs(ev.y - touchY) > slop) cancelWidgetLongPress()

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancelWidgetLongPress()
            }
            return widgetLongPressFired
        }

        private fun widgetItemAt(x: Float, y: Float): GridItem? {
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c is AppWidgetHostView && x >= c.left && x <= c.right && y >= c.top && y <= c.bottom)
                    return c.tag as? GridItem
            }
            return null
        }

        fun widgetAt(x: Float, y: Float): Boolean {
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c is AppWidgetHostView && x >= c.left && x <= c.right && y >= c.top && y <= c.bottom) return true
            }
            return false
        }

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
                        if (lastWidgetSize[item.widgetId] != size) {
                            lastWidgetSize[item.widgetId] = size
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
        }

        private fun widgetView(item: GridItem): View? {
            val info = awm.getAppWidgetInfo(item.widgetId) ?: return brokenWidgetView(item)
            val hv = host.createView(context.applicationContext, item.widgetId, info)
            hv.setAppWidget(item.widgetId, info)
            hv.tag = item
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
            listOf(MenuItem(s(R.string.grid_settings)) { cb.openSettings() }),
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
            AppMenus.pickWidget(context, item.label, widgets) {
                viewModel.placeWidget = it
                viewModel.placeApp = null
                refreshPlacement()
            }
        }
        edit += MenuItem(s(R.string.menu_app_info)) { openAppInfo(context, model.user, item.pkg) }

        val remove = mutableListOf(MenuItem(s(R.string.menu_remove_home)) {
            unpinIfShortcut(item)
            if (inDock) store.dock.remove(item) else store.items.remove(item)
            store.save()
            redraw()
        })
        if (isApp && model.user == android.os.Process.myUserHandle() && !context.isSystemApp(item.pkg, model.user))
            remove += MenuItem(s(R.string.delete), danger = true) {
                pendingUninstall = item.pkg
                context.uninstall(item.pkg)
            }

        val sheet = Sheet(context)
        sheet.header(item.label, AppIcons.load(context, model))
        sheet.menu(if (isApp) AppMenus.shortcuts(context, item.pkg, model.user) else emptyList(), edit, remove)
        sheet.show()
    }

    private fun redraw() {
        renderDock()
        pages.values.forEach { it.render() }
    }

    // Once an uninstall asked for from the home has gone through, its icons go too
    private var pendingUninstall: String? = null

    private fun dropUninstalled() {
        val pkg = pendingUninstall ?: return
        if (context.isPackageInstalled(pkg)) return // cancelled, or still going
        pendingUninstall = null
        val own = android.os.Process.myUserHandle().toString()
        fun gone(i: GridItem) = i.pkg == pkg && i.type != "widget" && (i.user == own || i.user.isEmpty())
        store.items.removeAll { gone(it) }
        store.dock.removeAll { gone(it) }
        store.save()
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
            gone.filter { it.type == "widget" }.forEach { host.deleteAppWidgetId(it.widgetId) }
            gone.forEach { unpinIfShortcut(it) }
            store.items.removeAll(gone.toSet())
            store.items.filter { it.page > page }.forEach { it.page-- }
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
            if (item.type == "widget") host.deleteAppWidgetId(item.widgetId)
            unpinIfShortcut(item)
            if (fromDock) store.dock.remove(item) else store.items.remove(item)
            store.save()
            redraw()
        }))
        sheet.show()
    }

    // ---- widgets ----

    private class WidgetEntry(val app: String, val label: String, val size: String, val info: AppWidgetProviderInfo?)

    // Widgets grouped by the app they belong to, with a search box that filters by app or widget name
    private fun showWidgetPicker(page: Int, x: Int, y: Int) {
        val pm = context.packageManager
        val cw = resources.displayMetrics.widthPixels / prefs.gridCols.toFloat()
        val ch = resources.displayMetrics.heightPixels * 0.7f / prefs.gridRows
        val own = context.getString(R.string.app_name)
        val all = ArrayList<WidgetEntry>()
        all.add(WidgetEntry(own, context.getString(R.string.links_widget_name), "", null))
        awm.installedProviders
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .forEach {
                val app = try { pm.getApplicationLabel(pm.getApplicationInfo(it.provider.packageName, 0)).toString() } catch (_: Exception) { it.provider.packageName }
                val w = ceil(it.minWidth / cw).toInt().coerceIn(1, prefs.gridCols)
                val h = ceil(it.minHeight / ch).toInt().coerceIn(1, prefs.gridRows)
                all.add(WidgetEntry(app, it.loadLabel(pm).toString(), "${w}x$h", it))
            }
        // Our own widgets first, then apps alphabetically; widgets alphabetically within an app
        val groups = ArrayList<Pair<String, List<WidgetEntry>>>()
        var shown: List<Pair<String, List<WidgetEntry>>> = emptyList()
        fun regroup(query: String) {
            val q = query.trim().lowercase()
            groups.clear()
            all.filter { q.isEmpty() || it.app.lowercase().contains(q) || it.label.lowercase().contains(q) }
                .groupBy { it.app }
                .toSortedMap(compareBy<String> { if (it == own) 0 else 1 }.thenBy { it.lowercase() })
                .forEach { (app, list) -> groups.add(app to list.sortedBy { it.label.lowercase() }) }
            shown = groups.toList()
        }
        regroup("")

        val list = android.widget.ExpandableListView(context)
        list.setGroupIndicator(null)
        list.divider = null
        val adapter = object : android.widget.BaseExpandableListAdapter() {
            private fun tv(size: Float, left: Int) = TextView(context).apply {
                setTextColor(textColor); textSize = size; setPadding(dp(left), dp(14), dp(12), dp(14))
            }
            override fun getGroupCount() = shown.size
            override fun getChildrenCount(g: Int) = shown[g].second.size
            override fun getGroup(g: Int) = shown[g]
            override fun getChild(g: Int, c: Int) = shown[g].second[c]
            override fun getGroupId(g: Int) = g.toLong()
            override fun getChildId(g: Int, c: Int) = c.toLong()
            override fun hasStableIds() = false
            override fun isChildSelectable(g: Int, c: Int) = true
            override fun getGroupView(g: Int, open: Boolean, v: View?, parent: ViewGroup?): View =
                tv(16f, 12).apply { text = (if (open) "▾  " else "▸  ") + shown[g].first + "  (${shown[g].second.size})" }
            override fun getChildView(g: Int, c: Int, last: Boolean, v: View?, parent: ViewGroup?): View {
                val e = shown[g].second[c]
                return tv(14f, 36).apply { text = if (e.size.isEmpty()) e.label else "${e.label}  ·  ${e.size}"; alpha = 0.85f }
            }
        }
        list.setAdapter(adapter)

        val sheet = Sheet(context)
        sheet.title(context.getString(R.string.grid_add_widget))
        val search = sheet.field(R.string.widgets_search)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) {
                val q = e?.toString().orEmpty()
                regroup(q)
                adapter.notifyDataSetChanged()
                for (i in 0 until adapter.groupCount) if (q.isBlank()) list.collapseGroup(i) else list.expandGroup(i)
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        // A bounded list: an unbounded dialog taller than the screen mis-reports which row was tapped
        sheet.addWeighted(list, (resources.displayMetrics.heightPixels * 0.55f).toInt())
        list.setOnChildClickListener { _, _, g, c, _ ->
            // Preview on top of the picker: Back leaves the picker as it was, with its search and open groups
            showWidgetPreview(shown[g].second[c]) {
                sheet.dismiss()
                if (it.info == null) addLinksWidget(page, x, y) else startAddWidget(it.info, page, x, y)
            }
            true
        }
        sheet.show()
    }

    private fun showWidgetPreview(e: WidgetEntry, onAdd: (WidgetEntry) -> Unit) {
        val sheet = Sheet(context)
        sheet.title(e.label)
        val image = try { e.info?.loadPreviewImage(context, 0) } catch (_: Exception) { null }
        if (image != null) {
            val iv = ImageView(context)
            iv.setImageDrawable(image)
            iv.adjustViewBounds = true
            iv.maxHeight = (resources.displayMetrics.heightPixels * 0.4f).toInt()
            sheet.add(iv)
        }
        sheet.note(
            when {
                e.info == null -> context.getString(R.string.links_preview_note)
                image == null -> context.getString(R.string.widget_no_preview, e.app, e.size)
                else -> "${e.app}  ·  ${e.size}"
            }
        )
        sheet.buttons(context.getString(R.string.widget_place), { onAdd(e) }, context.getString(R.string.widget_back))
        sheet.show()
    }

    // ---- text links widget ----

    private fun addLinksWidget(page: Int, x: Int, y: Int) {
        val sx = minOf(3, prefs.gridCols)
        val sy = minOf(2, prefs.gridRows)
        val spot = store.findFree(page, sx, sy, x, y)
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
            listOf(MenuItem(context.getString(R.string.grid_remove), danger = true) {
                store.items.remove(item)
                store.save()
                redraw()
            }),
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
            store.save()
            pages.values.forEach { it.render() }
        }
        fillLinksEditor(box, item, sheet)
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
                viewModel.pendingTarget = intArrayOf(-2, store.items.indexOf(item), 0)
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
        pendingId = id; pendingInfo = info; pendingCell = intArrayOf(page, x, y)
        if (awm.bindAppWidgetIdIfAllowed(id, info.provider)) {
            configureOrFinish(info)
        } else {
            cb.launchBind(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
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
            cb.launchConfigure(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                component = configure
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId)
            })
        } catch (e: Exception) {
            finishWidget() // some widgets can't be set up by a third-party home; keep their defaults
        }
    }

    private fun finishWidget() {
        val info = pendingInfo ?: return
        val page = pages[pendingCell[0]]
        val cw = page?.cellW()?.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels / prefs.gridCols.toFloat())
        val ch = page?.cellH()?.takeIf { it > 0 } ?: (resources.displayMetrics.heightPixels * 0.7f / prefs.gridRows)
        val sx = ceil(info.minWidth / cw).toInt().coerceIn(1, prefs.gridCols)
        val sy = ceil(info.minHeight / ch).toInt().coerceIn(1, prefs.gridRows)
        val spot = store.findFree(pendingCell[0], sx, sy, pendingCell[1], pendingCell[2])
        if (spot == null) {
            host.deleteAppWidgetId(pendingId)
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
        pendingId = -1
        pendingInfo = null
    }
}
