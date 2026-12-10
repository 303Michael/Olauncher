package app.olauncher.helper

import app.olauncher.ui.Sheet
import app.olauncher.ui.MenuItem
import app.olauncher.data.shortcutIdentity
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
            false -> {
                showToast(R.string.invalid_pin_request)
                finish()
            }
        }
    }

    private fun handleRequestType(pinItemRequest: LauncherApps.PinItemRequest) {
        when (pinItemRequest.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT ->
                handleShortcutRequest(pinItemRequest)

            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> {
                handleWidgetRequest(pinItemRequest)
                finish()
            }

            else -> {
                showToast(R.string.pin_action_not_supported)
                finish()
            }
        }
    }

    private fun placeOnGrid(info: android.content.pm.ShortcutInfo): Boolean {
        val prefs = Prefs(this)
        val store = GridStore(prefs)
        for (page in 0 until prefs.homePages) {
            val spot = store.findFree(page, 1f, 1f, 0f, 0f) ?: continue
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
        var spot: FloatArray? = null
        for (p in 0 until prefs.homePages) {
            spot = store.findFree(p, sx.toFloat(), sy.toFloat(), 0f, 0f)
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
                type = "widget", page = page, x = spot[0], y = spot[1], sx = sx.toFloat(), sy = sy.toFloat(),
                pkg = info.provider.packageName, widgetId = id,
            )
        )
        store.save()
        showToast(R.string.shortcut_added_home)
    }

    // Ask where it should go. Closing the sheet without choosing turns the request down.
    private fun handleShortcutRequest(pinItemRequest: LauncherApps.PinItemRequest) {
        val info = pinItemRequest.shortcutInfo
        if (info == null) {
            showToast(R.string.invalid_shortcut)
            finish()
            return
        }
        fun add(home: Boolean, list: Boolean) {
            if (!runCatching { pinItemRequest.accept() }.getOrDefault(false)) {
                showToast(R.string.shortcut_pin_failed)
                return
            }
            val prefs = Prefs(this)
            val identity = shortcutIdentity(info.`package`, info.id, info.userHandle.toString())
            prefs.shortcutsInList = if (list) prefs.shortcutsInList + identity else prefs.shortcutsInList - identity
            val placed = home && placeOnGrid(info)
            showToast(
                when {
                    home && !placed -> R.string.shortcut_no_room
                    home && list -> R.string.shortcut_added_both
                    home -> R.string.shortcut_added_home
                    else -> R.string.shortcut_pinned
                }
            )
        }
        val sheet = Sheet(this)
        sheet.header(
            info.shortLabel?.toString() ?: info.longLabel?.toString().orEmpty(),
            runCatching {
                getSystemService(LauncherApps::class.java).getShortcutIconDrawable(info, resources.displayMetrics.densityDpi)
            }.getOrNull(),
        )
        sheet.menu(
            listOf(
                MenuItem(getString(R.string.shortcut_to_home)) { add(home = true, list = false) },
                MenuItem(getString(R.string.shortcut_to_list)) { add(home = false, list = true) },
                MenuItem(getString(R.string.shortcut_to_both)) { add(home = true, list = true) },
            )
        )
        sheet.onDismiss = { window.decorView.post { finish() } }
        sheet.show()
    }
}
