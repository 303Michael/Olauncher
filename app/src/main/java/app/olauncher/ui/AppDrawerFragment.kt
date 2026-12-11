package app.olauncher.ui

import app.olauncher.data.shortcutIdentity
import app.olauncher.data.GridStore
import androidx.core.os.bundleOf
import androidx.core.view.doOnPreDraw
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.text.Spannable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.max
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.animation.AnimationUtils
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.Recycler
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.LaunchLog
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentAppDrawerBinding
import app.olauncher.helper.deletePinnedShortcut
import app.olauncher.helper.hideKeyboard
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import app.olauncher.helper.isSystemApp
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.openSearch
import app.olauncher.helper.openUrl
import app.olauncher.helper.showKeyboard
import app.olauncher.helper.showToast
import app.olauncher.helper.uninstall

class AppDrawerFragment : BaseFragment() {
    private companion object {
        const val ZOOM_FROM = 20f // how many times full size the rows start
        const val GLIDE_MS = 45f // how quickly smooth scrubbing catches up with the finger
    }


    private lateinit var prefs: Prefs
    private lateinit var adapter: AppDrawerAdapter
    private lateinit var linearLayoutManager: GridLayoutManager
    private var searchTextView: TextView? = null
    private var cachedIsCjkKeyboard: Boolean? = null

    private var flag = Constants.FLAG_LAUNCH_APP
    private var currentAppList: List<AppModel>? = null
    private var currentPrivateSpaceApps: List<AppModel>? = null
    private var currentPrivateSpaceLocked: Boolean = true
    private var currentPrivateSpaceAvailable: Boolean = false

    private val viewModel: MainViewModel by activityViewModels()
    private var animateIn = false
    private var keepTop = false // rows added above a list that was at the top should show, not hide above it
    private var _binding: FragmentAppDrawerBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val themed = Palette.overWallpaper(requireContext(), Prefs(requireContext()).listTextColor)
        _binding = FragmentAppDrawerBinding.inflate(inflater.cloneInContext(themed), container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        arguments?.let {
            flag = it.getInt(Constants.Key.FLAG, Constants.FLAG_LAUNCH_APP)
            animateIn = it.getBoolean(Constants.Key.ANIM, false)
            it.putBoolean(Constants.Key.ANIM, false) // a rebuilt view (rotation) should not replay it
        }

        initViews()
        if (animateIn) playOpenAnimation()
        initTapPreview()
        initSearch()
        initAdapter()
        initObservers()
    }

    override fun onResume() {
        super.onResume()
        Palette.barIcons(requireActivity().window, Palette.darkText(requireContext(), prefs.listTextColor))
    }

    private fun initTapPreview() {
        if (flag != Constants.FLAG_LAUNCH_APP || !prefs.tapPreviewPending) return
        prefs.tapPreviewPending = false
        binding.tapOverlay.rects = {
            val out = mutableListOf<android.graphics.RectF>()
            val loc = IntArray(2)
            for (i in 0 until binding.recyclerView.childCount) {
                val t = binding.recyclerView.getChildAt(i).findViewById<View>(R.id.appTitle) ?: continue
                if (t.visibility != View.VISIBLE || t.width == 0) continue
                t.getLocationInWindow(loc)
                out.add(android.graphics.RectF(loc[0].toFloat(), loc[1].toFloat(), (loc[0] + t.width).toFloat(), (loc[1] + t.height).toFloat()))
            }
            out
        }
        binding.recyclerView.postDelayed({ _binding?.tapOverlay?.flash() }, 500)
    }

    private fun searchVisible() = prefs.appSearch

    // Only the rows move; the A-Z strip stays put because a finger may still be on it
    private fun playOpenAnimation() {
        val ctx = requireContext()
        val mode = prefs.listAnimation
        if (mode == 0 || ctx.isEinkDisplay() || ctx.isSystemAnimationsDisabled()) return
        prepareRows() // rise, slide and zoom all move the rows one by one
    }

    // Rise, slide and zoom bring the rows in one at a time, the top one first. Rise stacks them up from below the
    // screen; slide brings each in from the left; zoom brings each from behind the viewer, huge, to settle into its place
    private var rowsPending = false
    private val rowAnims = mutableListOf<android.animation.ValueAnimator>()

    private fun prepareRows() {
        rowsPending = true
        (binding.root as ViewGroup).clipChildren = false
        binding.listLayer.clipChildren = false
        binding.recyclerView.alpha = 0f // until the rows are there to be moved
        binding.shade.alpha = 0f
        binding.shade.animate().alpha(1f).setDuration(240L).start()
        binding.recyclerView.postDelayed({ startRows() }, 350)
    }

    private fun startRows() {
        val list = _binding?.recyclerView ?: return
        if (!rowsPending) return
        rowsPending = false
        val zoom = prefs.listAnimation == 3
        val slide = prefs.listAnimation == 2
        val side = list.width.toFloat()
        // One pace for all three, set in Settings; a line of icons moves as one
        val pace = when (prefs.listSpeed) { 0 -> 1.6f; 2 -> 0.55f; 3 -> 0.3f; else -> 1f }
        val step = if (zoom) 12L else 22L
        var line = -1
        var lastTop = Int.MIN_VALUE
        val centreX = list.width / 2f
        val centreY = list.height / 2f
        val below = list.rootView.height.toFloat()
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i)
            if (row.top != lastTop) { line++; lastTop = row.top }
            if (zoom) {
                // Growing and shrinking about the middle of the screen is what makes it read as depth
                row.pivotX = centreX - row.left
                row.pivotY = centreY - row.top
            }
            val from = below - row.top
            val anim = android.animation.ValueAnimator.ofFloat(0f, 1f)
            anim.duration = (240 * pace).toLong()
            anim.startDelay = (minOf(line * step, 330L) * pace).toLong()
            anim.interpolator = android.view.animation.DecelerateInterpolator()
            fun place(t: Float) {
                if (zoom) {
                    // Even steps in distance, not in size: scale goes as one over the distance
                    val scale = 1f / (1f / ZOOM_FROM + (1f - 1f / ZOOM_FROM) * t)
                    row.scaleX = scale
                    row.scaleY = scale
                    row.alpha = (t * 1.6f).coerceAtMost(1f)
                } else if (slide) row.translationX = -side * (1f - t)
                else row.translationY = from * (1f - t)
            }
            place(0f)
            anim.addUpdateListener { place(it.animatedValue as Float) }
            anim.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    settle(row)
                    rowAnims.remove(a)
                    if (rowAnims.isEmpty()) clipAgain()
                }
            })
            rowAnims.add(anim)
            anim.start()
        }
        list.alpha = 1f
        if (rowAnims.isEmpty()) clipAgain()
    }

    // Rows may only draw outside the list while they fly in; after that the list clips them again, or rows
    // scrolling past its top and bottom would show beyond the fade
    private fun clipAgain() {
        val b = _binding ?: return
        (b.root as ViewGroup).clipChildren = true
        b.listLayer.clipChildren = true
    }

    private fun settle(row: View) {
        row.translationX = 0f
        row.translationY = 0f
        row.scaleX = 1f
        row.scaleY = 1f
        row.alpha = 1f
        row.pivotX = row.width / 2f
        row.pivotY = row.height / 2f
    }

    // Anything that scrolls the list ends it at once, so no row is left part way
    private fun endRows() {
        rowsPending = false
        rowAnims.toList().forEach { it.end() }
        rowAnims.clear()
        clipAgain()
        _binding?.recyclerView?.alpha = 1f
    }

    // Motion blur for smooth scrubbing: stronger the faster the list goes by, gone soon after it stops
    private var blurRadius = 0f
    private var lastTarget = 0f
    private var lastMoveAt = 0L
    private val fadeBlur = object : Runnable {
        override fun run() {
            val list = _binding?.recyclerView ?: return
            setBlur(blurRadius * 0.7f)
            if (blurRadius > 0f) list.postDelayed(this, 16)
        }
    }

    private fun blurFor(target: Float, rowHeight: Int) {
        if (android.os.Build.VERSION.SDK_INT < 31 || !prefs.scrubBlur) return
        val now = android.os.SystemClock.uptimeMillis()
        val elapsed = now - lastMoveAt
        // The first move of a scrub has nothing to be measured against
        val speed = if (elapsed in 1..200) abs(target - lastTarget) * rowHeight / elapsed else 0f
        lastTarget = target
        lastMoveAt = now
        val wanted = ((speed - 1.5f) * 3.5f).coerceIn(0f, 70f)
        setBlur((blurRadius + wanted) / 2f)
        binding.recyclerView.removeCallbacks(fadeBlur)
        binding.recyclerView.postDelayed(fadeBlur, 70)
    }

    private fun setBlur(radius: Float) {
        val list = _binding?.recyclerView ?: return
        if (android.os.Build.VERSION.SDK_INT < 31) return
        blurRadius = if (radius < 1f) 0f else radius
        // Up and down only: sideways stays sharp, as with something moving past
        list.setRenderEffect(
            if (blurRadius == 0f) null
            else android.graphics.RenderEffect.createBlurEffect(0.01f, blurRadius, android.graphics.Shader.TileMode.DECAL)
        )
    }

    // Scrubbing the strip: either jump the list to the letter, or show only that letter's apps until the finger lifts
    private var scrubLetter: String? = null

    // The newest installs first, with a row at the top to get back to the full list
    private fun showRecentlyInstalled() {
        val pm = requireContext().packageManager
        val recent = adapter.appsList
            .filterIsInstance<AppModel.App>()
            .filter { it.appPackage.isNotEmpty() }
            .map { app -> app to (try { pm.getPackageInfo(app.appPackage, 0).firstInstallTime } catch (_: Exception) { 0L }) }
            .sortedByDescending { it.second }
            .take(20)
            .map { it.first }
        val items = mutableListOf<AppModel>(AppModel.ActionRow("all", getString(R.string.recent_back)))
        items.addAll(recent)
        adapter.showPlain(items)
        binding.recyclerView.scrollToPosition(0)
    }

    // Section letter -> list position, worked out once per list change: it is read on every scroll frame,
    // every scrub move and every frame of a scrubber look
    private var realPositions: Map<String, Int> = emptyMap()
    private var cachedPositions: Map<String, Int> = emptyMap()
    private fun letterPositions() = cachedPositions

    // The dial closes its scale with a Z even when no app starts with one; it takes you to the group after the letters
    private fun refreshPositions() {
        val real = adapter.letterPositions()
        realPositions = real
        cachedPositions = if (prefs.scrubberLook != ScrubberLooks.DIAL || "Z" in real || "•" !in real) real
        else LinkedHashMap<String, Int>().also { out ->
            for ((k, v) in real) {
                if (k == "•") out["Z"] = v
                out[k] = v
            }
        }
    }

    private fun scrollToLetter(letter: String) {
        endRows()
        val letter = if (letter == "Z" && "Z" !in realPositions) "•" else letter
        if (prefs.scrubMode == 1) {
            scrubLetter = letter
            adapter.showOnlyLetter(letter)
            binding.recyclerView.scrollToPosition(0)
        } else if (prefs.scrubMode == 0) {
            letterPositions()[letter]?.let { linearLayoutManager.scrollToPositionWithOffset(it, 0) }
        }
    }

    // Smooth scrubbing: [within] is how far the finger is through this letter's stretch of the scrubber,
    // and the list is that far from this letter's header to the next one's
    private fun scrollWithin(letter: String, within: Float) {
        if (prefs.scrubMode != 2) return
        val positions = letterPositions()
        val start = positions[letter] ?: return
        val end = positions.values.firstOrNull { it > start } ?: (adapter.itemCount - 1)
        val target = start + within * (end - start)
        if (!gliding) {
            shownTarget = listPlace()
            glideAt = android.os.SystemClock.uptimeMillis()
            gliding = true
            binding.recyclerView.postOnAnimation(glide)
        }
        wantedTarget = target
        blurFor(target, rowHeight(target.toInt()))
    }

    // A letter's stretch of the scrubber is a few millimetres and can stand for a screenful of apps, so the list
    // would magnify every tremor of the finger into a jerk. It glides after where the finger points instead.
    private var wantedTarget = 0f
    private var shownTarget = 0f
    private var glideAt = 0L
    private var gliding = false
    private val glide = object : Runnable {
        override fun run() {
            val list = _binding?.recyclerView ?: run { gliding = false; return }
            val now = android.os.SystemClock.uptimeMillis()
            val gap = wantedTarget - shownTarget
            shownTarget += gap * (1f - kotlin.math.exp(-(now - glideAt) / GLIDE_MS))
            glideAt = now
            if (abs(wantedTarget - shownTarget) < 0.002f) shownTarget = wantedTarget
            val position = shownTarget.toInt()
            linearLayoutManager.scrollToPositionWithOffset(position, -((shownTarget - position) * rowHeight(position)).toInt())
            if (shownTarget != wantedTarget) list.postOnAnimation(this) else gliding = false
        }
    }

    private fun stopGlide() {
        _binding?.recyclerView?.removeCallbacks(glide)
        gliding = false
    }

    // A row above the screen is not laid out yet when the list is scrubbed upwards; guessing it is as tall as an app
    // row put the list off by the difference for a frame at every letter header. Each kind of row's height is
    // remembered instead.
    private val heightOfType = android.util.SparseIntArray()
    private fun rowHeight(position: Int): Int {
        val type = adapter.getItemViewType(position)
        linearLayoutManager.findViewByPosition(position)?.height?.takeIf { it > 0 }?.let {
            heightOfType.put(type, it)
            return it
        }
        val list = binding.recyclerView
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            val at = list.getChildAdapterPosition(child)
            if (at != RecyclerView.NO_POSITION && child.height > 0) heightOfType.put(adapter.getItemViewType(at), child.height)
        }
        return heightOfType.get(type, 0).takeIf { it > 0 } ?: list.getChildAt(list.childCount / 2)?.height ?: 0
    }

    // Where the list is now, in rows: the first row's position plus how far it has gone off the top
    private fun listPlace(): Float {
        val first = linearLayoutManager.findFirstVisibleItemPosition()
        val view = linearLayoutManager.findViewByPosition(first) ?: return max(0, first).toFloat()
        return first + if (view.height > 0) (-view.top).toFloat() / view.height else 0f
    }

    private fun endScrub() {
        setBlur(0f)
        lastMoveAt = 0L
        val letter = scrubLetter ?: return
        scrubLetter = null
        // Scroll only after the full list is on screen, and make sure the rows below get laid out
        adapter.showAll {
            val b = _binding ?: return@showAll
            letterPositions()[letter]?.let { linearLayoutManager.scrollToPositionWithOffset(it, 0) }
            b.recyclerView.post { _binding?.recyclerView?.let { it.requestLayout(); it.invalidate() } }
        }
    }

    private fun initViews() {
        binding.searchRow.visibility = if (searchVisible()) View.VISIBLE else View.GONE
        binding.bottomSpace.visibility = if (searchVisible()) View.VISIBLE else View.GONE
        if (flag == Constants.FLAG_HIDDEN_APPS)
            binding.search.queryHint = getString(R.string.hidden_apps)
        else if (flag == Constants.FLAG_SET_SWIPE_LEFT_APP || flag == Constants.FLAG_SET_SWIPE_RIGHT_APP)
            binding.search.queryHint = "Please select an app"
        Fonts.applyImported(prefs, binding.search)
        try {
            searchTextView = binding.search.findViewById(R.id.search_src_text)
            searchTextView?.gravity = prefs.appLabelAlignment
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun initSearch() {
        binding.search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                if (query?.startsWith("!") == true)
                    requireContext().openUrl(Constants.URL_DUCK_SEARCH + query.replace(" ", "%20"))
                else if (adapter.itemCount == 0)
                    requireContext().openSearch(query?.trim())
                else
                    adapter.launchFirstInList()
                return true
            }

            override fun onQueryTextChange(newText: String): Boolean {
                try {
                    adapter.allowAutoLaunch = !isSearchComposing()
                    adapter.filter.filter(newText)
                    return true
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                return false
            }
        })
    }

    private fun isSearchComposing(): Boolean {
        val text = searchTextView?.text
        if (text !is Spannable) return false
        val start = BaseInputConnection.getComposingSpanStart(text)
        val end = BaseInputConnection.getComposingSpanEnd(text)
        if (start !in 0 until end) return false
        return isCjkKeyboard()
    }

    private fun isCjkKeyboard(): Boolean {
        cachedIsCjkKeyboard?.let { return it }
        val result = try {
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            val subtype = imm.currentInputMethodSubtype
            val language = when {
                subtype == null -> ""
                subtype.languageTag.isNotEmpty() -> subtype.languageTag // e.g. "zh-CN", "ja-JP", "en-US"
                else -> subtype.locale // deprecated fallback, e.g. "zh_CN"
            }
            language.startsWith("zh") || language.startsWith("ja") || language.startsWith("ko")
        } catch (e: Exception) {
            false
        }
        cachedIsCjkKeyboard = result
        return result
    }

    private fun canPlace() = flag == Constants.FLAG_LAUNCH_APP

    private fun toHome(app: AppModel) {
        viewModel.placeApp = app
        viewModel.placeWidget = null
        findNavController().popBackStack(R.id.mainFragment, false)
    }

    // Held an app: its own shortcuts first, then what the launcher can do with it
    private fun showAppMenu(app: AppModel) {
        val ctx = requireContext()
        binding.search.hideKeyboard()
        val shortcut = app is AppModel.PinnedShortcut
        val widgets = if (app is AppModel.App && canPlace()) AppMenus.widgetsOf(ctx, app.appPackage, app.user) else emptyList()

        val place = mutableListOf<MenuItem>()
        if (canPlace()) place += MenuItem(getString(R.string.menu_add_home)) { toHome(app) }
        if (widgets.isNotEmpty()) place += MenuItem(getString(R.string.grid_widgets)) {
            WidgetPicker(ctx, prefs).show(app.appLabel, widgets) {
                viewModel.placeWidget = it
                viewModel.placeApp = null
                findNavController().popBackStack(R.id.mainFragment, false)
            }
        }

        val manage = mutableListOf<MenuItem>()
        if (flag != Constants.FLAG_HIDDEN_APPS) {
            val key = LaunchLog.keyOf(app)
            val marked = key in prefs.favoriteApps
            place += MenuItem(getString(if (marked) R.string.favorite_remove else R.string.favorite_add)) { toggleFavorite(app) }
            // An app can head the list as a suggestion without being a favorite
            if (!marked && flag == Constants.FLAG_LAUNCH_APP &&
                topApps(ctx.applicationContext, adapter.appsList).any { LaunchLog.keyOf(it) == key }
            ) place += MenuItem(getString(R.string.suggestion_exclude)) {
                prefs.excludedSuggestions = prefs.excludedSuggestions + key
                viewModel.getAppList()
            }
        }
        if (flag != Constants.FLAG_HIDDEN_APPS) manage += MenuItem(getString(R.string.rename)) {
            AppMenus.rename(ctx, app.appLabel) { name -> rename(app, name) }
        }
        if (!shortcut) manage += MenuItem(
            getString(if (flag == Constants.FLAG_HIDDEN_APPS) R.string.adapter_show else R.string.adapter_hide)
        ) { toggleHidden(app) }
        manage += MenuItem(getString(R.string.menu_app_info)) {
            openAppInfo(requireContext(), app.user, app.appPackage)
            findNavController().popBackStack(R.id.mainFragment, false)
        }

        val remove = mutableListOf<MenuItem>()
        if (shortcut) remove += MenuItem(getString(R.string.remove), danger = true) { delete(app) }
        else if (!ctx.isSystemApp(app.appPackage, app.user))
            remove += MenuItem(getString(R.string.delete), danger = true) { delete(app) }

        val sheet = Sheet(ctx)
        sheet.header(app.appLabel, AppIcons.load(ctx, app))
        sheet.menu(if (shortcut) emptyList() else AppMenus.shortcuts(ctx, app.appPackage, app.user), place, manage, remove)
        sheet.show()
    }

    private fun delete(appModel: AppModel) {
        when (appModel) {
            is AppModel.PrivateSpaceHeader, is AppModel.LetterHeader, is AppModel.ActionRow -> {}
            is AppModel.PinnedShortcut -> {
                val identity = shortcutIdentity(appModel.appPackage, appModel.shortcutId, appModel.user.toString())
                val onHome = GridStore(prefs).let { st -> st.items + st.dock }
                    .any { it.type == "shortcut" && it.pkg == appModel.appPackage && it.shortcutId == appModel.shortcutId }
                prefs.shortcutsInList = prefs.shortcutsInList - identity
                if (!onHome && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                    requireContext().deletePinnedShortcut(
                        packageName = appModel.appPackage,
                        shortcutIdToDelete = appModel.shortcutId,
                        user = appModel.user,
                    )
                }
            }

            is AppModel.App -> {
                if (appModel.user != Process.myUserHandle())
                    openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                else requireContext().uninstall(appModel.appPackage)
            }
        }
        viewModel.getAppList()
    }

    private fun toggleHidden(appModel: AppModel) {
        // Hiding goes by app and profile, so every entry of that app goes, here and wherever it was listed twice
        val key = appModel.appPackage + "|" + appModel.user.toString()
        val newSet = prefs.hiddenApps
        if (flag == Constants.FLAG_HIDDEN_APPS) newSet.remove(key) else newSet.add(key)
        prefs.hiddenApps = newSet

        // Show it at once with a new list; the one the adapter holds is never changed in place
        fun isIt(a: AppModel) = a is AppModel.App && a.appPackage + "|" + a.user.toString() == key
        if (flag == Constants.FLAG_HIDDEN_APPS)
            adapter.setAppList(adapter.appsList.filter { it.appPackage.isNotEmpty() && !isIt(it) }.toMutableList())
        else {
            currentAppList = currentAppList?.filterNot { isIt(it) }
            updateCombinedAppList()
        }
        if (newSet.isEmpty())
            closeDrawer()
        if (prefs.firstHide) {
            binding.search.hideKeyboard()
            prefs.firstHide = false
            viewModel.showDialog.postValue(Constants.Dialog.HIDDEN)
        }
        viewModel.getAppList()
        viewModel.getHiddenApps()
    }

    // An empty name, or the entry's own, takes the rename away
    private fun rename(appModel: AppModel, label: String) {
        when (appModel) {
            is AppModel.PinnedShortcut -> prefs.setRenameLabel(appModel.identity, appModel.shortcutId, label)
            is AppModel.App -> {
                val own = ownLabel(appModel)
                prefs.setRenameLabel(
                    prefs.appRenameKey(appModel.appPackage, appModel.activityClassName, appModel.user.toString()),
                    appModel.appPackage, if (label == own) "" else label,
                )
            }
            else -> return
        }
        viewModel.getAppList()
    }

    private fun ownLabel(app: AppModel.App): String = try {
        requireContext().getSystemService(android.content.pm.LauncherApps::class.java)
            .getActivityList(app.appPackage, app.user)
            .firstOrNull { it.componentName.className == app.activityClassName }?.label?.toString().orEmpty()
    } catch (_: Exception) {
        ""
    }

    // The apps come in A-Z order, and sorting keeps that order between equals
    private fun sortFavorites(context: Context, favorites: List<AppModel>): List<AppModel> = when (prefs.favoriteSort) {
        1 -> LaunchLog.history(context).groupingBy { it }.eachCount().let { count ->
            favorites.sortedByDescending { count[LaunchLog.keyOf(it)] ?: 0 }
        }
        2 -> LaunchLog.history(context).let { history ->
            favorites.sortedByDescending { history.lastIndexOf(LaunchLog.keyOf(it)) }
        }
        3 -> prefs.favoriteOrder.let { order -> favorites.sortedBy { order.indexOf(LaunchLog.keyOf(it)) } }
        else -> favorites
    }

    // Favorites first, sorted as chosen, then the suggested ones; the list doesn't mark which is which
    private fun topApps(context: Context, apps: List<AppModel>): List<AppModel> {
        val real = apps.takeWhile { it !is AppModel.PrivateSpaceHeader }.filter { it.appPackage.isNotEmpty() }
        val marked = prefs.favoriteApps
        val favorites = real.filter { LaunchLog.keyOf(it) in marked }
        val byKey = real.associateBy { LaunchLog.keyOf(it) }
        // What is already on the home screen needs no suggesting
        val excluded = prefs.excludedSuggestions + GridStore.appsOnHome(context, prefs).keys
        val suggested = LaunchLog.ranked(context)
            .filter { it !in marked && it !in excluded }
            .mapNotNull { byKey[it] }
            .take(prefs.suggestedShown)
        return sortFavorites(context, favorites) + suggested
    }

    private fun toggleFavorite(app: AppModel) {
        val key = LaunchLog.keyOf(app)
        val marked = prefs.favoriteApps
        prefs.favoriteApps = if (key in marked) marked - key else marked + key
        prefs.favoriteOrder = if (key in marked) prefs.favoriteOrder - key else prefs.favoriteOrder - key + key
        viewModel.getAppList()
    }

    // Icon only fills each row with icons, up to where the scrub area starts; every other row is one wide.
    // Sets the list's side padding to match, and returns the number of columns
    private fun iconColumns(): Int {
        if (prefs.drawerDisplay != 2) return 1
        val density = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels.toFloat()
        val (areaLeft, areaRight) = WaveSideBar.areaEdges(screenW, prefs.scrubberX, prefs.scrubberPadDp, density)
        val onRight = prefs.scrubberX < 0f || prefs.scrubberX * screenW > screenW / 2f
        val gap = if (prefs.listSpacing >= 0) prefs.listSpacing * density else resources.getDimension(R.dimen.app_padding_vertical)
        val cell = 36f * density + 2f * gap
        val room = if (onRight) areaLeft else screenW - areaRight
        binding.recyclerView.setPadding(
            if (onRight) 0 else areaRight.toInt(), 0, if (onRight) (screenW - areaLeft).toInt() else 0, 0,
        )
        return (room / cell).toInt().coerceAtLeast(1)
    }

    private fun initAdapter() {
        adapter = AppDrawerAdapter(
            flag,
            prefs.appLabelAlignment,
            minTapWidthDp = prefs.tapMinWidthDp,
            displayMode = prefs.drawerDisplay,
            navScalePct = prefs.fontScaleNav,
            listScalePct = prefs.fontScaleList,
            spacingDp = prefs.listSpacing,
            appToHomeListener = if (canPlace()) { app -> toHome(app) } else null,
            appClickListener = { appModel ->
                viewModel.selectedApp(appModel, flag)
                if (flag == Constants.FLAG_LAUNCH_APP || flag == Constants.FLAG_HIDDEN_APPS)
                    findNavController().popBackStack(R.id.mainFragment, false)
                else
                    closeDrawer()
            },
            appMenuListener = { app -> showAppMenu(app) },
            privateSpaceToggleListener = {
                viewModel.togglePrivateSpaceLock()
            },
            privateSpaceSettingsListener = {
                viewModel.openPrivateSpaceSettings()
                findNavController().popBackStack(R.id.mainFragment, false)
            }
        )

        linearLayoutManager = object : GridLayoutManager(requireContext(), iconColumns()) {
            override fun scrollVerticallyBy(
                dx: Int,
                recycler: Recycler,
                state: RecyclerView.State,
            ): Int {
                val scrollRange = super.scrollVerticallyBy(dx, recycler, state)
                val overScroll = dx - scrollRange
                if (overScroll < -10 && binding.recyclerView.scrollState == RecyclerView.SCROLL_STATE_DRAGGING)
                    closeDrawer()
                return scrollRange
            }
        }

        linearLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) =
                if (linearLayoutManager.spanCount > 1 && adapter.currentList.getOrNull(position) is AppModel.App) 1 else linearLayoutManager.spanCount
        }
        binding.recyclerView.layoutManager = linearLayoutManager
        // Let the last letters scroll up to the top of the screen, as Niagara does. This also keeps the list
        // where it is when a letter-only scrub ends and the full list returns.
        // (Done as space after the last row, not as padding: padding would move the fading edge up the screen.)
        if (flag != Constants.FLAG_HIDDEN_APPS) {
            val extra = (resources.displayMetrics.heightPixels * 0.55f).toInt()
            binding.recyclerView.addItemDecoration(object : androidx.recyclerview.widget.RecyclerView.ItemDecoration() {
                override fun getItemOffsets(
                    outRect: android.graphics.Rect, view: View,
                    parent: androidx.recyclerview.widget.RecyclerView, state: androidx.recyclerview.widget.RecyclerView.State,
                ) {
                    if (parent.getChildAdapterPosition(view) == state.itemCount - 1) outRect.bottom = extra
                }
            })
        }
        viewModel.scrubTarget = binding.waveSideBar
        binding.waveSideBar.topPercent = prefs.scrubberTop
        binding.waveSideBar.bottomPercent = prefs.scrubberBottom
        binding.waveSideBar.xFraction = prefs.scrubberX
        binding.waveSideBar.areaPadDp = prefs.scrubberPadDp
        binding.waveSideBar.onPlaceChanged = {
            prefs.scrubberTop = binding.waveSideBar.topPercent
            prefs.scrubberBottom = binding.waveSideBar.bottomPercent
            prefs.scrubberX = binding.waveSideBar.xFraction
            prefs.scrubberPadDp = binding.waveSideBar.areaPadDp
            // The icon grid stops where the scrub area starts, so it follows the scrubber
            if (prefs.drawerDisplay == 2) linearLayoutManager.spanCount = iconColumns()
        }
        // Back leaves edit mode before it closes the list
        val endEditing = object : androidx.activity.OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { _binding?.waveSideBar?.finishEditing() }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, endEditing)
        binding.waveSideBar.onEditing = { endEditing.isEnabled = it }
        binding.recyclerView.addOnItemTouchListener(scrubAreaListener())
        binding.waveSideBar.onLetterSelected = { letter ->
            scrollToLetter(letter)
        }
        binding.waveSideBar.onScrubMoved = { letter, within -> scrollWithin(letter, within) }
        binding.waveSideBar.onScrubEnd = { endScrub() }
        binding.waveSideBar.appUnder = { letter ->
            letterPositions()[letter]?.let { adapter.fullListItem(it + 1)?.appLabel }
        }
        // Still holding the swipe that opened this list: a quick flick has already lifted and gets none of it
        if (flag == Constants.FLAG_LAUNCH_APP && viewModel.scrubActive && viewModel.swipeScrub) {
            viewModel.swipeScrub = false
            binding.waveSideBar.beginSwipe(viewModel.scrubRawY)
        }
        adapter.labelContext = requireContext().applicationContext
        val appContext = requireContext().applicationContext
        val suggestedLabel = getString(R.string.suggested_marker) // read here: the list is filtered off the main thread
        adapter.topApps = { apps ->
            val top = topApps(appContext, apps)
            // A small heading where the favorites end and the suggestions begin
            val marked = prefs.favoriteApps
            val firstSuggested = top.indexOfFirst { LaunchLog.keyOf(it) !in marked }
            if (firstSuggested > 0) top.toMutableList().also { it.add(firstSuggested, AppModel.LetterHeader("", suggestedLabel)) }
            else top
        }
        adapter.onAction = { action ->
            when (action) {
                "settings" -> try {
                    findNavController().navigate(R.id.action_appListFragment_to_settingsFragment2)
                } catch (_: Exception) {}
                "recent" -> showRecentlyInstalled()
                "hidden" -> if (prefs.hiddenApps.isEmpty()) {
                    requireContext().showToast(getString(R.string.no_hidden_apps))
                } else {
                    viewModel.getHiddenApps()
                    try {
                        findNavController().navigate(
                            R.id.action_appListFragment_to_hidden,
                            bundleOf(Constants.Key.FLAG to Constants.FLAG_HIDDEN_APPS)
                        )
                    } catch (_: Exception) {}
                }
                "all" -> adapter.filter.filter(null)
            }
        }
        adapter.onListChanged = {
            // The list can finish committing after the drawer was closed
            _binding?.let { b ->
                if (keepTop) {
                    keepTop = false
                    linearLayoutManager.scrollToPositionWithOffset(0, 0)
                }
                refreshPositions()
                val positions = letterPositions()
                b.waveSideBar.letters = positions.keys.toList()
                b.waveSideBar.visibility = if (positions.isEmpty()) View.GONE else View.VISIBLE
                if (rowsPending && positions.isNotEmpty()) b.recyclerView.doOnPreDraw { startRows() }
            }
        }
        binding.recyclerView.adapter = adapter
        // The end-of-list space belongs to whichever row is last, so recompute it when rows are added or removed;
        // otherwise a row that stops being last keeps its extra space (a big gap in the middle of the list).
        adapter.registerAdapterDataObserver(object : androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
            private fun refresh() { _binding?.recyclerView?.post { _binding?.recyclerView?.invalidateItemDecorations() } }
            override fun onChanged() = refresh()
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = refresh()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = refresh()
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = refresh()
        })
        binding.recyclerView.addOnScrollListener(getRecyclerViewOnScrollListener())
        binding.recyclerView.itemAnimator = null
        if (requireContext().isEinkDisplay())
            binding.recyclerView.overScrollMode = View.OVER_SCROLL_NEVER
        else if (requireContext().isSystemAnimationsDisabled().not() && prefs.listAnimation == 0)
            binding.recyclerView.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(requireContext(), R.anim.layout_anim_from_bottom)
    }

    private fun initObservers() {
        if (flag == Constants.FLAG_HIDDEN_APPS) {
            viewModel.hiddenApps.observe(viewLifecycleOwner) {
                it?.let {
                    adapter.setAppList(it.toMutableList())
                }
            }
        } else {
            // Build the list once from what is already known; the observers then deliver those same values
            // as the view starts, and each is let through only if it brings something new
            currentAppList = viewModel.appList.value
            if (flag == Constants.FLAG_LAUNCH_APP) {
                viewModel.privateSpaceAvailable.value?.let { currentPrivateSpaceAvailable = it }
                viewModel.privateSpaceLocked.value?.let { currentPrivateSpaceLocked = it }
                currentPrivateSpaceApps = viewModel.privateSpaceApps.value
            }
            updateCombinedAppList()
            viewModel.appList.observe(viewLifecycleOwner) {
                currentAppList = it
                updateCombinedAppList()
            }
            if (flag == Constants.FLAG_LAUNCH_APP) {
                viewModel.privateSpaceAvailable.observe(viewLifecycleOwner) {
                    currentPrivateSpaceAvailable = it
                    updateCombinedAppList()
                }
                viewModel.privateSpaceLocked.observe(viewLifecycleOwner) {
                    currentPrivateSpaceLocked = it
                    updateCombinedAppList()
                }
                viewModel.privateSpaceApps.observe(viewLifecycleOwner) {
                    currentPrivateSpaceApps = it
                    updateCombinedAppList()
                }
            }
        }
    }

    // What the list on screen was built from, to skip rebuilding it from the same things
    private var builtFrom: List<Any?>? = null
    private var combinePosted = false
    private val combineLater = Runnable { combinePosted = false; combineNow() }

    private fun updateCombinedAppList() {
        // Once a list shows, updates that come together (the private space sends three) make one rebuild.
        // Before that, build at once: the list must be there for the first frame of the open animation.
        if (adapter.currentList.isEmpty()) combineNow()
        else if (!combinePosted) {
            combinePosted = true
            binding.recyclerView.post(combineLater)
        }
    }

    private fun combineNow() {
        if (_binding == null) return
        val apps = currentAppList ?: return
        val showPrivate = flag == Constants.FLAG_LAUNCH_APP && currentPrivateSpaceAvailable
        val inputs = listOf(apps, showPrivate, showPrivate && currentPrivateSpaceLocked,
            if (showPrivate && !currentPrivateSpaceLocked) currentPrivateSpaceApps else null)
        val last = builtFrom
        if (last != null && last.size == inputs.size && last.indices.all { last[it] === inputs[it] || (last[it] is Boolean && last[it] == inputs[it]) }) return
        builtFrom = inputs
        val combined = apps.toMutableList()

        if (flag == Constants.FLAG_LAUNCH_APP && currentPrivateSpaceAvailable) {
            combined.add(AppModel.PrivateSpaceHeader(isLocked = currentPrivateSpaceLocked))
            if (!currentPrivateSpaceLocked) {
                currentPrivateSpaceApps?.let { combined.addAll(it) }
            }
        }

        keepTop = binding.recyclerView.childCount > 0 && !binding.recyclerView.canScrollVertically(-1)
        // Without a search, the filter would only make the same list again, off the main thread, and submit it twice
        val query = binding.search.query
        if (query.isNullOrBlank()) adapter.setAppList(combined)
        else {
            adapter.setAppList(combined, show = false)
            adapter.filter.filter(query)
        }
    }

    // A vertical drag that starts in the scrub area goes to the scrubber instead of scrolling the list.
    // Taps and long presses there still reach the app under the finger.
    private fun scrubAreaListener() = object : RecyclerView.SimpleOnItemTouchListener() {
        private var downX = 0f
        private var downY = 0f
        private var possible = false

        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            val bar = _binding?.waveSideBar ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    possible = bar.inScrubArea(e.rawX, e.rawY)
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> possible = false
                MotionEvent.ACTION_MOVE -> if (possible) {
                    val dx = abs(e.rawX - downX)
                    val dy = abs(e.rawY - downY)
                    val slop = ViewConfiguration.get(rv.context).scaledTouchSlop
                    if (dy > slop && dy > dx) {
                        possible = false
                        bar.beginDrag(downY)
                        bar.forwardScrub(e.actionMasked, e.rawX, e.rawY)
                        return true
                    } else if (dx > slop) possible = false
                }
            }
            return false
        }

        override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
            _binding?.waveSideBar?.forwardScrub(e.actionMasked, e.rawX, e.rawY)
        }
    }

    private fun getRecyclerViewOnScrollListener(): RecyclerView.OnScrollListener {
        return object : RecyclerView.OnScrollListener() {

            var onTop = false

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val first = linearLayoutManager.findFirstVisibleItemPosition()
                val passed = letterPositions().values.count { it <= first }
                _binding?.waveSideBar?.listLetter = max(0, passed - 1)
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)
                when (newState) {

                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        endRows()
                        stopGlide()
                        onTop = !recyclerView.canScrollVertically(-1)
                        if (onTop)
                            _binding?.search?.hideKeyboard()
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> {
                        // Can arrive late, as the list is taken down after a fling
                        val search = _binding?.search ?: return
                        if (!recyclerView.canScrollVertically(1))
                            search.hideKeyboard()
                        else if (!recyclerView.canScrollVertically(-1))
                            if (!onTop && isRemoving.not())
                                if (searchVisible()) search.showKeyboard(prefs.autoShowKeyboard)
                    }
                }
            }
        }
    }

    // Pops only the drawer. A plain popBackStack() from a late overscroll frame could pop the
    // home screen too, leaving a drawer that auto-launch and back can't close (#766)
    private fun closeDrawer() = findNavController().popBackStack(R.id.appListFragment, true)

    override fun onStart() {
        super.onStart()
        cachedIsCjkKeyboard = null
        if (searchVisible()) binding.search.showKeyboard(prefs.autoShowKeyboard)
    }

    override fun onStop() {
        binding.search.hideKeyboard()
        super.onStop()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        endRows()
        stopGlide()
        setBlur(0f)
        if (viewModel.scrubTarget === _binding?.waveSideBar) viewModel.scrubTarget = null
        if (::adapter.isInitialized) adapter.onListChanged = null
        searchTextView = null
        _binding = null
    }
}
