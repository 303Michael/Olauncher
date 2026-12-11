package app.olauncher.ui

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.util.LruCache
import app.olauncher.data.AppModel
import app.olauncher.data.Prefs
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** Loads launcher icons, through the chosen icon pack when there is one, with a cache. */
object AppIcons {
    private val cache = LruCache<String, Drawable.ConstantState>(300)
    private val packMaps = HashMap<String, Map<String, String>>()
    private var cachedPack: String? = null

    private val packActions = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.anddoes.launcher.THEME",
        "com.fede.launcher.THEME_ICONPACK",
    )

    /** Installed icon packs as package -> label. */
    fun installedPacks(context: Context): LinkedHashMap<String, String> {
        val pm = context.packageManager
        val result = LinkedHashMap<String, String>()
        for (action in packActions) {
            for (ri in pm.queryIntentActivities(Intent(action), 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg !in result) result[pkg] = ri.loadLabel(pm).toString()
            }
        }
        return result
    }

    fun clearCache() {
        cache.evictAll()
        packMaps.clear()
        cachedPack = null
    }

    /** Drops the cached icons of one app, e.g. after an update that may have changed them. */
    fun forget(pkg: String) {
        cache.snapshot().keys.filter { it.startsWith("$pkg/") }.forEach { cache.remove(it) }
    }

    fun load(context: Context, app: AppModel): Drawable? {
        val pack = Prefs(context).iconPack
        if (pack != cachedPack) {
            cache.evictAll()
            cachedPack = pack
        }
        // Per entry, not per app: an app with two entries can have two icons, in the pack too
        val cls = (app as? AppModel.App)?.activityClassName.orEmpty()
        val key = app.appPackage + "/" + cls + "|" + app.user
        cache.get(key)?.let { return it.newDrawable().mutate() }
        return try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val activities = launcherApps.getActivityList(app.appPackage, app.user)
            val activity = activities.firstOrNull { it.componentName.className == cls } ?: activities.firstOrNull()
            val packed = if (pack.isNotEmpty() && activity != null)
                packIcon(context, pack, activity.componentName.packageName + "/" + activity.componentName.className)
            else null
            val drawable = packed
                ?: activity?.getBadgedIcon(0)
                ?: context.packageManager.getApplicationIcon(app.appPackage)
            drawable.constantState?.let { cache.put(key, it) }
            drawable.constantState?.newDrawable()?.mutate() ?: drawable
        } catch (_: Exception) {
            null
        }
    }

    private fun packIcon(context: Context, pack: String, component: String): Drawable? {
        val map = packMaps.getOrPut(pack) { parseAppFilter(context, pack) }
        val name = map[component] ?: return null
        val res = context.packageManager.getResourcesForApplication(pack)
        val id = res.getIdentifier(name, "drawable", pack)
        if (id == 0) return null
        return res.getDrawable(id, null)
    }

    // appfilter.xml: <item component="ComponentInfo{pkg/cls}" drawable="name"/>
    private fun parseAppFilter(context: Context, pack: String): Map<String, String> {
        val map = HashMap<String, String>()
        try {
            val res = context.packageManager.getResourcesForApplication(pack)
            val xmlId = res.getIdentifier("appfilter", "xml", pack)
            val parser: XmlPullParser = if (xmlId != 0) res.getXml(xmlId) else {
                val p = XmlPullParserFactory.newInstance().newPullParser()
                p.setInput(res.assets.open("appfilter.xml"), null)
                p
            }
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "item") {
                    val component = parser.getAttributeValue(null, "component")
                    val drawable = parser.getAttributeValue(null, "drawable")
                    if (component != null && drawable != null && component.startsWith("ComponentInfo{")) {
                        map[component.removePrefix("ComponentInfo{").removeSuffix("}")] = drawable
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
        }
        return map
    }
}
