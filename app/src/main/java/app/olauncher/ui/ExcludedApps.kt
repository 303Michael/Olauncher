package app.olauncher.ui

import android.content.Context
import android.os.Process
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.GridStore
import app.olauncher.data.LaunchLog
import app.olauncher.data.Prefs

/** Sheet listing the apps kept out of the suggestions; each can be taken off the list again. */
object ExcludedApps {
    fun show(ctx: Context, prefs: Prefs, all: List<AppModel>, onClosed: () -> Unit) {
        val byKey = all.filter { it.appPackage.isNotEmpty() }.associateBy { LaunchLog.keyOf(it) }
        // Left out for as long as they are on the home screen, so there is nothing to delete here
        val home = GridStore.appsOnHome(ctx, prefs)
        // Excluded by hand and not also on home
        fun byHand() = prefs.excludedSuggestions - home.keys
        // An app that isn't around any more (uninstalled, a paused work profile) shows by its package
        fun nameOf(key: String): String {
            val app = byKey[key] ?: return home[key] ?: key.substringBefore('|')
            return if (app.user == Process.myUserHandle()) app.appLabel
            else app.appLabel + " · " + ctx.getString(R.string.tab_work)
        }

        val sheet = Sheet(ctx)
        val kit = sheet.kit
        sheet.title(ctx.getString(R.string.excluded_suggestions))

        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val empty = kit.tv(15f, kit.muted).apply {
            setText(R.string.excluded_empty)
            setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(4))
            visibility = if (byHand().isEmpty() && home.isEmpty()) View.VISIBLE else View.GONE
        }
        box.addView(empty)

        fun row(key: String, removable: Boolean) {
            val line = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = kit.dp(56)
                setPadding(kit.dp(16), 0, kit.dp(4), 0)
                background = kit.shape(sheet.rowColor, kit.radii(16f, 16f))
            }
            line.addView(ImageView(ctx).apply { byKey[key]?.let { setImageDrawable(AppIcons.load(ctx, it)) } },
                LinearLayout.LayoutParams(kit.dp(32), kit.dp(32)).apply { marginEnd = kit.dp(16) })
            line.addView(kit.tv(16f, kit.text).apply { text = nameOf(key); maxLines = 1 },
                LinearLayout.LayoutParams(0, -2, 1f))
            if (removable) line.addView(kit.tv(18f, kit.muted).apply {
                text = "✕"
                gravity = Gravity.CENTER
                contentDescription = ctx.getString(R.string.excluded_delete, nameOf(key))
                background = kit.ripple(0, kit.radii(24f, 24f))
                setOnClickListener {
                    prefs.excludedSuggestions = prefs.excludedSuggestions - key
                    box.removeView(line)
                    if (byHand().isEmpty() && home.isEmpty()) empty.visibility = View.VISIBLE
                }
            }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
            box.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(2) })
        }

        byHand().sortedBy { nameOf(it).lowercase() }.forEach { row(it, true) }
        if (home.isNotEmpty()) {
            box.addView(kit.sectionLabel(ctx.getString(R.string.excluded_on_home)).apply {
                setPadding(kit.dp(12), kit.dp(14), kit.dp(12), kit.dp(4))
            })
            box.addView(kit.tv(14f, kit.muted).apply {
                setText(R.string.excluded_on_home_note)
                setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(8))
            })
            home.keys.sortedBy { nameOf(it).lowercase() }.forEach { row(it, false) }
        }

        sheet.scrolling(box)
        sheet.buttons(ctx.getString(R.string.grid_done), {})
        sheet.onDismiss = onClosed
        sheet.show()
    }
}
