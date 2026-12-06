package app.olauncher.helper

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
                showToast(R.string.widgets_not_supported)

            else -> showToast(R.string.pin_action_not_supported)
        }
    }

    // With the grid home, a pinned shortcut goes straight onto the first free home cell instead of the app list.
    // Chrome web apps (WebAPKs) are real apps, so they stay in the app list.
    private fun placeOnGrid(info: android.content.pm.ShortcutInfo): Boolean {
        val prefs = Prefs(this)
        if (prefs.homeStyle != 1 || info.`package`.startsWith("org.chromium.webapk.")) return false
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
