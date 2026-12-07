package app.olauncher.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.text.Spannable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.Recycler
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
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

    private lateinit var prefs: Prefs
    private lateinit var adapter: AppDrawerAdapter
    private lateinit var linearLayoutManager: LinearLayoutManager
    private var searchTextView: TextView? = null
    private var cachedIsCjkKeyboard: Boolean? = null

    private var flag = Constants.FLAG_LAUNCH_APP
    private var currentAppList: List<AppModel>? = null
    private var currentPrivateSpaceApps: List<AppModel>? = null
    private var currentPrivateSpaceLocked: Boolean = true
    private var currentPrivateSpaceAvailable: Boolean = false

    private val viewModel: MainViewModel by activityViewModels()
    private var pendingLetter: String? = null
    private var animateIn = false
    private var openAnimator: android.animation.Animator? = null
    private var _binding: FragmentAppDrawerBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAppDrawerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        arguments?.let {
            flag = it.getInt(Constants.Key.FLAG, Constants.FLAG_LAUNCH_APP)
            pendingLetter = it.getString(Constants.Key.LETTER)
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

    // Only the list layer moves; the A-Z strip stays put because a finger may still be on it
    private fun playOpenAnimation() {
        val ctx = requireContext()
        val mode = prefs.listAnimation
        if (mode == 0 || ctx.isEinkDisplay() || ctx.isSystemAnimationsDisabled()) return
        val layer = binding.listLayer
        val dur = 220L
        layer.visibility = View.INVISIBLE
        layer.post {
            if (_binding == null) return@post
            layer.visibility = View.VISIBLE
            val w = layer.width.toFloat()
            val h = layer.height.toFloat()
            val ox = viewModel.openOriginX.takeIf { it >= 0 } ?: (w / 2f)
            val oy = viewModel.openOriginY.takeIf { it >= 0 } ?: h
            val anim: android.animation.Animator = when (mode) {
                1 -> android.view.ViewAnimationUtils.createCircularReveal(
                    layer, ox.toInt().coerceIn(0, w.toInt()), oy.toInt().coerceIn(0, h.toInt()), 0f,
                    kotlin.math.hypot(maxOf(ox, w - ox), maxOf(oy, h - oy)),
                )
                2 -> {
                    layer.translationX = w
                    android.animation.ObjectAnimator.ofFloat(layer, View.TRANSLATION_X, w, 0f)
                }
                else -> {
                    layer.alpha = 0f; layer.scaleX = 0.94f; layer.scaleY = 0.94f
                    android.animation.AnimatorSet().apply {
                        playTogether(
                            android.animation.ObjectAnimator.ofFloat(layer, View.ALPHA, 0f, 1f),
                            android.animation.ObjectAnimator.ofFloat(layer, View.SCALE_X, 0.94f, 1f),
                            android.animation.ObjectAnimator.ofFloat(layer, View.SCALE_Y, 0.94f, 1f),
                        )
                    }
                }
            }
            anim.duration = dur
            anim.interpolator = android.view.animation.DecelerateInterpolator()
            anim.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    layer.translationX = 0f; layer.alpha = 1f; layer.scaleX = 1f; layer.scaleY = 1f
                }
            })
            openAnimator = anim
            anim.start()
        }
    }

    // Scrubbing the strip: jump to within two screens of the letter, then glide the rest
    private fun scrollToLetter(pos: Int) {
        if (!prefs.smoothStripScroll) {
            linearLayoutManager.scrollToPositionWithOffset(pos, 0)
            return
        }
        val first = linearLayoutManager.findFirstVisibleItemPosition()
        val last = linearLayoutManager.findLastVisibleItemPosition()
        if (first < 0 || last < first) {
            linearLayoutManager.scrollToPositionWithOffset(pos, 0)
            return
        }
        val reach = (last - first + 1) * 2
        if (pos - first > reach) linearLayoutManager.scrollToPositionWithOffset(pos - reach, 0)
        else if (first - pos > reach) linearLayoutManager.scrollToPositionWithOffset(pos + reach, 0)
        val scroller = object : androidx.recyclerview.widget.LinearSmoothScroller(requireContext()) {
            override fun getVerticalSnapPreference() = SNAP_TO_START
            override fun calculateSpeedPerPixel(dm: android.util.DisplayMetrics) = 8f / dm.densityDpi
        }
        scroller.targetPosition = pos
        linearLayoutManager.startSmoothScroll(scroller)
    }

    private fun initViews() {
        binding.searchRow.visibility = if (searchVisible()) View.VISIBLE else View.GONE
        binding.bottomSpace.visibility = if (searchVisible()) View.VISIBLE else View.GONE
        if (flag == Constants.FLAG_HIDDEN_APPS)
            binding.search.queryHint = getString(R.string.hidden_apps)
        else if (flag == Constants.FLAG_SET_SWIPE_LEFT_APP || flag == Constants.FLAG_SET_SWIPE_RIGHT_APP)
            binding.search.queryHint = "Please select an app"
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

    private fun showWidgetsFor(app: AppModel) {
        val ctx = requireContext()
        val awm = android.appwidget.AppWidgetManager.getInstance(ctx)
        val providers = awm.getInstalledProvidersForPackage(app.appPackage, app.user)
            .filter { it.widgetCategory and android.appwidget.AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
        if (providers.isEmpty()) {
            ctx.showToast(getString(R.string.grid_no_widgets))
            return
        }
        val pm = ctx.packageManager
        androidx.appcompat.app.AlertDialog.Builder(ctx)
            .setTitle(app.appLabel)
            .setItems(providers.map { it.loadLabel(pm).toString() }.toTypedArray()) { _, which ->
                viewModel.placeWidget = providers[which]
                viewModel.placeApp = null
                findNavController().popBackStack(R.id.mainFragment, false)
            }.show()
    }

    private fun initAdapter() {
        adapter = AppDrawerAdapter(
            flag,
            prefs.appLabelAlignment,
            minTapWidthDp = prefs.tapMinWidthDp,
            displayMode = prefs.drawerDisplay,
            navScalePct = prefs.fontScaleNav,
            listScalePct = prefs.fontScaleList,
            appToHomeListener = if (canPlace()) { app ->
                viewModel.placeApp = app
                viewModel.placeWidget = null
                findNavController().popBackStack(R.id.mainFragment, false)
            } else null,
            appWidgetsListener = if (canPlace()) { app -> showWidgetsFor(app) } else null,
            appClickListener = { appModel ->
                viewModel.selectedApp(appModel, flag)
                if (flag == Constants.FLAG_LAUNCH_APP || flag == Constants.FLAG_HIDDEN_APPS)
                    findNavController().popBackStack(R.id.mainFragment, false)
                else
                    closeDrawer()
            },
            appInfoListener = {
                openAppInfo(
                    requireContext(),
                    it.user,
                    it.appPackage
                )
                findNavController().popBackStack(R.id.mainFragment, false)
            },
            appDeleteListener = { appModel ->
                when (appModel) {
                    is AppModel.PrivateSpaceHeader, is AppModel.LetterHeader -> {}
                    is AppModel.PinnedShortcut ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                            requireContext().deletePinnedShortcut(
                                packageName = appModel.appPackage,
                                shortcutIdToDelete = appModel.shortcutId,
                                user = appModel.user,
                            )
                        }

                    is AppModel.App -> {
                        if (appModel.user != Process.myUserHandle()) {
                            openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                        } else if (requireContext().isSystemApp(appModel.appPackage, appModel.user)) {
                            requireContext().showToast(getString(R.string.system_app_cannot_delete))
                            openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                        } else {
                            requireContext().uninstall(appModel.appPackage)
                        }
                    }
                }
                viewModel.getAppList()
            },
            appHideListener = { appModel, position ->
                if (appModel is AppModel.PinnedShortcut) {
                    requireContext().showToast("Hiding pinned shortcuts is not supported")
                    return@AppDrawerAdapter
                }
                adapter.appFilteredList.removeAt(position)
                adapter.notifyItemRemoved(position)
                adapter.appsList.remove(appModel)

                val newSet = mutableSetOf<String>()
                newSet.addAll(prefs.hiddenApps)
                if (flag == Constants.FLAG_HIDDEN_APPS)
                    newSet.remove(appModel.appPackage + "|" + appModel.user.toString())
                else
                    newSet.add(appModel.appPackage + "|" + appModel.user.toString())

                prefs.hiddenApps = newSet
                if (newSet.isEmpty())
                    closeDrawer()
                if (prefs.firstHide) {
                    binding.search.hideKeyboard()
                    prefs.firstHide = false
                    viewModel.showDialog.postValue(Constants.Dialog.HIDDEN)
                    findNavController().navigate(R.id.action_appListFragment_to_settingsFragment2)
                }
                viewModel.getAppList()
                viewModel.getHiddenApps()
            },
            appRenameListener = { appModel, renameLabel ->
                val identifier = when (appModel) {
                    is AppModel.PinnedShortcut -> appModel.identity
                    is AppModel.App -> appModel.appPackage
                    else -> return@AppDrawerAdapter
                }
                prefs.setAppRenameLabel(identifier, renameLabel)
                viewModel.getAppList()
            },
            privateSpaceToggleListener = {
                viewModel.togglePrivateSpaceLock()
            },
            privateSpaceSettingsListener = {
                viewModel.openPrivateSpaceSettings()
                findNavController().popBackStack(R.id.mainFragment, false)
            }
        )

        linearLayoutManager = object : LinearLayoutManager(requireContext()) {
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

        binding.recyclerView.layoutManager = linearLayoutManager
        viewModel.scrubTarget = binding.waveSideBar
        binding.waveSideBar.topPercent = prefs.scrubberTop
        binding.waveSideBar.bottomPercent = prefs.scrubberBottom
        binding.waveSideBar.onRangeChanged = { top, bottom ->
            prefs.scrubberTop = top
            prefs.scrubberBottom = bottom
        }
        binding.waveSideBar.onLetterSelected = { letter ->
            adapter.letterPositions()[letter]?.let { scrollToLetter(it) }
        }
        adapter.onListChanged = {
            // The list can finish committing after the drawer was closed
            _binding?.let { b ->
                val positions = adapter.letterPositions()
                b.waveSideBar.letters = positions.keys.toList()
                b.waveSideBar.visibility = if (positions.isEmpty()) View.GONE else View.VISIBLE
                // Opened from the home edge strip: jump to the chosen letter, once
                pendingLetter?.let { letter ->
                    positions[letter]?.let { pos ->
                        linearLayoutManager.scrollToPositionWithOffset(pos, 0)
                        pendingLetter = null
                    }
                }
            }
        }
        binding.recyclerView.adapter = adapter
        binding.recyclerView.addOnScrollListener(getRecyclerViewOnScrollListener())
        binding.recyclerView.itemAnimator = null
        if (requireContext().isEinkDisplay())
            binding.recyclerView.overScrollMode = View.OVER_SCROLL_NEVER
        else if (requireContext().isSystemAnimationsDisabled().not())
            binding.recyclerView.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(requireContext(), R.anim.layout_anim_from_bottom)
    }

    private fun initObservers() {
        viewModel.firstOpen.observe(viewLifecycleOwner) {
        }
        if (flag == Constants.FLAG_HIDDEN_APPS) {
            viewModel.hiddenApps.observe(viewLifecycleOwner) {
                it?.let {
                    adapter.setAppList(it.toMutableList())
                }
            }
        } else {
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

    private fun updateCombinedAppList() {
        val apps = currentAppList ?: return
        val combined = apps.toMutableList()

        if (flag == Constants.FLAG_LAUNCH_APP && currentPrivateSpaceAvailable) {
            combined.add(AppModel.PrivateSpaceHeader(isLocked = currentPrivateSpaceLocked))
            if (!currentPrivateSpaceLocked) {
                currentPrivateSpaceApps?.let { combined.addAll(it) }
            }
        }

        adapter.setAppList(combined)
        adapter.filter.filter(binding.search.query)
    }

    private fun getRecyclerViewOnScrollListener(): RecyclerView.OnScrollListener {
        return object : RecyclerView.OnScrollListener() {

            var onTop = false

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)
                when (newState) {

                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        onTop = !recyclerView.canScrollVertically(-1)
                        if (onTop)
                            binding.search.hideKeyboard()
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (!recyclerView.canScrollVertically(1))
                            binding.search.hideKeyboard()
                        else if (!recyclerView.canScrollVertically(-1))
                            if (!onTop && isRemoving.not())
                                if (searchVisible()) binding.search.showKeyboard(prefs.autoShowKeyboard)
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
        openAnimator?.cancel()
        if (viewModel.scrubTarget === _binding?.waveSideBar) viewModel.scrubTarget = null
        if (::adapter.isInitialized) adapter.onListChanged = null
        searchTextView = null
        _binding = null
    }
}
