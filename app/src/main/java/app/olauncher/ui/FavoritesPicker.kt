package app.olauncher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.os.Process
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.LaunchLog
import app.olauncher.data.Prefs

/** Sheet with every app in the list: tick the ones to keep at the top of it. */
object FavoritesPicker {
    const val MAX = 10

    fun show(ctx: Context, prefs: Prefs, all: List<AppModel>, onClosed: () -> Unit) {
        val apps = all.filter { it.appPackage.isNotEmpty() }
        val listed = apps.map { LaunchLog.keyOf(it) }.toSet()
        // Favorites of apps that aren't listed right now (hidden, a paused work profile) are left alone
        val others = prefs.favoriteApps - listed
        val picked = (prefs.favoriteApps intersect listed).toMutableSet()
        var shown = apps

        val sheet = Sheet(ctx)
        val kit = sheet.kit
        sheet.title(ctx.getString(R.string.favorite_apps))
        val search = sheet.field(R.string.search_apps)
        val count = sheet.note("")
        fun recount() {
            count.text = ctx.getString(R.string.favorites_count, picked.size, MAX)
        }

        class Row(val line: LinearLayout, val icon: ImageView, val name: TextView, val box: CheckBox) :
            RecyclerView.ViewHolder(line)

        val adapter = object : RecyclerView.Adapter<Row>() {
            override fun getItemCount() = shown.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Row {
                val line = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = RecyclerView.LayoutParams(-1, kit.dp(56))
                    setPadding(kit.dp(16), 0, kit.dp(8), 0)
                    background = kit.ripple(0, kit.radii(16f, 16f))
                }
                val icon = ImageView(ctx)
                line.addView(icon, LinearLayout.LayoutParams(kit.dp(32), kit.dp(32)).apply { marginEnd = kit.dp(16) })
                val name = kit.tv(16f, kit.text).apply { maxLines = 1 }
                line.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                val box = CheckBox(ctx).apply {
                    isClickable = false
                    isFocusable = false
                    buttonTintList = ColorStateList.valueOf(kit.accent)
                }
                line.addView(box)
                return Row(line, icon, name, box)
            }

            override fun onBindViewHolder(holder: Row, position: Int) {
                val app = shown[position]
                val key = LaunchLog.keyOf(app)
                holder.icon.setImageDrawable(AppIcons.load(ctx, app))
                holder.name.text =
                    if (app.user == Process.myUserHandle()) app.appLabel
                    else app.appLabel + " · " + ctx.getString(R.string.tab_work)
                holder.box.isChecked = key in picked
                holder.line.setOnClickListener {
                    when {
                        key in picked -> picked.remove(key)
                        picked.size >= MAX -> {
                            Toast.makeText(ctx, ctx.getString(R.string.favorites_full, MAX), Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        else -> picked.add(key)
                    }
                    holder.box.isChecked = key in picked
                    prefs.favoriteApps = others + picked
                    recount()
                }
            }
        }
        search.doAfterTextChanged { text ->
            val q = text?.toString()?.trim().orEmpty()
            shown = if (q.isEmpty()) apps else apps.filter { it.appLabel.contains(q, ignoreCase = true) }
            adapter.notifyDataSetChanged()
        }
        val list = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            this.adapter = adapter
        }
        sheet.addWeighted(list, (ctx.resources.displayMetrics.heightPixels * 0.55f).toInt())
        sheet.buttons(ctx.getString(R.string.grid_done), {})
        sheet.onDismiss = onClosed
        recount()
        sheet.show()
    }
}
