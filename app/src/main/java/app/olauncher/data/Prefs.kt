package app.olauncher.data

import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit

class Prefs(context: Context) {
    private val PREFS_FILENAME = "app.olauncher"

    /** Where imported fonts are kept. */
    val fontsDir by lazy { java.io.File(context.filesDir, "fonts") }

    private val FIRST_OPEN = "FIRST_OPEN"
    private val FIRST_HIDE = "FIRST_HIDE"
    private val SCRUBBER_TOP = "SCRUBBER_TOP"
    private val TAP_MIN_WIDTH = "TAP_MIN_WIDTH"
    private val TAP_PREVIEW = "TAP_PREVIEW"
    private val DRAWER_DISPLAY = "DRAWER_DISPLAY"
    private val ICON_PACK = "ICON_PACK"
    private val GRID_COLS = "GRID_COLS"
    private val GRID_ROWS = "GRID_ROWS"
    private val GRID_ICON_DP = "GRID_ICON_DP"
    private val FONT_FAMILY = "FONT_FAMILY"
    private val APP_SEARCH = "APP_SEARCH"
    private val FONT_SCALE_HOME = "FONT_SCALE_HOME"
    private val FONT_SCALE_LIST = "FONT_SCALE_LIST"
    private val FONT_SCALE_NAV = "FONT_SCALE_NAV"
    private val GRID_LABELS = "GRID_LABELS"
    private val DOCK_ENABLED = "DOCK_ENABLED"
    private val DOCK_SLOTS = "DOCK_SLOTS"
    private val HOME_PAGES = "HOME_PAGES"
    private val LIST_ANIM = "LIST_ANIM"
    private val SCRUB_MODE = "SCRUB_MODE"
    private val GRID_LAYOUT = "GRID_LAYOUT"
    private val SCRUBBER_BOTTOM = "SCRUBBER_BOTTOM"
    private val AUTO_SHOW_KEYBOARD = "AUTO_SHOW_KEYBOARD"
    private val KEYBOARD_MESSAGE = "KEYBOARD_MESSAGE"
    private val APP_LABEL_ALIGNMENT = "APP_LABEL_ALIGNMENT"
    private val STATUS_BAR = "STATUS_BAR"
    private val SWIPE_LEFT_ENABLED = "SWIPE_LEFT_ENABLED"
    private val SWIPE_RIGHT_ENABLED = "SWIPE_RIGHT_ENABLED"
    private val HIDDEN_APPS = "HIDDEN_APPS"
    private val HIDDEN_APPS_UPDATED = "HIDDEN_APPS_UPDATED"
    private val APP_THEME = "APP_THEME"
    private val TEXT_SIZE_SCALE = "TEXT_SIZE_SCALE"
    private val BOLD_FONT = "BOLD_FONT"


    private val APP_NAME_SWIPE_LEFT = "APP_NAME_SWIPE_LEFT"
    private val APP_NAME_SWIPE_RIGHT = "APP_NAME_SWIPE_RIGHT"
    private val APP_PACKAGE_SWIPE_LEFT = "APP_PACKAGE_SWIPE_LEFT"
    private val APP_PACKAGE_SWIPE_RIGHT = "APP_PACKAGE_SWIPE_RIGHT"
    private val APP_ACTIVITY_CLASS_NAME_SWIPE_LEFT = "APP_ACTIVITY_CLASS_NAME_SWIPE_LEFT"
    private val APP_ACTIVITY_CLASS_NAME_SWIPE_RIGHT = "APP_ACTIVITY_CLASS_NAME_SWIPE_RIGHT"
    private val APP_USER_SWIPE_LEFT = "APP_USER_SWIPE_LEFT"
    private val APP_USER_SWIPE_RIGHT = "APP_USER_SWIPE_RIGHT"


    private val SHORTCUT_ID_SWIPE_LEFT = "SHORTCUT_ID_SWIPE_LEFT"
    private val IS_SHORTCUT_SWIPE_LEFT = "IS_SHORTCUT_SWIPE_LEFT"
    private val SHORTCUT_ID_SWIPE_RIGHT = "SHORTCUT_ID_SWIPE_RIGHT"
    private val IS_SHORTCUT_SWIPE_RIGHT = "IS_SHORTCUT_SWIPE_RIGHT"

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_FILENAME, 0)

    var firstOpen: Boolean
        get() = prefs.getBoolean(FIRST_OPEN, true)
        set(value) = prefs.edit { putBoolean(FIRST_OPEN, value).apply() }

    var firstHide: Boolean
        get() = prefs.getBoolean(FIRST_HIDE, true)
        set(value) = prefs.edit { putBoolean(FIRST_HIDE, value).apply() }

    var autoShowKeyboard: Boolean
        get() = prefs.getBoolean(AUTO_SHOW_KEYBOARD, false)
        set(value) = prefs.edit { putBoolean(AUTO_SHOW_KEYBOARD, value).apply() }

    var keyboardMessageShown: Boolean
        get() = prefs.getBoolean(KEYBOARD_MESSAGE, false)
        set(value) = prefs.edit { putBoolean(KEYBOARD_MESSAGE, value).apply() }

    var gridCols: Int
        get() = prefs.getInt(GRID_COLS, 5).coerceIn(3, 9)
        set(value) = prefs.edit { putInt(GRID_COLS, value).apply() }

    var gridRows: Int
        get() = prefs.getInt(GRID_ROWS, 6).coerceIn(3, 12)
        set(value) = prefs.edit { putInt(GRID_ROWS, value).apply() }

    // Typeface family key (see Fonts); blank means the theme default
    var fontFamily: String
        get() = prefs.getString(FONT_FAMILY, "") ?: ""
        set(value) = prefs.edit { putString(FONT_FAMILY, value).apply() }

    // Text size percentages for home icon labels, the app list, and navigation (letter strip, dots, headers)
    var fontScaleHome: Int
        get() = prefs.getInt(FONT_SCALE_HOME, 100).coerceIn(60, 200)
        set(value) = prefs.edit { putInt(FONT_SCALE_HOME, value).apply() }

    var fontScaleList: Int
        get() = prefs.getInt(FONT_SCALE_LIST, 100).coerceIn(60, 200)
        set(value) = prefs.edit { putInt(FONT_SCALE_LIST, value).apply() }

    var fontScaleNav: Int
        get() = prefs.getInt(FONT_SCALE_NAV, 100).coerceIn(60, 200)
        set(value) = prefs.edit { putInt(FONT_SCALE_NAV, value).apply() }

    // Search box at the top of the app list; flows that need it (rename) show it regardless
    /** Menu accent: where it comes from (see Palette) and, for a picked colour, its hue. */
    var accentSource: Int
        get() = prefs.getInt("ACCENT_SOURCE", 0).coerceIn(0, 2)
        set(value) = prefs.edit { putInt("ACCENT_SOURCE", value).apply() }

    var accentHue: Int
        get() = prefs.getInt("ACCENT_HUE", 340).coerceIn(0, 359)
        set(value) = prefs.edit { putInt("ACCENT_HUE", value).apply() }

    // Text over the wallpaper has its own setting, apart from the light / dark theme of the menus.
    // The first read keeps whatever the theme was showing.
    private fun textChoice(key: String): Int {
        if (!prefs.contains(key)) {
            val black = appTheme == AppCompatDelegate.MODE_NIGHT_NO
            prefs.edit { putInt(key, if (black) TEXT_BLACK else TEXT_WHITE).apply() }
        }
        return prefs.getInt(key, TEXT_WHITE)
    }

    var homeTextColor: Int
        get() = textChoice("HOME_TEXT_COLOR").coerceIn(0, 2)
        set(value) = prefs.edit { putInt("HOME_TEXT_COLOR", value).apply() }

    var listTextColor: Int
        get() = textChoice("LIST_TEXT_COLOR").coerceIn(0, 2)
        set(value) = prefs.edit { putInt("LIST_TEXT_COLOR", value).apply() }

    /** Pinned shortcuts that stay in the app list even while they are also on the home screen. */
    var shortcutsInList: Set<String>
        get() = prefs.getStringSet("SHORTCUTS_IN_LIST", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit { putStringSet("SHORTCUTS_IN_LIST", value).apply() }

    /** Apps marked as favorites, shown with the suggested ones at the top of the app list. */
    var favoriteApps: Set<String>
        get() = prefs.getStringSet("FAVORITE_APPS", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit { putStringSet("FAVORITE_APPS", value).apply() }

    /** 0 A-Z, 1 most opened, 2 last opened first, 3 the order they were added */
    var favoriteSort: Int
        get() = prefs.getInt("FAVORITE_SORT", 0).coerceIn(0, 3)
        set(value) = prefs.edit { putInt("FAVORITE_SORT", value).apply() }

    /** Favorite keys in the order they were added. Ones marked before this was kept aren't in it. */
    var favoriteOrder: List<String>
        get() = prefs.getString("FAVORITE_ORDER", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        set(value) = prefs.edit { putString("FAVORITE_ORDER", value.joinToString("\n")).apply() }

    /** Apps never to be suggested, keyed like the favorites. */
    var excludedSuggestions: Set<String>
        get() = prefs.getStringSet("SUGGEST_EXCLUDED", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit { putStringSet("SUGGEST_EXCLUDED", value).apply() }

    var suggestedShown: Int
        get() = prefs.getInt("SUGGESTED_SHOWN", 5).coerceIn(0, 10)
        set(value) = prefs.edit { putInt("SUGGESTED_SHOWN", value).apply() }

    /** How many snap steps a grid cell has for widgets: 1, 2 or 4. Icons stay on whole cells. */
    var widgetSnap: Int
        get() = prefs.getInt("WIDGET_SNAP", 2).let { if (it == 1 || it == 2 || it == 4) it else 2 }
        set(value) = prefs.edit { putInt("WIDGET_SNAP", value).apply() }

    /** Widgets may overlap each other and icons. */
    var widgetOverlap: Boolean
        get() = prefs.getBoolean("WIDGET_OVERLAP", true)
        set(value) = prefs.edit { putBoolean("WIDGET_OVERLAP", value).apply() }

    var appSearch: Boolean
        get() = prefs.getBoolean(APP_SEARCH, true)
        set(value) = prefs.edit { putBoolean(APP_SEARCH, value).apply() }

    var gridIconDp: Int
        get() = prefs.getInt(GRID_ICON_DP, 52).coerceIn(32, 80)
        set(value) = prefs.edit { putInt(GRID_ICON_DP, value).apply() }

    var gridLabels: Boolean
        get() = prefs.getBoolean(GRID_LABELS, true)
        set(value) = prefs.edit { putBoolean(GRID_LABELS, value).apply() }

    var dockEnabled: Boolean
        get() = prefs.getBoolean(DOCK_ENABLED, true)
        set(value) = prefs.edit { putBoolean(DOCK_ENABLED, value).apply() }

    var dockSlots: Int
        get() = prefs.getInt(DOCK_SLOTS, 5).coerceIn(3, 9)
        set(value) = prefs.edit { putInt(DOCK_SLOTS, value).apply() }

    var homePages: Int
        get() = prefs.getInt(HOME_PAGES, 2).coerceIn(1, 6)
        set(value) = prefs.edit { putInt(HOME_PAGES, value).apply() }

    /** How far a swipe up from home has to travel to open the app list. */
    var swipeUpDistanceDp: Int
        get() = prefs.getInt("SWIPE_UP_DISTANCE", 80).coerceIn(40, 240)
        set(value) = prefs.edit { putInt("SWIPE_UP_DISTANCE", value).apply() }

    /** A swipe up from home keeps going: the same finger scrubs the letters once the list is there. */
    var swipeUpScrubs: Boolean
        get() = prefs.getBoolean("SWIPE_UP_SCRUBS", true)
        set(value) = prefs.edit { putBoolean("SWIPE_UP_SCRUBS", value).apply() }

    // How the app list arrives from the home screen: 0 classic fade, 1 rise from the bottom, 2 slide from the left
    var listAnimation: Int
        get() = prefs.getInt(LIST_ANIM, 0).coerceIn(0, 3)
        set(value) = prefs.edit { putInt(LIST_ANIM, value).apply() }

    /** How fast rise, slide and zoom play: 0 slow, 1 normal, 2 fast, 3 faster. */
    var listSpeed: Int
        get() = prefs.getInt("LIST_SPEED", 1).coerceIn(0, 3)
        set(value) = prefs.edit { putInt("LIST_SPEED", value).apply() }

    /** Space around each app in the list, in dp; below zero means the screen size's usual. */
    var listSpacing: Int
        get() = prefs.getInt("LIST_SPACING", -1).coerceIn(-1, 32)
        set(value) = prefs.edit { putInt("LIST_SPACING", value).apply() }

    // Scrubbing the A-Z strip: 0 jump the list to the letter, 1 show only that letter's apps until the finger lifts,
    // 2 scroll smoothly along with the finger
    // How the scrubber is drawn: one of ScrubberLooks' looks
    var scrubberLook: Int
        get() = prefs.getInt("SCRUBBER_LOOK", 0).let { if (it in 0..3) it else 0 } // the wheel is gone
        set(value) = prefs.edit { putInt("SCRUBBER_LOOK", value).apply() }

    // With smooth scrubbing, blur the list while it moves fast (Android 12 and up)
    var scrubBlur: Boolean
        get() = prefs.getBoolean("SCRUB_BLUR", true)
        set(value) = prefs.edit { putBoolean("SCRUB_BLUR", value).apply() }

    var scrubMode: Int
        get() = prefs.getInt(SCRUB_MODE, 0).coerceIn(0, 2)
        set(value) = prefs.edit { putInt(SCRUB_MODE, value).apply() }

    // JSON of everything placed on the grid home (see GridStore); lives here so backups include it
    var gridLayout: String
        get() = prefs.getString(GRID_LAYOUT, "").toString()
        set(value) = prefs.edit { putString(GRID_LAYOUT, value).apply() }

    // Package name of the chosen icon pack, empty for the system icons
    var iconPack: String
        get() = prefs.getString(ICON_PACK, "").toString()
        set(value) = prefs.edit { putString(ICON_PACK, value).apply() }

    // What each drawer row shows: 0 = text, 1 = icon + text, 2 = icon only
    var drawerDisplay: Int
        get() = prefs.getInt(DRAWER_DISPLAY, 0).coerceIn(0, 2)
        set(value) = prefs.edit { putInt(DRAWER_DISPLAY, value).apply() }

    // Minimum width (dp) of the tappable area of each app in the drawer list
    // Set when the tap width changes; the next app list shows the tap areas once, then clears it
    var tapPreviewPending: Boolean
        get() = prefs.getBoolean(TAP_PREVIEW, false)
        set(value) = prefs.edit { putBoolean(TAP_PREVIEW, value).apply() }

    var tapMinWidthDp: Int
        get() = prefs.getInt(TAP_MIN_WIDTH, 112).coerceIn(0, 400)
        set(value) = prefs.edit { putInt(TAP_MIN_WIDTH, value).apply() }

    // A-Z scrubber range, as a percentage of the drawer height
    /** Centre of the scrubber's letters as a share of the width; -1 keeps them by the right edge. */
    var scrubberX: Float
        get() = prefs.getFloat("SCRUBBER_X", -1f).let { if (it < 0f) -1f else it.coerceAtMost(1f) }
        set(value) = prefs.edit { putFloat("SCRUBBER_X", value).apply() }

    var scrubberPadDp: Float
        get() = prefs.getFloat("SCRUBBER_PAD", app.olauncher.ui.WaveSideBar.DEFAULT_AREA_PAD_DP)
        set(value) = prefs.edit { putFloat("SCRUBBER_PAD", value).apply() }

    var scrubberTop: Int
        get() = prefs.getInt(SCRUBBER_TOP, 30).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(SCRUBBER_TOP, value).apply() }

    var scrubberBottom: Int
        get() = prefs.getInt(SCRUBBER_BOTTOM, 90).coerceIn(0, 100)
        set(value) = prefs.edit { putInt(SCRUBBER_BOTTOM, value).apply() }

    var appLabelAlignment: Int
        get() = prefs.getInt(APP_LABEL_ALIGNMENT, Gravity.START)
        set(value) = prefs.edit { putInt(APP_LABEL_ALIGNMENT, value).apply() }

    var showStatusBar: Boolean
        get() = prefs.getBoolean(STATUS_BAR, false)
        set(value) = prefs.edit { putBoolean(STATUS_BAR, value).apply() }

    var swipeLeftEnabled: Boolean
        get() = prefs.getBoolean(SWIPE_LEFT_ENABLED, true)
        set(value) = prefs.edit { putBoolean(SWIPE_LEFT_ENABLED, value).apply() }

    var swipeRightEnabled: Boolean
        get() = prefs.getBoolean(SWIPE_RIGHT_ENABLED, true)
        set(value) = prefs.edit { putBoolean(SWIPE_RIGHT_ENABLED, value).apply() }

    var appTheme: Int
        get() = prefs.getInt(APP_THEME, AppCompatDelegate.MODE_NIGHT_YES)
        set(value) = prefs.edit { putInt(APP_THEME, value).apply() }

    var textSizeScale: Float
        get() = prefs.getFloat(TEXT_SIZE_SCALE, 1.0f).let { if (it.isNaN()) 1f else it.coerceIn(0.5f, 2f) }
        set(value) = prefs.edit { putFloat(TEXT_SIZE_SCALE, value).apply() }

    var boldFont: Boolean
        get() = prefs.getBoolean(BOLD_FONT, false)
        set(value) = prefs.edit { putBoolean(BOLD_FONT, value).apply() }

    var hiddenApps: MutableSet<String>
        get() = prefs.getStringSet(HIDDEN_APPS, emptySet())?.toMutableSet() ?: mutableSetOf()
        set(value) = prefs.edit { putStringSet(HIDDEN_APPS, value).apply() }

    var hiddenAppsUpdated: Boolean
        get() = prefs.getBoolean(HIDDEN_APPS_UPDATED, false)
        set(value) = prefs.edit { putBoolean(HIDDEN_APPS_UPDATED, value).apply() }

    var appNameSwipeLeft: String
        get() = prefs.getString(APP_NAME_SWIPE_LEFT, "Camera").toString()
        set(value) = prefs.edit { putString(APP_NAME_SWIPE_LEFT, value).apply() }

    var appNameSwipeRight: String
        get() = prefs.getString(APP_NAME_SWIPE_RIGHT, "Phone").toString()
        set(value) = prefs.edit { putString(APP_NAME_SWIPE_RIGHT, value).apply() }

    var appPackageSwipeLeft: String
        get() = prefs.getString(APP_PACKAGE_SWIPE_LEFT, "").toString()
        set(value) = prefs.edit { putString(APP_PACKAGE_SWIPE_LEFT, value).apply() }

    var appActivityClassNameSwipeLeft: String?
        get() = prefs.getString(APP_ACTIVITY_CLASS_NAME_SWIPE_LEFT, "").toString()
        set(value) = prefs.edit { putString(APP_ACTIVITY_CLASS_NAME_SWIPE_LEFT, value).apply() }

    var appPackageSwipeRight: String
        get() = prefs.getString(APP_PACKAGE_SWIPE_RIGHT, "").toString()
        set(value) = prefs.edit { putString(APP_PACKAGE_SWIPE_RIGHT, value).apply() }

    var appActivityClassNameRight: String?
        get() = prefs.getString(APP_ACTIVITY_CLASS_NAME_SWIPE_RIGHT, "").toString()
        set(value) = prefs.edit { putString(APP_ACTIVITY_CLASS_NAME_SWIPE_RIGHT, value).apply() }

    var appUserSwipeLeft: String
        get() = prefs.getString(APP_USER_SWIPE_LEFT, "").toString()
        set(value) = prefs.edit { putString(APP_USER_SWIPE_LEFT, value).apply() }

    var appUserSwipeRight: String
        get() = prefs.getString(APP_USER_SWIPE_RIGHT, "").toString()
        set(value) = prefs.edit { putString(APP_USER_SWIPE_RIGHT, value).apply() }

    var shortcutIdSwipeLeft: String
        get() = prefs.getString(SHORTCUT_ID_SWIPE_LEFT, "").toString()
        set(value) = prefs.edit { putString(SHORTCUT_ID_SWIPE_LEFT, value) }

    var isShortcutSwipeLeft: Boolean
        get() = prefs.getBoolean(IS_SHORTCUT_SWIPE_LEFT, false)
        set(value) = prefs.edit { putBoolean(IS_SHORTCUT_SWIPE_LEFT, value) }

    var shortcutIdSwipeRight: String
        get() = prefs.getString(SHORTCUT_ID_SWIPE_RIGHT, "").toString()
        set(value) = prefs.edit { putString(SHORTCUT_ID_SWIPE_RIGHT, value) }

    var isShortcutSwipeRight: Boolean
        get() = prefs.getBoolean(IS_SHORTCUT_SWIPE_RIGHT, false)
        set(value) = prefs.edit { putBoolean(IS_SHORTCUT_SWIPE_RIGHT, value) }

    /** Settings of features that are gone (here or in Olauncher before); also keeps them out of backups. */
    fun dropRetiredKeys() {
        val retired = listOf(
            "SCRUBBER_DIVIDER", "EDGE_STRIP_HOME", "EDGE_STRIP_INSTANT",
            "SWIPE_LETTERS_UNDER_THUMB", "SWIPE_LETTERS_SHOWN", "SWIPE_UP_LIST",
            "HOME_STYLE", "SECTION_SCRUB", "SMOOTH_STRIP", "LAUNCHER_RECREATE_TIMESTAMP",
            "FIRST_OPEN_TIME", "FIRST_SETTINGS_OPEN", "USER_STATE", "HOME_APPS_NUM",
            "DAILY_WALLPAPER", "DAILY_WALLPAPER_URL", "WALLPAPER_MSG_SHOWN", "SHOW_HINT_COUNTER",
            "HOME_ALIGNMENT", "HOME_BOTTOM_ALIGNMENT", "DATE_TIME_VISIBILITY", "ABOUT_CLICKED", "RATE_CLICKED",
            "SHARE_SHOWN_TIME", "PRO_MESSAGE_SHOWN", "HIDE_SET_DEFAULT_LAUNCHER", "SCREEN_TIME_LAST_UPDATED",
            "SHOWN_ON_DAY_OF_YEAR", "CLOCK_APP_PACKAGE", "CLOCK_APP_USER", "CLOCK_APP_CLASS_NAME",
            "CALENDAR_APP_PACKAGE", "CALENDAR_APP_USER", "CALENDAR_APP_CLASS_NAME",
            "SCREEN_TIME_APP_PACKAGE", "SCREEN_TIME_APP_USER", "SCREEN_TIME_APP_CLASS_NAME",
        ) + (1..8).flatMap { i ->
            // Olauncher's eight home slots
            listOf("APP_NAME_", "APP_PACKAGE_", "APP_ACTIVITY_CLASS_NAME_", "APP_USER_", "IS_SHORTCUT_", "SHORTCUT_ID_").map { it + i }
        }
        if (retired.none { prefs.contains(it) }) return
        prefs.edit { retired.forEach { remove(it) } }
    }

    /** Every stored setting as JSON, with a type tag so it restores exactly. */
    fun exportJson(): String {
        val root = org.json.JSONObject()
        root.put("format", "michael-launcher-backup")
        root.put("version", 1)
        val data = org.json.JSONObject()
        for ((key, value) in prefs.all) {
            val entry = org.json.JSONObject()
            when (value) {
                is Boolean -> entry.put("t", "b").put("v", value)
                is Int -> entry.put("t", "i").put("v", value)
                is Long -> entry.put("t", "l").put("v", value)
                is Float -> entry.put("t", "f").put("v", value.toDouble())
                is String -> entry.put("t", "s").put("v", value)
                is Set<*> -> entry.put("t", "ss").put("v", org.json.JSONArray(value.map { it.toString() }))
                else -> continue
            }
            data.put(key, entry)
        }
        root.put("prefs", data)
        return root.toString(2)
    }

    /** Replaces all settings with those from a backup. Throws if the file isn't one. */
    fun importJson(json: String) {
        val root = org.json.JSONObject(json)
        require(root.optString("format") == "michael-launcher-backup") { "Not a launcher backup" }
        val data = root.getJSONObject("prefs")
        prefs.edit(commit = true) {
            clear()
            for (key in data.keys()) {
                val e = data.getJSONObject(key)
                when (e.getString("t")) {
                    "b" -> putBoolean(key, e.getBoolean("v"))
                    "i" -> putInt(key, e.getInt("v"))
                    "l" -> putLong(key, e.getLong("v"))
                    "f" -> putFloat(key, e.getDouble("v").toFloat())
                    "s" -> putString(key, e.getString("v"))
                    "ss" -> {
                        val arr = e.getJSONArray("v")
                        putStringSet(key, (0 until arr.length()).map { arr.getString(it) }.toMutableSet())
                    }
                }
            }
        }
    }

    fun updateAppActivityClassName(packageName: String, activityClassName: String) {
        if (appPackageSwipeLeft == packageName) appActivityClassNameSwipeLeft = activityClassName
        if (appPackageSwipeRight == packageName) appActivityClassNameRight = activityClassName
    }

    /**
     * The name given to one entry of the app list, or "" for its own. [key] names the entry: see [appRenameKey],
     * or a shortcut's identity. Renames used to be kept under [olderKey] (the package, or the shortcut id), which
     * still counts until this entry has its own.
     */
    fun renameLabel(key: String, olderKey: String): String =
        (if (prefs.contains(key)) prefs.getString(key, "") else prefs.getString(olderKey, "")).orEmpty()

    /** An empty [label] goes back to the entry's own name. */
    fun setRenameLabel(key: String, olderKey: String, label: String) = prefs.edit {
        when {
            label.isNotEmpty() -> putString(key, label)
            prefs.contains(olderKey) -> putString(key, "") // stands in front of the older, wider rename
            else -> remove(key)
        }
    }

    /** One app entry, so renaming one of an app's entries (or its work copy) leaves the others alone. */
    fun appRenameKey(pkg: String, cls: String?, user: String) = "RENAME|$pkg/${cls.orEmpty()}|$user"

    companion object {
        const val TEXT_WHITE = 0
        const val TEXT_BLACK = 1
        const val TEXT_AUTO = 2
    }
}