package app.olauncher.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.widget.Toast
import app.olauncher.R
import app.olauncher.data.GridItem
import kotlin.math.ceil

// Adding a widget to the grid home: pick it, bind its id, run its setup screen if it has one, then place it.
// What is half-added lives in the view model, so it survives the home being rebuilt meanwhile.

internal fun GridHome.showWidgetPicker(page: Int, x: Int, y: Int) {
    WidgetPicker(context, prefs).show(context.getString(R.string.grid_add_widget)) {
        if (it == null) addLinksWidget(page, x, y) else startAddWidget(it, page, x, y)
    }
}

fun GridHome.onBindResult(ok: Boolean) {
    val info = viewModel.pendingWidgetInfo
    if (ok && info != null) configureOrFinish(info) else dropPendingWidget()
}

fun GridHome.onConfigureResult(ok: Boolean) {
    if (ok) finishWidget() else dropPendingWidget()
}

private fun GridHome.dropPendingWidget() {
    val id = viewModel.pendingWidgetId
    if (id != -1) deleteWidget(id)
    viewModel.pendingWidgetId = -1
    viewModel.pendingWidgetInfo = null
}

internal fun GridHome.startAddWidget(info: AppWidgetProviderInfo, page: Int, x: Int, y: Int) {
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

private fun GridHome.configureOrFinish(info: AppWidgetProviderInfo) {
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

private fun GridHome.finishWidget() {
    val info = viewModel.pendingWidgetInfo ?: return
    val pendingId = viewModel.pendingWidgetId
    val pendingCell = viewModel.pendingWidgetCell
    viewModel.pendingWidgetId = -1
    viewModel.pendingWidgetInfo = null
    if (pendingId == -1) return
    val cw = cellW(pendingCell[0]) ?: (resources.displayMetrics.widthPixels / prefs.gridCols.toFloat())
    val ch = cellH(pendingCell[0]) ?: (resources.displayMetrics.heightPixels * 0.7f / prefs.gridRows)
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
    renderPages()
}
