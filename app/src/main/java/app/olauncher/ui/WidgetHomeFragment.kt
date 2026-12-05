package app.olauncher.ui

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import app.olauncher.MainViewModel
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.helper.getUserHandleFromString

/**
 * Spike: stock-style home with swipeable pages that host real widgets, plus a dock.
 * Reached from Settings while we decide whether to replace the text home screen.
 */
class WidgetHomeFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var host: AppWidgetHost
    private lateinit var awm: AppWidgetManager
    private lateinit var store: android.content.SharedPreferences
    private lateinit var pager: ViewPager2
    private lateinit var dots: TextView
    private val pageCount = 2
    private var pendingId = -1
    private var pendingPage = 0
    private var pendingInfo: AppWidgetProviderInfo? = null

    private val bindLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val info = pendingInfo
        if (it.resultCode == Activity.RESULT_OK && info != null) configureOrFinish(pendingId, pendingPage, info)
        else if (pendingId != -1) host.deleteAppWidgetId(pendingId)
    }
    private val configureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) finishAdd(pendingId, pendingPage)
        else host.deleteAppWidgetId(pendingId)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun ids(page: Int): MutableList<Int> =
        store.getString("page$page", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.toMutableList()

    private fun saveIds(page: Int, list: List<Int>) = store.edit().putString("page$page", list.joinToString(",")).apply()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        host = AppWidgetHost(ctx.applicationContext, 1024)
        awm = AppWidgetManager.getInstance(ctx)
        store = ctx.getSharedPreferences("widget_home", Context.MODE_PRIVATE)

        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        pager = ViewPager2(ctx).apply {
            adapter = PageAdapter()
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) = updateDots(position)
            })
        }
        dots = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
            alpha = 0.7f
        }
        root.addView(pager)
        root.addView(dots, LinearLayout.LayoutParams(-1, dp(24)))
        root.addView(buildDock(ctx))
        root.setPadding(0, dp(48), 0, dp(24))
        updateDots(0)
        return root
    }

    private fun updateDots(current: Int) {
        dots.text = (0 until pageCount).joinToString("  ") { if (it == current) "●" else "○" }
    }

    private fun buildDock(ctx: Context): View {
        val prefs = Prefs(ctx)
        val dock = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        for (i in 1..4) {
            val pkg = prefs.getAppPackage(i)
            if (pkg.isEmpty()) continue
            val app = AppModel.App(
                appLabel = prefs.getAppName(i),
                key = null,
                appPackage = pkg,
                activityClassName = prefs.getAppActivityClassName(i),
                isNew = false,
                user = getUserHandleFromString(ctx, prefs.getAppUser(i)),
            )
            val icon = ImageView(ctx).apply {
                setImageDrawable(AppIcons.load(ctx, app))
                contentDescription = app.appLabel
                setOnClickListener { viewModel.selectedApp(app, Constants.FLAG_LAUNCH_APP) }
            }
            dock.addView(icon, LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
        }
        return dock
    }

    override fun onStart() {
        super.onStart()
        host.startListening()
    }

    override fun onStop() {
        super.onStop()
        host.stopListening()
    }

    // ---- adding / removing widgets ----

    private fun showPicker(page: Int) {
        val providers = awm.installedProviders
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .sortedBy { it.loadLabel(requireContext().packageManager).lowercase() }
        val pm = requireContext().packageManager
        val labels = providers.map {
            val app = try { pm.getApplicationLabel(pm.getApplicationInfo(it.provider.packageName, 0)) } catch (_: Exception) { "" }
            "${it.loadLabel(pm)}  ·  $app"
        }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Add a widget")
            .setItems(labels) { _, which -> addWidget(page, providers[which]) }
            .show()
    }

    private fun addWidget(page: Int, info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pendingId = id; pendingPage = page; pendingInfo = info
        if (awm.bindAppWidgetIdIfAllowed(id, info.provider)) {
            configureOrFinish(id, page, info)
        } else {
            bindLauncher.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            })
        }
    }

    private fun configureOrFinish(id: Int, page: Int, info: AppWidgetProviderInfo) {
        val configure: ComponentName? = info.configure
        if (configure == null) {
            finishAdd(id, page)
            return
        }
        try {
            configureLauncher.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                component = configure
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            })
        } catch (e: Exception) {
            finishAdd(id, page) // some widgets can't be configured by third-party hosts; keep defaults
        }
    }

    private fun finishAdd(id: Int, page: Int) {
        val list = ids(page)
        list.add(id)
        saveIds(page, list)
        pager.adapter?.notifyItemChanged(page)
    }

    private fun confirmRemove(page: Int, id: Int) {
        AlertDialog.Builder(requireContext())
            .setTitle("Remove widget?")
            .setPositiveButton("Remove") { _, _ ->
                host.deleteAppWidgetId(id)
                saveIds(page, ids(page).filter { it != id })
                pager.adapter?.notifyItemChanged(page)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- pages ----

    private inner class PageAdapter : RecyclerView.Adapter<PageAdapter.VH>() {
        inner class VH(val scroll: ScrollView, val column: LinearLayout) : RecyclerView.ViewHolder(scroll)

        override fun getItemCount() = pageCount

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ScrollView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(-1, -1)
                isFillViewport = true
                addView(column, FrameLayout.LayoutParams(-1, -2))
            }
            return VH(scroll, column)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val ctx = holder.column.context
            holder.column.removeAllViews()
            for (id in ids(position)) {
                val info = awm.getAppWidgetInfo(id) ?: continue
                val view: AppWidgetHostView = host.createView(ctx.applicationContext, id, info)
                view.setAppWidget(id, info)
                view.setOnLongClickListener { confirmRemove(position, id); true }
                val height = maxOf(info.minHeight, dp(80))
                holder.column.addView(view, LinearLayout.LayoutParams(-1, height).apply {
                    setMargins(dp(16), dp(8), dp(16), dp(8))
                })
            }
            val hint = TextView(ctx).apply {
                text = if (ids(position).isEmpty()) "Page ${position + 1}\n\nLong-press anywhere to add a widget" else ""
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                alpha = 0.6f
                setPadding(dp(24), dp(48), dp(24), dp(48))
            }
            holder.column.addView(hint, LinearLayout.LayoutParams(-1, -2))
            holder.scroll.setOnLongClickListener { showPicker(position); true }
            holder.column.setOnLongClickListener { showPicker(position); true }
            hint.setOnLongClickListener { showPicker(position); true }
        }
    }
}
