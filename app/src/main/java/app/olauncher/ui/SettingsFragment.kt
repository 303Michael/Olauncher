package app.olauncher.ui

import kotlinx.coroutines.launch
import app.olauncher.helper.getAppsList
import androidx.lifecycle.lifecycleScope
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.findNavController
import app.olauncher.BuildConfig
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentSettingsBinding
import app.olauncher.helper.hideStatusBar
import app.olauncher.helper.isTablet
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.openWallpaperPicker
import app.olauncher.helper.showStatusBar
import app.olauncher.helper.showToast

class SettingsFragment : BaseFragment(), View.OnClickListener {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        viewModel = activity?.run {
            ViewModelProvider(this)[MainViewModel::class.java]
        } ?: throw Exception("Invalid Activity")
        viewModel.isOlauncherDefault()

        applyStatusBar()
        Fonts.applyImported(prefs, binding.root)
        buildSettings()
        buildSectionBar()
        (binding.olauncherHiddenApps.parent.parent as View).background = SettingsKit(requireContext()).cardBackground()
        binding.olauncherHiddenApps.setOnClickListener(this)
        binding.appInfo.setOnClickListener(this)
        binding.setLauncher.setOnClickListener(this)
        initObservers()
    }

    override fun onClick(view: View) {
        when (view.id) {
            R.id.olauncherHiddenApps -> showHiddenApps()
            R.id.appInfo -> openAppInfo(requireContext(), Process.myUserHandle(), BuildConfig.APPLICATION_ID)
            R.id.setLauncher -> viewModel.resetLauncherLiveData.call()
        }
    }

    private fun initObservers() {
        if (prefs.firstSettingsOpen) {
            prefs.firstSettingsOpen = false
        }
        viewModel.isOlauncherDefault.observe(viewLifecycleOwner) {
            if (it) {
                binding.setLauncher.text = getString(R.string.change_default_launcher)
                prefs.toShowHintCounter += 1
            }
        }
        viewModel.updateSwipeApps.observe(viewLifecycleOwner) {
            _binding?.let { buildSettings() }
        }
    }

    // ---- bottom section bar ----

    private fun buildSectionBar() {
        val kit = SettingsKit(requireContext())
        val sections = listOf(binding.sectionLook, binding.sectionHome, binding.sectionList, binding.sectionGestures)
        val items = listOf(
            Triple(R.drawable.ic_nav_look, getString(R.string.appearance), 0),
            Triple(R.drawable.ic_nav_home, getString(R.string.home_section), 1),
            Triple(R.drawable.ic_nav_apps, getString(R.string.app_list_section), 2),
            Triple(R.drawable.ic_nav_gestures, getString(R.string.gestures_short), 3),
        )
        val selectors = ArrayList<(Boolean) -> Unit>()
        binding.sectionBar.background = kit.barBackground()
        items.forEach { (icon, label, index) ->
            val (view, select) = kit.navItem(icon, label) {
                binding.scrollView.smoothScrollTo(0, sections[index].top - kit.dp(24))
            }
            selectors.add(select)
            binding.sectionBar.addView(view, LinearLayout.LayoutParams(0, -2, 1f))
        }
        var current = -1
        fun update() {
            val b = _binding ?: return
            val y = b.scrollView.scrollY
            var idx = 0
            sections.forEachIndexed { i, s -> if (s.top - kit.dp(120) <= y) idx = i }
            if (!b.scrollView.canScrollVertically(1)) idx = sections.lastIndex
            if (idx != current) {
                current = idx
                selectors.forEachIndexed { i, f -> f(i == idx) }
            }
        }
        binding.scrollView.setOnScrollChangeListener { _, _, _, _, _ -> update() }
        binding.scrollView.post { update() }
    }

    override fun onResume() {
        super.onResume()
        Palette.barIcons(requireActivity().window, !SettingsKit(requireContext()).night)
    }

    // ---- the rows ----

    private fun buildSettings() {
        val ctx = requireContext()
        val kit = SettingsKit(ctx)
        listOf(binding.sectionLook, binding.sectionHome, binding.sectionList, binding.sectionGestures)
            .forEach { it.removeAllViews() }

        fun s(res: Int) = getString(res)

        // Home
        binding.sectionHome.addView(kit.sectionLabel(s(R.string.home_section)))
        val home = ArrayList<View>()
        home += kit.stepperRow(s(R.string.grid_columns), { prefs.gridCols }, { prefs.gridCols = it }, 3, 9, 1)
        home += kit.stepperRow(s(R.string.grid_rows), { prefs.gridRows }, { prefs.gridRows = it }, 3, 12, 1)
        home += kit.segmentedRow(
            s(R.string.widget_snap), listOf(s(R.string.snap_full), s(R.string.snap_half), s(R.string.snap_quarter)),
            { listOf(1, 2, 4).indexOf(prefs.widgetSnap).coerceAtLeast(0) }, { prefs.widgetSnap = listOf(1, 2, 4)[it] },
        )
        home += kit.switchRow(s(R.string.widget_overlap), null, { prefs.widgetOverlap }, { prefs.widgetOverlap = it })
        home += kit.stepperRow(s(R.string.grid_icon_size), { prefs.gridIconDp }, { prefs.gridIconDp = it }, 32, 80, 4)
        home += kit.switchRow(s(R.string.grid_labels), null, { prefs.gridLabels }, { prefs.gridLabels = it })
        home += kit.switchRow(s(R.string.dock_enabled), null, { prefs.dockEnabled }, {
            prefs.dockEnabled = it
            // the dock size row only exists while the dock is on
            handler.post { _binding?.let { buildSettings() } }
        })
        if (prefs.dockEnabled)
            home += kit.stepperRow(s(R.string.dock_slots), { prefs.dockSlots }, { prefs.dockSlots = it }, 3, 9, 1)
        home += kit.switchRow(s(R.string.status_bar_row), null, { prefs.showStatusBar }, {
            prefs.showStatusBar = it
            applyStatusBar()
        })
        home += kit.segmentedRow(s(R.string.home_text_color), listOf(s(R.string.white), s(R.string.black), s(R.string.auto)), { prefs.homeTextColor }, { prefs.homeTextColor = it })
        kit.group(binding.sectionHome, home)

        // App list
        binding.sectionList.addView(kit.sectionLabel(s(R.string.app_list_section)))
        val list = ArrayList<View>()
        list += kit.segmentedRow(
            s(R.string.list_animation),
            listOf(s(R.string.seg_fade), s(R.string.seg_rise), s(R.string.seg_slide), s(R.string.seg_zoom)),
            { prefs.listAnimation }, { prefs.listAnimation = it },
        )
        list += kit.segmentedRow(
            s(R.string.scrubber_look),
            listOf(s(R.string.look_letters), s(R.string.look_dots), s(R.string.look_bead), s(R.string.look_dial), s(R.string.look_wheel)),
            { prefs.scrubberLook }, { prefs.scrubberLook = it },
        )
        list += kit.segmentedRow(
            s(R.string.scrub_setting),
            listOf(s(R.string.seg_scrub_jump), s(R.string.seg_scrub_smooth), s(R.string.seg_scrub_only)),
            // Shown as jump, smooth, only; stored as 0, 2, 1
            { listOf(0, 2, 1)[prefs.scrubMode] }, {
                prefs.scrubMode = listOf(0, 2, 1)[it]
                handler.post { _binding?.let { buildSettings() } }
            },
        )
        if (prefs.scrubMode == 2 && android.os.Build.VERSION.SDK_INT >= 31)
            list += kit.switchRow(s(R.string.scrub_blur), null, { prefs.scrubBlur }, { prefs.scrubBlur = it })
        list += kit.segmentedRow(
            s(R.string.drawer_display),
            listOf(s(R.string.drawer_text_only), s(R.string.drawer_icon_and_text), s(R.string.drawer_icon_only)),
            { prefs.drawerDisplay.coerceIn(0, 2) }, { prefs.drawerDisplay = it },
        )
        list += kit.segmentedRow(s(R.string.list_text_color), listOf(s(R.string.white), s(R.string.black), s(R.string.auto)), { prefs.listTextColor }, { prefs.listTextColor = it })
        list += kit.segmentedRow(
            s(R.string.favorite_sort),
            listOf(s(R.string.sort_az), s(R.string.sort_most), s(R.string.sort_recent), s(R.string.sort_added)),
            { prefs.favoriteSort }, { prefs.favoriteSort = it },
        )
        list += kit.stepperRow(s(R.string.suggested_shown), { prefs.suggestedShown }, { prefs.suggestedShown = it }, 0, 10, 1)
        list += kit.chevronRow(s(R.string.excluded_suggestions), {
            (prefs.excludedSuggestions + app.olauncher.data.GridStore.appsOnHome(ctx, prefs).keys).size.let { if (it == 0) s(R.string.excluded_none) else resources.getQuantityString(R.plurals.excluded_count, it, it) }
        }, onTap = { showExcludedApps() })
        list += kit.switchRow(s(R.string.app_search_setting), null, { prefs.appSearch }, { prefs.appSearch = it })
        list += kit.switchRow(s(R.string.auto_show_keyboard), null, { prefs.autoShowKeyboard }, { toggleKeyboardText() })
        list += kit.stepperRow(s(R.string.tap_area_width), { prefs.tapMinWidthDp }, {
            prefs.tapMinWidthDp = it
            prefs.tapPreviewPending = true
        }, 0, 400, 16)
        kit.group(binding.sectionList, list)

        // Look
        binding.sectionLook.addView(kit.sectionLabel(s(R.string.appearance)))
        val look = ArrayList<View>()
        val themes = listOf(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        look += kit.segmentedRow(
            s(R.string.theme_mode),
            listOf(s(R.string.light), s(R.string.dark), s(R.string.system_default)),
            { themes.indexOf(prefs.appTheme).coerceAtLeast(0) }, { updateTheme(themes[it]) },
        )
        look += kit.colorRow(s(R.string.accent_color), kit.accent) {
            AccentPicker.show(ctx, prefs) { requireActivity().recreate() }
        }
        look += kit.actionRow(s(R.string.wallpaper)) { openWallpaperPicker(ctx) }
        look += kit.chevronRow(s(R.string.icon_pack), {
            AppIcons.installedPacks(ctx)[prefs.iconPack] ?: s(R.string.icon_pack_system)
        }, onTap = { showIconPackPicker() })
        look += kit.chevronRow(s(R.string.font_setting), { fontName() }, onTap = { showFontPicker() })
        look += kit.switchRow(s(R.string.bold_font), null, { prefs.boldFont }, { toggleBoldFont() })
        look += kit.stepperRow(
            s(R.string.text_size), { Math.round(pendingOrCurrentTextSizeScale() * 10f) }, { setPendingTextSize(it / 10f) },
            5, if (isTablet(ctx)) 20 else 15, 1, { String.format("%.1f", it / 10f) },
        )
        look += kit.stepperRow(s(R.string.font_scale_home), { prefs.fontScaleHome }, { prefs.fontScaleHome = it }, 60, 200, 10)
        look += kit.stepperRow(s(R.string.font_scale_list), { prefs.fontScaleList }, { prefs.fontScaleList = it }, 60, 200, 10)
        look += kit.stepperRow(s(R.string.font_scale_nav), { prefs.fontScaleNav }, { prefs.fontScaleNav = it }, 60, 200, 10)
        kit.group(binding.sectionLook, look)

        // Gestures & backup
        binding.sectionGestures.addView(kit.sectionLabel(s(R.string.gestures_backup)))
        val gestures = ArrayList<View>()
        gestures += kit.switchRow(s(R.string.swipe_up_list), null, { prefs.swipeUpOpensList }, {
            if (!it && !prefs.edgeStripOnHome) Toast.makeText(ctx, R.string.keep_one_access, Toast.LENGTH_SHORT).show()
            else prefs.swipeUpOpensList = it
            handler.post { _binding?.let { buildSettings() } }
        })
        if (prefs.swipeUpOpensList) {
            gestures += kit.stepperRow(s(R.string.swipe_up_distance), { prefs.swipeUpDistanceDp }, { prefs.swipeUpDistanceDp = it }, 40, 240, 10) { "$it dp" }
            gestures += kit.switchRow(s(R.string.swipe_scrub), s(R.string.swipe_scrub_note), { prefs.swipeUpScrubs }, {
                prefs.swipeUpScrubs = it
                handler.post { _binding?.let { buildSettings() } }
            })
            if (prefs.swipeUpScrubs) {
                gestures += kit.segmentedRow(
                    s(R.string.swipe_letters_where), listOf(s(R.string.swipe_letters_thumb), s(R.string.swipe_letters_strip)),
                    { if (prefs.swipeLettersUnderThumb) 0 else 1 }, { prefs.swipeLettersUnderThumb = it == 0 },
                )
                gestures += kit.switchRow(s(R.string.swipe_letters_shown), null, { prefs.swipeLettersShown }, { prefs.swipeLettersShown = it })
            }
        }
        // Off, open the list when the finger lifts, open it on touch
        gestures += kit.segmentedRow(
            s(R.string.edge_strip),
            listOf(s(R.string.edge_strip_off), s(R.string.seg_strip_lift), s(R.string.seg_strip_touch)),
            { if (!prefs.edgeStripOnHome) 0 else if (prefs.edgeStripInstant) 2 else 1 },
            {
                when (it) {
                    0 -> if (!prefs.swipeUpOpensList) {
                        // Off would leave no way to reach the app list from home
                        Toast.makeText(ctx, R.string.keep_one_access, Toast.LENGTH_SHORT).show()
                    } else { prefs.edgeStripOnHome = false; prefs.edgeStripInstant = false }
                    1 -> { prefs.edgeStripOnHome = true; prefs.edgeStripInstant = false }
                    else -> { prefs.edgeStripOnHome = true; prefs.edgeStripInstant = true }
                }
            },
        )
        gestures += kit.chevronRow(s(R.string.swipe_left_app), { swipeLabel(prefs.appNameSwipeLeft, prefs.swipeLeftEnabled) },
            dim = { !prefs.swipeLeftEnabled }, onTap = { showAppListIfEnabled(Constants.FLAG_SET_SWIPE_LEFT_APP) },
            onLong = { prefs.swipeLeftEnabled = !prefs.swipeLeftEnabled; buildSettings() })
        gestures += kit.chevronRow(s(R.string.swipe_right_app), { swipeLabel(prefs.appNameSwipeRight, prefs.swipeRightEnabled) },
            dim = { !prefs.swipeRightEnabled }, onTap = { showAppListIfEnabled(Constants.FLAG_SET_SWIPE_RIGHT_APP) },
            onLong = { prefs.swipeRightEnabled = !prefs.swipeRightEnabled; buildSettings() })
        gestures += kit.actionRow(s(R.string.backup_settings)) { backupSettings() }
        gestures += kit.actionRow(s(R.string.restore_settings)) {
            (requireActivity() as app.olauncher.MainActivity).restoreLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        kit.group(binding.sectionGestures, gestures)
    }

    private fun swipeLabel(app: String, enabled: Boolean) =
        if (enabled) app else app + " · " + getString(R.string.swipe_off_hint)

    // ---- actions ----

    private fun backupSettings() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            Toast.makeText(requireContext(), R.string.backup_unsupported, Toast.LENGTH_LONG).show()
            return
        }
        try {
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(java.util.Date())
            val name = "michael-launcher-backup-$stamp.json"
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/json")
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = requireContext().contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            resolver.openOutputStream(uri)!!.use { it.write(prefs.exportJson().toByteArray()) }
            Toast.makeText(requireContext(), getString(R.string.backup_saved, name), Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), R.string.backup_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun showExcludedApps() {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val apps = getAppsList(ctx, prefs, includeRegularApps = true, includeHiddenApps = true)
            ExcludedApps.show(ctx, prefs, apps) { _binding?.let { buildSettings() } }
        }
    }

    private fun fontName(): String {
        val key = Fonts.current(prefs)
        return Fonts.imported(prefs).firstOrNull { it.key == key }?.name
            ?: getString((Fonts.options.firstOrNull { it.key == key } ?: Fonts.options.first()).label)
    }

    private fun pickFont(key: String) {
        prefs.fontFamily = key
        requireActivity().recreate()
    }

    private fun showFontPicker() {
        val ctx = requireContext()
        val sheet = Sheet(ctx)
        sheet.title(getString(R.string.font_setting))
        val current = Fonts.current(prefs)
        val builtIn = Fonts.options.map { option ->
            val family = option.key.ifEmpty { "sans-serif-light" }
            MenuItem(
                getString(option.label),
                checked = option.key == current,
                typeface = android.graphics.Typeface.create(family, android.graphics.Typeface.NORMAL),
            ) { pickFont(option.key) }
        }
        val own = Fonts.imported(prefs).map { font ->
            MenuItem(font.name, checked = font.key == current, typeface = Fonts.load(font.file)) { pickFont(font.key) }
        }
        val actions = mutableListOf(MenuItem(getString(R.string.font_import)) {
            // Any type: file apps label font files in too many ways to filter on
            (requireActivity() as app.olauncher.MainActivity).importFontLauncher.launch(arrayOf("*/*"))
        })
        if (own.isNotEmpty()) actions += MenuItem(getString(R.string.fonts_manage)) {
            ImportedFonts.show(ctx, prefs) { deletedCurrent ->
                if (deletedCurrent) activity?.recreate() else _binding?.let { buildSettings() }
            }
        }
        sheet.menu(builtIn, own, actions)
        sheet.show()
    }

    private fun showIconPackPicker() {
        val ctx = requireContext()
        val packs = AppIcons.installedPacks(ctx)
        fun pick(id: String) {
            prefs.iconPack = id
            AppIcons.clearCache()
            _binding?.let { buildSettings() }
        }
        val items = mutableListOf(MenuItem(getString(R.string.icon_pack_system), checked = prefs.iconPack.isEmpty()) { pick("") })
        packs.forEach { (id, name) ->
            val icon = try { ctx.packageManager.getApplicationIcon(id) } catch (_: Exception) { null }
            items += MenuItem(name, icon = icon, checked = prefs.iconPack == id) { pick(id) }
        }
        val sheet = Sheet(ctx)
        sheet.title(getString(R.string.icon_pack))
        sheet.menu(items)
        if (packs.isEmpty()) sheet.message(getString(R.string.icon_pack_none))
        sheet.show()
    }

    private fun applyStatusBar() {
        if (prefs.showStatusBar) requireActivity().window.showStatusBar()
        else requireActivity().window.hideStatusBar()
    }

    private fun showHiddenApps() {
        if (prefs.hiddenApps.isEmpty()) {
            requireContext().showToast(getString(R.string.no_hidden_apps))
            return
        }
        viewModel.getHiddenApps()
        findNavController().navigate(
            R.id.action_settingsFragment_to_appListFragment,
            bundleOf(Constants.Key.FLAG to Constants.FLAG_HIDDEN_APPS)
        )
    }

    // Text size recreates the screen, so changes pile up and apply a moment after the last tap
    private var pendingTextSizeScale: Float = -1f
    private val applyTextSize = Runnable { applyTextSizeScale() }

    private fun pendingOrCurrentTextSizeScale(): Float =
        if (pendingTextSizeScale > 0) pendingTextSizeScale else prefs.textSizeScale

    private fun setPendingTextSize(scale: Float) {
        pendingTextSizeScale = scale
        handler.removeCallbacks(applyTextSize)
        handler.postDelayed(applyTextSize, 1200)
    }

    private fun applyTextSizeScale() {
        handler.removeCallbacks(applyTextSize)
        if (pendingTextSizeScale < 0 || prefs.textSizeScale == pendingTextSizeScale) {
            pendingTextSizeScale = -1f
            return
        }
        prefs.textSizeScale = pendingTextSizeScale
        pendingTextSizeScale = -1f
        val activity = activity ?: return
        if (activity.isChangingConfigurations.not())
            activity.recreate()
    }

    private fun toggleKeyboardText() {
        if (prefs.autoShowKeyboard && prefs.keyboardMessageShown.not()) {
            viewModel.showDialog.postValue(Constants.Dialog.KEYBOARD)
            prefs.keyboardMessageShown = true
        } else {
            prefs.autoShowKeyboard = !prefs.autoShowKeyboard
        }
    }

    private fun updateTheme(appTheme: Int) {
        if (AppCompatDelegate.getDefaultNightMode() == appTheme) return
        applyTheme(appTheme)
    }

    private fun applyTheme(appTheme: Int) {
        prefs.appTheme = appTheme
        setAppTheme(appTheme)
    }

    private fun setAppTheme(theme: Int) {
        if (AppCompatDelegate.getDefaultNightMode() == theme) return
        requireActivity().recreate()
    }

    private fun toggleBoldFont() {
        prefs.boldFont = !prefs.boldFont
        requireActivity().recreate()
    }

    private fun showAppListIfEnabled(flag: Int) {
        if ((flag == Constants.FLAG_SET_SWIPE_LEFT_APP) and !prefs.swipeLeftEnabled) {
            requireContext().showToast(getString(R.string.long_press_to_enable))
            return
        }
        if ((flag == Constants.FLAG_SET_SWIPE_RIGHT_APP) and !prefs.swipeRightEnabled) {
            requireContext().showToast(getString(R.string.long_press_to_enable))
            return
        }
        viewModel.getAppList(true)
        findNavController().navigate(
            R.id.action_settingsFragment_to_appListFragment,
            bundleOf(Constants.Key.FLAG to flag)
        )
    }

    override fun onDestroyView() {
        applyTextSizeScale()
        handler.removeCallbacksAndMessages(null)
        super.onDestroyView()
        _binding = null
    }
}
