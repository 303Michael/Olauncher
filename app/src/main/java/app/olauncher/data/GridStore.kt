package app.olauncher.data

import android.content.Context
import app.olauncher.helper.getUserHandleFromString
import org.json.JSONArray
import org.json.JSONObject

/** One row of a text-links widget: an app, a pinned shortcut, a web link or a phone number. */
data class LinkRow(
    val kind: String, // "app", "shortcut", "url" or "phone"
    var label: String,
    val pkg: String = "",
    val cls: String = "",
    val user: String = "",
    val shortcutId: String = "",
    var target: String = "", // the address or number for "url" and "phone"
) {
    fun toJson() = JSONObject().apply {
        put("k", kind); put("label", label); put("pkg", pkg); put("cls", cls)
        put("user", user); put("sid", shortcutId); put("tg", target)
    }

    fun toAppModel(context: Context): AppModel = GridItem(
        type = kind, pkg = pkg, cls = cls, user = user, label = label, shortcutId = shortcutId,
    ).toAppModel(context)

    companion object {
        fun fromJson(o: JSONObject) = LinkRow(
            kind = o.optString("k"), label = o.optString("label"), pkg = o.optString("pkg"),
            cls = o.optString("cls"), user = o.optString("user"), shortcutId = o.optString("sid"),
            target = o.optString("tg"),
        )

        fun fromApp(app: AppModel) = GridItem.fromApp(app).let {
            LinkRow(it.type, it.label, it.pkg, it.cls, it.user, it.shortcutId)
        }
    }
}

/** One thing on the grid home: an app, a pinned shortcut, a widget, or a text-links widget. */
data class GridItem(
    val type: String, // "app", "shortcut", "widget" or "links"
    var page: Int = 0,
    var x: Int = 0,
    var y: Int = 0,
    var sx: Int = 1,
    var sy: Int = 1,
    val pkg: String = "",
    val cls: String = "",
    val user: String = "",
    var label: String = "",
    val shortcutId: String = "",
    val widgetId: Int = -1,
    val links: MutableList<LinkRow> = mutableListOf(), // "links" type only
    var align: Int = 0, // "links" type: 0 left, 1 center, 2 right
    var textSp: Int = 18, // "links" type
    var lineHeight: Int = 100, // "links" type: row height as a percent of the text's natural height
    var pad: Int = 5, // "links" type: dp of padding around each row
) {
    fun toJson() = JSONObject().apply {
        put("t", type); put("p", page); put("x", x); put("y", y); put("sx", sx); put("sy", sy)
        put("pkg", pkg); put("cls", cls); put("user", user); put("label", label)
        put("sid", shortcutId); put("wid", widgetId)
        if (type == "links") {
            put("links", JSONArray(links.map { it.toJson() })); put("al", align); put("tsp", textSp); put("pad", pad); put("lh", lineHeight)
        }
    }

    fun toAppModel(context: Context): AppModel =
        if (type == "shortcut")
            AppModel.PinnedShortcut(label, null, pkg, shortcutId, false, getUserHandleFromString(context, user))
        else
            AppModel.App(label, null, pkg, cls.ifEmpty { null }, false, getUserHandleFromString(context, user))

    companion object {
        fun fromJson(o: JSONObject) = GridItem(
            type = o.optString("t"), page = o.optInt("p"), x = o.optInt("x"), y = o.optInt("y"),
            sx = o.optInt("sx", 1), sy = o.optInt("sy", 1), pkg = o.optString("pkg"),
            cls = o.optString("cls"), user = o.optString("user"), label = o.optString("label"),
            shortcutId = o.optString("sid"), widgetId = o.optInt("wid", -1),
            links = o.optJSONArray("links")?.let { a ->
                MutableList(a.length()) { LinkRow.fromJson(a.getJSONObject(it)) }
            } ?: mutableListOf(),
            align = o.optInt("al", 0), textSp = o.optInt("tsp", 18), pad = o.optInt("pad", 5), lineHeight = o.optInt("lh", 100),
        )

        fun fromApp(app: AppModel, page: Int = 0, x: Int = 0, y: Int = 0) = GridItem(
            type = if (app is AppModel.PinnedShortcut) "shortcut" else "app",
            page = page, x = x, y = y, pkg = app.appPackage,
            cls = (app as? AppModel.App)?.activityClassName.orEmpty(),
            user = app.user.toString(), label = app.appLabel,
            shortcutId = (app as? AppModel.PinnedShortcut)?.shortcutId.orEmpty(),
        )
    }
}

/**
 * Everything placed on the grid home, stored as JSON in the main prefs file so backup and
 * restore include it. Items on pages or cells outside the current settings are kept, only hidden.
 */
class GridStore(private val prefs: Prefs) {
    val items = mutableListOf<GridItem>()
    val dock = mutableListOf<GridItem>()

    /** The saved layout could not be read, so an empty [items] says nothing about what is on the home. */
    var unreadable = false
        private set

    init {
        load()
    }

    /** Re-read from prefs, e.g. after another activity (a pin request) added something. */
    fun reload() {
        items.clear(); dock.clear()
        load()
    }

    private fun load() {
        unreadable = false
        val raw = prefs.gridLayout
        if (raw.isBlank()) {
            // First run: start the dock from the classic home apps
            for (i in 1..4) {
                val pkg = prefs.getAppPackage(i)
                if (pkg.isEmpty()) continue
                dock.add(
                    GridItem(
                        type = if (prefs.getIsShortcut(i)) "shortcut" else "app",
                        pkg = pkg, cls = prefs.getAppActivityClassName(i), user = prefs.getAppUser(i),
                        label = prefs.getAppName(i), shortcutId = prefs.getShortcutId(i),
                    )
                )
            }
            save()
            return
        }
        try {
            val root = JSONObject(raw)
            val a = root.optJSONArray("items") ?: JSONArray()
            for (i in 0 until a.length()) items.add(GridItem.fromJson(a.getJSONObject(i)))
            val d = root.optJSONArray("dock") ?: JSONArray()
            for (i in 0 until d.length()) dock.add(GridItem.fromJson(d.getJSONObject(i)))
        } catch (_: Exception) {
            items.clear(); dock.clear()
            unreadable = true
        }
    }

    fun save() {
        val root = JSONObject()
        root.put("items", JSONArray(items.map { it.toJson() }))
        root.put("dock", JSONArray(dock.map { it.toJson() }))
        prefs.gridLayout = root.toString()
    }

    /** First free spot of size sx by sy on a page, trying (startX, startY) first. */
    /** True if the sx x sy block at x,y on that page overlaps nothing except [ignore]. */
    fun isFree(page: Int, x: Int, y: Int, sx: Int, sy: Int, ignore: GridItem?): Boolean {
        if (x < 0 || y < 0 || x + sx > prefs.gridCols || y + sy > prefs.gridRows) return false
        return items.none {
            it !== ignore && it.page == page &&
                x < it.x + it.sx && it.x < x + sx && y < it.y + it.sy && it.y < y + sy
        }
    }

    fun findFree(page: Int, sx: Int, sy: Int, startX: Int, startY: Int): IntArray? {
        val cols = prefs.gridCols
        val rows = prefs.gridRows
        if (sx > cols || sy > rows) return null
        val taken = Array(rows) { BooleanArray(cols) }
        for (it in items) {
            if (it.page != page) continue
            for (yy in it.y until minOf(rows, it.y + it.sy))
                for (xx in it.x until minOf(cols, it.x + it.sx)) taken[yy][xx] = true
        }
        fun fits(x: Int, y: Int): Boolean {
            if (x + sx > cols || y + sy > rows) return false
            for (yy in y until y + sy) for (xx in x until x + sx) if (taken[yy][xx]) return false
            return true
        }
        if (fits(startX, startY)) return intArrayOf(startX, startY)
        for (y in 0 until rows) for (x in 0 until cols) if (fits(x, y)) return intArrayOf(x, y)
        return null
    }
}
