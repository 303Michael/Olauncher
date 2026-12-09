package app.olauncher.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.UserHandle
import android.text.InputFilter
import app.olauncher.R
import app.olauncher.helper.showKeyboard
import app.olauncher.helper.showToast

/** The pieces of the long-press menus shared by the app list and the home screen. */
object AppMenus {

    /** The app's own shortcuts ("New message" and the like). Only the default launcher may read them. */
    fun shortcuts(ctx: Context, pkg: String, user: UserHandle): List<MenuItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1 || pkg.isEmpty()) return emptyList()
        val launcherApps = ctx.getSystemService(LauncherApps::class.java)
        return try {
            if (!launcherApps.hasShortcutHostPermission()) return emptyList()
            val query = LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
            )
            launcherApps.getShortcuts(query, user).orEmpty()
                .filter { it.isEnabled }
                .sortedWith(compareBy<ShortcutInfo> { if (it.isDeclaredInManifest) 0 else 1 }.thenBy { it.rank })
                .take(4)
                .map { info ->
                    val icon = launcherApps.getShortcutIconDrawable(info, ctx.resources.displayMetrics.densityDpi)
                    MenuItem((info.shortLabel ?: info.longLabel).toString(), icon = icon) {
                        try {
                            launcherApps.startShortcut(info, null, null)
                        } catch (_: Exception) {
                            ctx.showToast(ctx.getString(R.string.links_open_failed))
                        }
                    }
                }
        } catch (_: Exception) {
            emptyList() // a locked profile, or the permission was just taken away
        }
    }

    fun widgetsOf(ctx: Context, pkg: String, user: UserHandle): List<AppWidgetProviderInfo> =
        AppWidgetManager.getInstance(ctx).getInstalledProvidersForPackage(pkg, user)
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }

    fun pickWidget(ctx: Context, title: String, providers: List<AppWidgetProviderInfo>, onPick: (AppWidgetProviderInfo) -> Unit) {
        val sheet = Sheet(ctx)
        sheet.title(title)
        sheet.menu(providers.map { p -> MenuItem(p.loadLabel(ctx.packageManager)) { onPick(p) } })
        sheet.show()
    }

    fun rename(ctx: Context, current: String, onSave: (String) -> Unit) {
        val sheet = Sheet(ctx)
        sheet.title(ctx.getString(R.string.rename))
        val field = sheet.field(R.string.links_label, current)
        field.filters = arrayOf(InputFilter.LengthFilter(30))
        field.setSelectAllOnFocus(true)
        sheet.buttons(ctx.getString(R.string.links_save), { onSave(field.text.toString().trim()) }, ctx.getString(R.string.grid_cancel))
        sheet.show()
        field.showKeyboard()
    }

    fun originalName(ctx: Context, pkg: String, user: UserHandle): String = try {
        ctx.getSystemService(LauncherApps::class.java).getActivityList(pkg, user).firstOrNull()?.label?.toString()
            ?: ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        ""
    }
}
