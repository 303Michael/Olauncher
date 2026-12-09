package app.olauncher.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.UserHandle
import android.os.UserManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Prefs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The widget picker: one card per app that opens to show its widgets, each drawn as it will look.
 * A tap on a preview picks it.
 */
class WidgetPicker(private val ctx: Context, private val prefs: Prefs) {

    private class Entry(
        val label: String,
        val size: String,
        val sx: Int,
        val sy: Int,
        val info: AppWidgetProviderInfo?, // null is the launcher's own text links widget
    )

    private class Group(val name: String, val pkg: String, val user: UserHandle, val entries: List<Entry>) {
        val key = "$pkg|$user"
    }

    private sealed class Row {
        class Header(val group: Group, val open: Boolean, val first: Boolean, val last: Boolean) : Row()
        class Widget(val entry: Entry, val last: Boolean, val lastGroup: Boolean) : Row()
    }

    private val awm = AppWidgetManager.getInstance(ctx)
    private val launcherApps = ctx.getSystemService(LauncherApps::class.java)
    private val me = android.os.Process.myUserHandle()
    private val metrics = ctx.resources.displayMetrics
    private val cellW = metrics.widthPixels / prefs.gridCols.toFloat()
    private val cellH = metrics.heightPixels * 0.7f / prefs.gridRows

    private val previews = HashMap<String, View>()
    private val icons = HashMap<String, Drawable?>()
    private val open = HashSet<String>()
    private var query = ""
    private var tab = 0
    private var rows: List<Row> = emptyList()

    /**
     * [only] narrows the picker to one app's widgets (from a hold menu). Without it, every widget is
     * listed, with the text links widget first and a tab for each profile that has widgets.
     */
    fun show(title: String, only: List<AppWidgetProviderInfo>? = null, onPick: (AppWidgetProviderInfo?) -> Unit) {
        val tabs: List<List<Group>> = if (only != null) listOf(groups(only)) else profiles().mapNotNull { user ->
            val found = groups(
                awm.getInstalledProvidersForProfile(user)
                    .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            )
            when {
                user == me -> listOf(ownGroup()) + found
                found.isEmpty() -> null
                else -> found
            }
        }
        if (only != null) tabs[0].forEach { open.add(it.key) }

        val sheet = Sheet(ctx)
        val kit = sheet.kit
        val adapter = Adapter(sheet) { entry ->
            sheet.dismiss()
            onPick(entry.info)
        }
        fun rebuild() {
            val q = query.trim().lowercase()
            val shown = tabs[tab].mapNotNull { g ->
                if (q.isEmpty() || g.name.lowercase().contains(q)) g
                else g.entries.filter { it.label.lowercase().contains(q) }
                    .takeIf { it.isNotEmpty() }?.let { Group(g.name, g.pkg, g.user, it) }
            }
            val out = ArrayList<Row>()
            shown.forEachIndexed { i, g ->
                val isOpen = g.key in open
                val lastGroup = i == shown.lastIndex
                out += Row.Header(g, isOpen, i == 0, lastGroup)
                if (isOpen) g.entries.forEachIndexed { j, e -> out += Row.Widget(e, j == g.entries.lastIndex, lastGroup) }
            }
            rows = out
            adapter.notifyDataSetChanged()
        }
        adapter.toggle = { key -> if (!open.remove(key)) open.add(key); rebuild() }

        sheet.title(title)
        if (only == null) {
            val search = sheet.field(R.string.widgets_search)
            search.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable?) {
                    query = e?.toString().orEmpty()
                    // A search shows what it found; clearing it folds everything away again
                    open.clear()
                    if (query.isNotBlank()) tabs.forEach { t -> t.forEach { open.add(it.key) } }
                    rebuild()
                }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
        }
        if (tabs.size > 1) sheet.add(tabRow(kit, tabs.size) { rebuild() })

        val list = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            this.adapter = adapter
            itemAnimator = null
            setPadding(0, kit.dp(8), 0, 0)
        }
        rebuild()
        if (only == null) sheet.addWeighted(list, (metrics.heightPixels * 0.68f).toInt())
        else sheet.scrolling(list, 0.7f)
        sheet.show()
    }

    // ---- what there is ----

    // The private space is left out: its apps are meant to stay out of sight
    private fun profiles(): List<UserHandle> {
        val users = ctx.getSystemService(UserManager::class.java).userProfiles.filter { user ->
            Build.VERSION.SDK_INT < 35 || user == me ||
                launcherApps.getLauncherUserInfo(user)?.userType != UserManager.USER_TYPE_PROFILE_PRIVATE
        }
        return users.sortedBy { if (it == me) 0 else 1 }
    }

    private fun groups(providers: List<AppWidgetProviderInfo>): List<Group> {
        val pm = ctx.packageManager
        return providers.groupBy { it.provider.packageName to it.profile }
            .map { (id, list) ->
                val (pkg, user) = id
                val name = try {
                    val info = if (Build.VERSION.SDK_INT >= 26) launcherApps.getApplicationInfo(pkg, 0, user)
                    else pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(info).toString()
                } catch (_: Exception) {
                    pkg
                }
                val entries = list.map {
                    val sx = ceil(it.minWidth / cellW).toInt().coerceIn(1, prefs.gridCols)
                    val sy = ceil(it.minHeight / cellH).toInt().coerceIn(1, prefs.gridRows)
                    Entry(it.loadLabel(pm).toString(), "$sx × $sy", sx, sy, it)
                }.sortedBy { it.label.lowercase() }
                Group(name, pkg, user, entries)
            }
            .sortedBy { it.name.lowercase() }
    }

    private fun ownGroup() = Group(
        ctx.getString(R.string.app_name), ctx.packageName, me,
        listOf(Entry(ctx.getString(R.string.links_widget_name), "", 3, 2, null)),
    )

    // ---- drawing ----

    private fun tabRow(kit: SettingsKit, count: Int, changed: () -> Unit): View {
        val bar = LinearLayout(ctx).apply { setPadding(0, kit.dp(8), 0, 0) }
        val pills = List(count) { i ->
            kit.tv(14f, kit.text, true).apply {
                text = ctx.getString(if (i == 0) R.string.tab_personal else R.string.tab_work)
                gravity = Gravity.CENTER
            }
        }
        fun paint() = pills.forEachIndexed { i, p ->
            p.background = kit.ripple(if (i == tab) kit.accentC else kit.chipBg, kit.radii(20f, 20f))
            p.setTextColor(if (i == tab) kit.onAccentC else kit.text)
            p.isSelected = i == tab
        }
        pills.forEachIndexed { i, p ->
            p.setOnClickListener { tab = i; paint(); changed() }
            bar.addView(p, LinearLayout.LayoutParams(0, kit.dp(40), 1f).apply { if (i > 0) marginStart = kit.dp(4) })
        }
        paint()
        return bar
    }

    private inner class Adapter(private val sheet: Sheet, private val pick: (Entry) -> Unit) :
        RecyclerView.Adapter<Holder>() {
        var toggle: (String) -> Unit = {}
        private val kit = sheet.kit

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        })

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.box.removeAllViews()
            val params = holder.box.layoutParams as RecyclerView.LayoutParams
            params.topMargin = 0
            when (val row = rows[position]) {
                is Row.Header -> {
                    if (!row.first) params.topMargin = kit.dp(2)
                    holder.box.addView(header(row))
                }
                is Row.Widget -> holder.box.addView(widget(row))
            }
            holder.box.layoutParams = params
        }

        private fun header(row: Row.Header): View {
            val line = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = kit.dp(64)
                setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(10))
                val top = if (row.first) 20f else 4f
                val bottom = if (row.open) 0f else if (row.last) 20f else 4f
                background = kit.ripple(sheet.rowColor, kit.radii(top, bottom))
                setOnClickListener { toggle(row.group.key) }
            }
            line.addView(ImageView(ctx).apply { setImageDrawable(icon(row.group)) },
                LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)).apply { marginEnd = kit.dp(16) })
            val names = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            names.addView(kit.tv(16f, kit.text).apply { text = row.group.name; maxLines = 1 })
            val n = row.group.entries.size
            names.addView(kit.tv(13f, kit.muted).apply { text = ctx.resources.getQuantityString(R.plurals.widget_count, n, n) })
            line.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_chevron_down)
                imageTintList = ColorStateList.valueOf(kit.muted)
                rotation = if (row.open) 180f else 0f
            }, LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)))
            return line
        }

        private fun widget(row: Row.Widget): View {
            val entry = row.entry
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(20))
                val bottom = if (!row.last) 0f else if (row.lastGroup) 20f else 4f
                background = kit.ripple(sheet.rowColor, kit.radii(0f, bottom))
                setOnClickListener { pick(entry) }
            }
            val shown = previews.getOrPut(entry.info?.let { "${it.provider.flattenToString()}|${it.profile}" } ?: "links") { preview(entry) }
            (shown.parent as? ViewGroup)?.removeView(shown)
            box.addView(shown)
            fun line(text: String, size: Float, color: Int) = box.addView(
                kit.tv(size, color).apply { this.text = text; gravity = Gravity.CENTER; setPadding(0, kit.dp(2), 0, 0) },
                LinearLayout.LayoutParams(-1, -2)
            )
            box.addView(View(ctx), LinearLayout.LayoutParams(1, kit.dp(8)))
            line(entry.label, 15f, kit.text)
            if (entry.size.isNotEmpty()) line(entry.size, 13f, kit.muted)
            val about = when {
                entry.info == null -> ctx.getString(R.string.links_preview_note)
                Build.VERSION.SDK_INT >= 31 -> try { entry.info.loadDescription(ctx)?.toString() } catch (_: Exception) { null }
                else -> null
            }
            if (!about.isNullOrBlank()) line(about, 13f, kit.muted)
            return box
        }

        // The widget's own live layout when it offers one, else its picture, else the app's icon
        private fun preview(entry: Entry): View {
            val info = entry.info ?: return linksSample()
            if (Build.VERSION.SDK_INT >= 31 && info.previewLayout != 0) {
                try {
                    return livePreview(info, entry)
                } catch (_: Exception) {
                    // other apps' layouts can fail to inflate here
                }
            }
            val image = try { info.loadPreviewImage(ctx, 0) } catch (_: Exception) { null }
            return ImageView(ctx).apply {
                setImageDrawable(image ?: try { info.loadIcon(ctx, 0) } catch (_: Exception) { null })
                adjustViewBounds = true
                maxHeight = kit.dp(if (image != null) 160 else 56)
                maxWidth = metrics.widthPixels - kit.dp(88)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            }
        }

        // Laid out at the size it will have on the home screen, then scaled to fit the list
        private fun livePreview(info: AppWidgetProviderInfo, entry: Entry): View {
            val w = (entry.sx * cellW).roundToInt()
            val frame = object : FrameLayout(ctx) {
                // The preview is a picture: taps belong to the row
                override fun onInterceptTouchEvent(ev: MotionEvent) = true
            }
            val view = RemoteViews(info.provider.packageName, info.previewLayout).apply(ctx.applicationContext, frame)
            // A grid cell can be shorter than the layout needs, which would cut its text off; give it the room
            val cells = maxOf((entry.sy * cellH).roundToInt(), info.minHeight)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val h = view.measuredHeight.coerceIn(cells, cells * 2)
            val scale = minOf(1f, (metrics.widthPixels - kit.dp(88)) / w.toFloat(), kit.dp(160) / h.toFloat())
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = scale
            view.scaleY = scale
            frame.addView(view, FrameLayout.LayoutParams(w, h))
            frame.layoutParams = LinearLayout.LayoutParams((w * scale).roundToInt(), (h * scale).roundToInt())
            frame.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            return frame
        }

        private fun linksSample(): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-2, -2)
            ctx.getString(R.string.links_sample).split('\n').forEach { name ->
                addView(TextView(ctx).apply {
                    text = name
                    textSize = 18f * prefs.fontScaleHome / 100f
                    setTextColor(kit.text)
                    typeface = Fonts.typeface(prefs)
                    setPadding(0, kit.dp(5), 0, kit.dp(5))
                })
            }
        }
    }

    private fun icon(group: Group): Drawable? = icons.getOrPut(group.key) {
        try {
            if (group.pkg == ctx.packageName) ctx.packageManager.getApplicationIcon(group.pkg)
            else AppIcons.load(ctx, AppModel.App(group.name, null, group.pkg, null, false, group.user))
        } catch (_: Exception) {
            null
        }
    }

    private class Holder(val box: FrameLayout) : RecyclerView.ViewHolder(box)
}
