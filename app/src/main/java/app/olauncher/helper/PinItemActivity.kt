package app.olauncher.helper

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.pm.LauncherApps
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.olauncher.R
import app.olauncher.data.GridItem
import app.olauncher.data.GridStore
import app.olauncher.data.Prefs

class PinItemActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        window.setBackgroundDrawable(null)

        val launcherApps = getSystemService(LauncherApps::class.java)
        val pinItemRequest = launcherApps.getPinItemRequest(intent)

        when (pinItemRequest != null) {
            true -> handleRequestType(pinItemRequest)
            false -> showToast(R.string.invalid_pin_request)
        }

        finish()
    }

    private fun handleRequestType(pinItemRequest: LauncherApps.PinItemRequest) {
        when (pinItemRequest.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT ->
                handleShortcutRequest(pinItemRequest)

            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET ->
                handleWidgetRequest(pinItemRequest)

            else -> showToast(R.string.pin_action_not_supported)
        }
    }

    // With the grid home, a pinned shortcut goes straight onto the first free home cell instead of the app list.
    // Chrome web apps (WebAPKs) are real apps, so they stay in the app list.
    private fun placeOnGrid(info: android.content.pm.ShortcutInfo): Boolean {
        val prefs = Prefs(this)
        if (info.`package`.startsWith("org.chromium.webapk.")) return false
        val store = GridStore(prefs)
        for (page in 0 until prefs.homePages) {
            val spot = store.findFree(page, 1, 1, 0, 0) ?: continue
            store.items.add(
                GridItem(
                    type = "shortcut", page = page, x = spot[0], y = spot[1],
                    pkg = info.`package`, user = info.userHandle.toString(),
                    label = info.shortLabel?.toString() ?: info.longLabel?.toString().orEmpty(),
                    shortcutId = info.id,
                )
            )
            store.save()
            return true
        }
        return false
    }

    // A widget pinned from another app (e.g. a contact from Phone): bind it with the same host id the
    // home screen listens on, then put it on the first page with room.
    private fun handleWidgetRequest(request: LauncherApps.PinItemRequest) {
        val info = request.getAppWidgetProviderInfo(this)
        if (info == null) {
            showToast(R.string.widgets_not_supported)
            return
        }
        val prefs = Prefs(this)
        val dm = resources.displayMetrics
        val cw = dm.widthPixels / prefs.gridCols.toFloat()
        val ch = dm.heightPixels * 0.7f / prefs.gridRows
        val sx = kotlin.math.ceil(info.minWidth / cw).toInt().coerceIn(1, prefs.gridCols)
        val sy = kotlin.math.ceil(info.minHeight / ch).toInt().coerceIn(1, prefs.gridRows)
        val store = GridStore(prefs)
        var page = -1
        var spot: IntArray? = null
        for (p in 0 until prefs.homePages) {
            spot = store.findFree(p, sx, sy, 0, 0)
            if (spot != null) { page = p; break }
        }
        if (spot == null) {
            showToast(R.string.grid_no_room)
            return
        }
        val host = AppWidgetHost(applicationContext, 1024)
        val id = host.allocateAppWidgetId()
        // The launcher binds the id to the provider itself, then tells the request which id it got
        val bound = runCatching {
            AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)
        }.getOrDefault(false)
        val extras = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) }
        val ok = bound && runCatching { request.accept(extras) }.getOrDefault(false)
        if (!ok) {
            host.deleteAppWidgetId(id)
            showToast(R.string.shortcut_pin_failed)
            return
        }
        store.items.add(
            GridItem(
                type = "widget", page = page, x = spot[0], y = spot[1], sx = sx, sy = sy,
                pkg = info.provider.packageName, widgetId = id,
            )
        )
        store.save()
        showToast(R.string.shortcut_added_home)
    }

    private fun handleShortcutRequest(pinItemRequest: LauncherApps.PinItemRequest) {
        val shortcutInfo = pinItemRequest.shortcutInfo
        if (shortcutInfo != null) {
            val success = runCatching { pinItemRequest.accept() }.getOrDefault(false)
            val placed = success && placeOnGrid(shortcutInfo)
            val message = when {
                placed -> R.string.shortcut_added_home
                success -> R.string.shortcut_pinned
                else -> R.string.shortcut_pin_failed
            }
            showToast(message)
        } else {
            showToast(R.string.invalid_shortcut)
        }
    }
}
