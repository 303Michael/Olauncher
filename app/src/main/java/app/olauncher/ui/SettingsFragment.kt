package app.olauncher.ui

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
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
import app.olauncher.databinding.DialogNotWorkingBinding
import app.olauncher.databinding.DialogTextSizeBinding
import app.olauncher.databinding.FragmentSettingsBinding
import app.olauncher.helper.appUsagePermissionGranted
import app.olauncher.helper.createDialog
import app.olauncher.helper.getColorFromAttr
import app.olauncher.helper.hideStatusBar
import app.olauncher.helper.isAccessServiceEnabled
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isOlauncherDefault
import app.olauncher.helper.isTablet
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.openUrl
import app.olauncher.helper.rateApp
import app.olauncher.helper.setPlainWallpaper
import app.olauncher.helper.shareApp
import app.olauncher.helper.OlDialog
import app.olauncher.helper.showPopupMenu
import app.olauncher.helper.showStatusBar
import app.olauncher.helper.showToast
import app.olauncher.listener.DeviceAdmin

class SettingsFragment : BaseFragment(), View.OnClickListener, View.OnLongClickListener {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel
    private lateinit var deviceManager: DevicePolicyManager
    private lateinit var componentName: ComponentName

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private var dialog: OlDialog? = null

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

        deviceManager = requireContext().getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        componentName = ComponentName(requireContext(), DeviceAdmin::class.java)
        checkAdminPermission()

        populateKeyboardText()
        populateLockSettings()
        // Home button for recents feature disabled
        // populateHomeButtonRecents()
        populateAppThemeText()
        populateTextSize()
        binding.tapWidthValue.text = prefs.tapMinWidthDp.toString()
        populateDrawerDisplay()
        populateIconPack()
        populateHomeGridSettings()
        populateBoldFont()
        populateStatusBar()
        populateSwipeApps()
        initClickListeners()
        initObservers()

    }

    override fun onClick(view: View) {
        when (view.id) {
            R.id.olauncherHiddenApps -> showHiddenApps()
            R.id.appInfo -> openAppInfo(requireContext(), Process.myUserHandle(), BuildConfig.APPLICATION_ID)
            R.id.setLauncher -> viewModel.resetLauncherLiveData.call()
            R.id.toggleLock -> toggleLockMode()
            // Home button for recents feature disabled
            // R.id.homeButtonRecents -> toggleHomeButtonRecents()
            R.id.autoShowKeyboard -> toggleKeyboardText()
            R.id.statusBar -> toggleStatusBar()
            R.id.appThemeText -> showAppThemeMenu(view, showSystem = false)
            R.id.textSizeValue -> showTextSizeDialog()
            R.id.tapWidthValue -> showTapWidthDialog()
            R.id.drawerDisplayValue -> cycleDrawerDisplay()
            R.id.iconPackValue -> showIconPackPicker()
            R.id.backupSettings -> backupSettings()
            R.id.restoreSettings -> (requireActivity() as app.olauncher.MainActivity).restoreLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            R.id.boldFont -> toggleBoldFont()

            R.id.swipeLeftApp -> showAppListIfEnabled(Constants.FLAG_SET_SWIPE_LEFT_APP)
            R.id.swipeRightApp -> showAppListIfEnabled(Constants.FLAG_SET_SWIPE_RIGHT_APP)

        }
    }

    override fun onLongClick(view: View): Boolean {
        when (view.id) {

            R.id.appThemeText -> showAppThemeMenu(view, showSystem = true)
            R.id.swipeLeftApp -> toggleSwipeLeft()
            R.id.swipeRightApp -> toggleSwipeRight()
            R.id.toggleLock -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // Turning the service off needs no disclosure, turning it on does
                if (isAccessServiceEnabled(requireContext()))
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                else
                    showAccessibilityDialog()
            }
        }
        return true
    }

    private fun initClickListeners() {
        binding.olauncherHiddenApps.setOnClickListener(this)
        binding.appInfo.setOnClickListener(this)
        binding.setLauncher.setOnClickListener(this)
        binding.autoShowKeyboard.setOnClickListener(this)
        binding.toggleLock.setOnClickListener(this)
        // Home button for recents feature disabled
        // binding.homeButtonRecents.setOnClickListener(this)
        binding.statusBar.setOnClickListener(this)
        binding.swipeLeftApp.setOnClickListener(this)
        binding.swipeRightApp.setOnClickListener(this)
        binding.appThemeText.setOnClickListener(this)
        binding.textSizeValue.setOnClickListener(this)
        binding.tapWidthValue.setOnClickListener(this)
        binding.drawerDisplayValue.setOnClickListener(this)
        binding.iconPackValue.setOnClickListener(this)
        binding.backupSettings.setOnClickListener(this)
        binding.restoreSettings.setOnClickListener(this)
        binding.boldFont.setOnClickListener(this)


        binding.appThemeText.setOnLongClickListener(this)
        binding.swipeLeftApp.setOnLongClickListener(this)
        binding.swipeRightApp.setOnLongClickListener(this)
        binding.toggleLock.setOnLongClickListener(this)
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
        viewModel.homeAppAlignment.observe(viewLifecycleOwner) {
            }
        viewModel.updateSwipeApps.observe(viewLifecycleOwner) {
            populateSwipeApps()
        }
    }

    // Popup menus

    // "System" stays hidden unless the row is long pressed
    private fun showAppThemeMenu(anchor: View, showSystem: Boolean) {
        anchor.showPopupMenu(
            R.menu.app_theme,
            configure = { menu -> menu.findItem(R.id.themeSystem).isVisible = showSystem }
        ) { item ->
            when (item.itemId) {
                R.id.themeLight -> updateTheme(AppCompatDelegate.MODE_NIGHT_NO)
                R.id.themeDark -> updateTheme(AppCompatDelegate.MODE_NIGHT_YES)
                R.id.themeSystem -> updateTheme(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            }
        }
    }

    // Dialogs

    private fun showDialog(newDialog: OlDialog) {
        dialog?.dismiss()
        dialog = newDialog
        newDialog.showRespectingStatusBar()
    }

    // Reuses the text-size stepper. Steps of 16dp, 0 = size to the text only. Applies
    // immediately; the drawer picks it up the next time it opens.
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

    // Grid home settings, built in code: one tappable row per setting
    private fun populateHomeGridSettings() {
        val box = binding.homeGridSettings
        box.removeAllViews()
        val ctx = requireContext()
        val color = ctx.getColorFromAttr(R.attr.primaryColor)
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

        fun row(@androidx.annotation.StringRes label: Int, value: () -> String, onTap: (TextView) -> Unit) {
            val frame = android.widget.FrameLayout(ctx)
            val title = TextView(ctx, null, 0, R.style.TextSmall).apply {
                setText(label)
                setTextColor(color)
                setPadding(0, dp(8), 0, dp(8))
            }
            frame.addView(title, android.widget.FrameLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            val v = TextView(ctx, null, 0, R.style.TextSmallBold).apply {
                text = value()
                setPadding(dp(24), dp(8), dp(8), dp(8))
                setOnClickListener { onTap(this) }
            }
            frame.addView(v, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END or android.view.Gravity.BOTTOM).apply { marginEnd = dp(4) })
            box.addView(frame, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(4) })
        }

        fun onOff(b: Boolean) = getString(if (b) R.string.on else R.string.off)
        fun stepper(@androidx.annotation.StringRes title: Int, get: () -> Int, set: (Int) -> Unit, min: Int, max: Int, step: Int, tv: TextView) {
            var current: DialogTextSizeBinding? = null
            val dialog = ctx.createDialog(title, R.string.okay) { container ->
                DialogTextSizeBinding.inflate(layoutInflater, container, false).also { current = it }.root
            }
            current?.apply {
                textSizeCurrent.text = get().toString()
                val change = { delta: Int ->
                    val value = (get() + delta).coerceIn(min, max)
                    set(value)
                    textSizeCurrent.text = value.toString()
                    tv.text = value.toString()
                }
                textSizeMinus.setOnClickListener { change(-step) }
                textSizePlus.setOnClickListener { change(step) }
            }
            showDialog(dialog)
        }

        row(R.string.home_pages, { prefs.homePages.toString() }) {
            stepper(R.string.home_pages, { prefs.homePages }, { v -> prefs.homePages = v }, 1, 6, 1, it)
        }
        row(R.string.grid_columns, { prefs.gridCols.toString() }) {
            stepper(R.string.grid_columns, { prefs.gridCols }, { v -> prefs.gridCols = v }, 3, 9, 1, it)
        }
        row(R.string.grid_rows, { prefs.gridRows.toString() }) {
            stepper(R.string.grid_rows, { prefs.gridRows }, { v -> prefs.gridRows = v }, 3, 12, 1, it)
        }
        row(R.string.grid_icon_size, { prefs.gridIconDp.toString() }) {
            stepper(R.string.grid_icon_size, { prefs.gridIconDp }, { v -> prefs.gridIconDp = v }, 32, 80, 4, it)
        }
        row(R.string.grid_labels, { onOff(prefs.gridLabels) }) {
            prefs.gridLabels = !prefs.gridLabels
            it.text = onOff(prefs.gridLabels)
        }
        row(R.string.dock_enabled, { onOff(prefs.dockEnabled) }) {
            prefs.dockEnabled = !prefs.dockEnabled
            it.text = onOff(prefs.dockEnabled)
        }
        row(R.string.dock_slots, { prefs.dockSlots.toString() }) {
            stepper(R.string.dock_slots, { prefs.dockSlots }, { v -> prefs.dockSlots = v }, 3, 9, 1, it)
        }
        row(R.string.app_search_setting, { onOff(prefs.appSearch) }) {
            prefs.appSearch = !prefs.appSearch
            it.text = onOff(prefs.appSearch)
        }
        row(R.string.font_setting, { getString(Fonts.options.first { o -> o.key == prefs.fontFamily }.label) }) {
            showFontPicker()
        }
        row(R.string.font_scale_home, { prefs.fontScaleHome.toString() }) {
            stepper(R.string.font_scale_home, { prefs.fontScaleHome }, { v -> prefs.fontScaleHome = v }, 60, 200, 10, it)
        }
        row(R.string.font_scale_list, { prefs.fontScaleList.toString() }) {
            stepper(R.string.font_scale_list, { prefs.fontScaleList }, { v -> prefs.fontScaleList = v }, 60, 200, 10, it)
        }
        row(R.string.font_scale_nav, { prefs.fontScaleNav.toString() }) {
            stepper(R.string.font_scale_nav, { prefs.fontScaleNav }, { v -> prefs.fontScaleNav = v }, 60, 200, 10, it)
        }
        row(R.string.swipe_up_list, { onOff(prefs.swipeUpOpensList) }) {
            if (prefs.swipeUpOpensList && !prefs.edgeStripOnHome) {
                Toast.makeText(ctx, R.string.keep_one_access, Toast.LENGTH_SHORT).show()
            } else {
                prefs.swipeUpOpensList = !prefs.swipeUpOpensList
                it.text = onOff(prefs.swipeUpOpensList)
            }
        }
        row(R.string.edge_strip, { onOff(prefs.edgeStripOnHome) }) {
            if (prefs.edgeStripOnHome && !prefs.swipeUpOpensList) {
                Toast.makeText(ctx, R.string.keep_one_access, Toast.LENGTH_SHORT).show()
            } else {
                prefs.edgeStripOnHome = !prefs.edgeStripOnHome
                it.text = onOff(prefs.edgeStripOnHome)
            }
        }
    }

    private fun showFontPicker() {
        val ctx = requireContext()
        val names = Fonts.options.map { getString(it.label) }
        val list = android.widget.ListView(ctx)
        list.adapter = object : android.widget.ArrayAdapter<String>(ctx, android.R.layout.simple_list_item_1, names) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                val key = Fonts.options[position].key.ifEmpty { "sans-serif-light" }
                v.typeface = android.graphics.Typeface.create(key, android.graphics.Typeface.NORMAL)
                v.textSize = 20f
                return v
            }
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(ctx).setTitle(R.string.font_setting).setView(list).create()
        list.setOnItemClickListener { _, _, which, _ ->
            dialog.dismiss()
            prefs.fontFamily = Fonts.options[which].key
            requireActivity().recreate()
        }
        dialog.show()
    }

    private fun populateIconPack() {
        val packs = AppIcons.installedPacks(requireContext())
        binding.iconPackValue.text = packs[prefs.iconPack] ?: getString(R.string.icon_pack_system)
    }

    private fun showIconPackPicker() {
        val packs = AppIcons.installedPacks(requireContext())
        val names = listOf(getString(R.string.icon_pack_system)) + packs.values
        val ids = listOf("") + packs.keys
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.icon_pack)
            .setItems(names.toTypedArray()) { _, which ->
                prefs.iconPack = ids[which]
                AppIcons.clearCache()
                populateIconPack()
            }
            .show()
        if (packs.isEmpty()) Toast.makeText(requireContext(), R.string.icon_pack_none, Toast.LENGTH_LONG).show()
    }

    private fun populateDrawerDisplay() {
        binding.drawerDisplayValue.setText(
            when (prefs.drawerDisplay) {
                1 -> R.string.drawer_icon_and_text
                2 -> R.string.drawer_icon_only
                else -> R.string.drawer_text_only
            }
        )
    }

    private fun cycleDrawerDisplay() {
        prefs.drawerDisplay = (prefs.drawerDisplay + 1) % 3
        populateDrawerDisplay()
    }

    private fun showTapWidthDialog() {
        var stepper: DialogTextSizeBinding? = null
        val dialog = requireContext().createDialog(R.string.tap_area_width, R.string.okay) { container ->
            DialogTextSizeBinding.inflate(layoutInflater, container, false).also { stepper = it }.root
        }
        stepper?.apply {
            textSizeCurrent.text = prefs.tapMinWidthDp.toString()
            val change = { delta: Int ->
                val value = (prefs.tapMinWidthDp + delta).coerceIn(0, 400)
                prefs.tapMinWidthDp = value
                prefs.tapPreviewPending = true
                textSizeCurrent.text = value.toString()
                binding.tapWidthValue.text = value.toString()
            }
            textSizeMinus.setOnClickListener { change(-16) }
            textSizePlus.setOnClickListener { change(16) }
        }
        showDialog(dialog)
    }

    private fun showTextSizeDialog() {
        var stepper: DialogTextSizeBinding? = null
        val dialog = requireContext().createDialog(R.string.text_size, R.string.okay) { container ->
            DialogTextSizeBinding.inflate(layoutInflater, container, false).also { stepper = it }.root
        }
        stepper?.apply {
            textSizeCurrent.text = formatScale(pendingOrCurrentTextSizeScale())
            textSizeMinus.setOnClickListener { adjustTextSizePreview(-0.1f, this) }
            textSizePlus.setOnClickListener { adjustTextSizePreview(0.1f, this) }
        }
        dialog.setOnDismissListener { applyTextSizeScale() }
        showDialog(dialog)
    }

    // Play policy: prominent disclosure and an explicit Accept before sending the user to
    // accessibility settings. Not now, the close icon, back or tapping outside never count as consent.
    private fun showAccessibilityDialog() {
        showDialog(
            requireContext().createDialog(
                title = R.string.accessibility_permission,
                action = R.string.accept,
                message = R.string.accessibility_disclosure,
                neutral = R.string.not_now,
                onAction = { openAccessibilityService() },
            ) { container ->
                DialogNotWorkingBinding.inflate(layoutInflater, container, false).root.apply {
                    setOnClickListener { requireContext().openUrl(Constants.URL_DOUBLE_TAP) }
                }
            }
        )
    }

    private fun toggleSwipeLeft() {
        prefs.swipeLeftEnabled = !prefs.swipeLeftEnabled
        if (prefs.swipeLeftEnabled) {
            binding.swipeLeftApp.setTextColor(requireContext().getColorFromAttr(R.attr.primaryColor))
            requireContext().showToast(getString(R.string.swipe_left_app_enabled))
        } else {
            binding.swipeLeftApp.setTextColor(requireContext().getColorFromAttr(R.attr.primaryColorTrans50))
            requireContext().showToast(getString(R.string.swipe_left_app_disabled))
        }
    }

    private fun toggleSwipeRight() {
        prefs.swipeRightEnabled = !prefs.swipeRightEnabled
        if (prefs.swipeRightEnabled) {
            binding.swipeRightApp.setTextColor(requireContext().getColorFromAttr(R.attr.primaryColor))
            requireContext().showToast(getString(R.string.swipe_right_app_enabled))
        } else {
            binding.swipeRightApp.setTextColor(requireContext().getColorFromAttr(R.attr.primaryColorTrans50))
            requireContext().showToast(getString(R.string.swipe_right_app_disabled))
        }
    }

    private fun toggleStatusBar() {
        prefs.showStatusBar = !prefs.showStatusBar
        populateStatusBar()
    }

    private fun populateStatusBar() {
        if (prefs.showStatusBar) {
            requireActivity().window.showStatusBar()
            binding.statusBar.text = getString(R.string.on)
        } else {
            requireActivity().window.hideStatusBar()
            binding.statusBar.text = getString(R.string.off)
        }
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

    private fun checkAdminPermission() {
        val isAdmin: Boolean = deviceManager.isAdminActive(componentName)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
            prefs.lockModeOn = isAdmin
    }

    private fun openAccessibilityService() {
        // prefs.lockModeOn = true
        populateLockSettings()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun toggleLockMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (!prefs.lockModeOn && !isAccessServiceEnabled(requireContext())) {
                showAccessibilityDialog()
                return
            }
            prefs.lockModeOn = !prefs.lockModeOn
        } else {
            val isAdmin: Boolean = deviceManager.isAdminActive(componentName)
            if (isAdmin) {
                removeActiveAdmin("Admin permission removed.")
                prefs.lockModeOn = false
            } else {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName)
                intent.putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    getString(R.string.admin_permission_message)
                )
                requireActivity().startActivityForResult(intent, Constants.REQUEST_CODE_ENABLE_ADMIN)
            }
        }
        populateLockSettings()
    }

    private fun removeActiveAdmin(toastMessage: String? = null) {
        try {
            deviceManager.removeActiveAdmin(componentName) // for backward compatibility
            requireContext().showToast(toastMessage)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun showWallpaperToasts() {
        if (isOlauncherDefault(requireContext()))
            requireContext().showToast(getString(R.string.your_wallpaper_will_update_shortly))
        else
            requireContext().showToast(getString(R.string.olauncher_is_not_default_launcher), Toast.LENGTH_LONG)
    }

    private var pendingTextSizeScale: Float = -1f

    private fun pendingOrCurrentTextSizeScale(): Float =
        if (pendingTextSizeScale > 0) pendingTextSizeScale else prefs.textSizeScale

    private fun formatScale(scale: Float): String = String.format("%.1f", scale)

    private fun adjustTextSizePreview(delta: Float, dialogBinding: DialogTextSizeBinding) {
        val maxScale = if (isTablet(requireContext())) 2.0f else 1.5f
        val current = pendingOrCurrentTextSizeScale()
        val newScale = Math.round((current + delta) * 10f) / 10f
        val clamped = newScale.coerceIn(0.5f, maxScale)
        if (clamped == current) return
        pendingTextSizeScale = clamped
        val formatted = formatScale(clamped)
        binding.textSizeValue.text = formatted
        dialogBinding.textSizeCurrent.text = formatted
    }

    private fun applyTextSizeScale() {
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
            populateKeyboardText()
        }
    }

    private fun updateTheme(appTheme: Int) {
        if (AppCompatDelegate.getDefaultNightMode() == appTheme) return
        if (prefs.dailyWallpaper) applyTheme(appTheme)
        else showThemeWallpaperDialog(appTheme)
    }

    private fun applyTheme(appTheme: Int) {
        prefs.appTheme = appTheme
        populateAppThemeText(appTheme)
        setAppTheme(appTheme)
    }

    // Daily wallpaper off: keep the user's own wallpaper, or switch to a plain one matching the theme.
    // Closing the dialog (X or back) cancels the theme change.
    private fun showThemeWallpaperDialog(appTheme: Int) {
        val dark = when (appTheme) {
            AppCompatDelegate.MODE_NIGHT_YES -> true
            AppCompatDelegate.MODE_NIGHT_NO -> false
            else -> Resources.getSystem().configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
        val color = if (dark) android.R.color.black else android.R.color.white
        showDialog(
            requireContext().createDialog(
                title = R.string.wallpaper,
                action = if (dark) R.string.black else R.string.white,
                message = R.string.theme_wallpaper_message,
                neutral = R.string.keep_current,
                onNeutral = { applyTheme(appTheme) },
                onAction = {
                    setPlainWallpaper(requireContext(), color)
                    applyTheme(appTheme)
                },
            )
        )
    }

    private fun setAppTheme(theme: Int) {
        if (AppCompatDelegate.getDefaultNightMode() == theme) return
        if (prefs.dailyWallpaper) {
            setPlainWallpaper(theme)
            viewModel.setWallpaperWorker()
        }
        requireActivity().recreate()
    }

    private fun setPlainWallpaper(appTheme: Int) {
        when (appTheme) {
            AppCompatDelegate.MODE_NIGHT_YES -> setPlainWallpaper(requireContext(), android.R.color.black)
            AppCompatDelegate.MODE_NIGHT_NO -> setPlainWallpaper(requireContext(), android.R.color.white)
            else -> {
                if (requireContext().isDarkThemeOn())
                    setPlainWallpaper(requireContext(), android.R.color.black)
                else setPlainWallpaper(requireContext(), android.R.color.white)
            }
        }
    }

    private fun populateAppThemeText(appTheme: Int = prefs.appTheme) {
        when (appTheme) {
            AppCompatDelegate.MODE_NIGHT_YES -> binding.appThemeText.text = getString(R.string.dark)
            AppCompatDelegate.MODE_NIGHT_NO -> binding.appThemeText.text = getString(R.string.light)
            else -> binding.appThemeText.text = getString(R.string.system_default)
        }
    }

    private fun populateTextSize() {
        binding.textSizeValue.text = formatScale(prefs.textSizeScale)
    }

    private fun toggleBoldFont() {
        prefs.boldFont = !prefs.boldFont
        populateBoldFont()
        requireActivity().recreate()
    }

    private fun populateBoldFont() {
        binding.boldFont.text = getString(if (prefs.boldFont) R.string.on else R.string.off)
    }

    private fun populateKeyboardText() {
        if (prefs.autoShowKeyboard) binding.autoShowKeyboard.text = getString(R.string.on)
        else binding.autoShowKeyboard.text = getString(R.string.off)
    }

    // Home button for recents feature disabled
    // private fun toggleHomeButtonRecents() {
    //     if (!prefs.homeButtonShowRecents && !isAccessServiceEnabled(requireContext())) {
    //         showAccessibilityDialog()
    //         return
    //     }
    //     prefs.homeButtonShowRecents = !prefs.homeButtonShowRecents
    //     populateHomeButtonRecents()
    // }

    // private fun populateHomeButtonRecents() {
    //     binding.homeButtonRecents.text = getString(
    //         if (prefs.homeButtonShowRecents && isAccessServiceEnabled(requireContext())) R.string.on
    //         else R.string.off
    //     )
    // }

    private fun populateLockSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            binding.toggleLock.text = getString(
                if (prefs.lockModeOn && isAccessServiceEnabled(requireContext())) R.string.on
                else R.string.off
            )
        } else {
            binding.toggleLock.text = getString(
                if (prefs.lockModeOn) R.string.on
                else R.string.off
            )
        }
    }

    private fun populateSwipeApps() {
        binding.swipeLeftApp.text = prefs.appNameSwipeLeft
        binding.swipeRightApp.text = prefs.appNameSwipeRight
        if (!prefs.swipeLeftEnabled)
            binding.swipeLeftApp.setTextColor(requireContext().getColorFromAttr(R.attr.primaryColorTrans50))
        if (!prefs.swipeRightEnabled)
            binding.swipeRightApp.setTextColor(requireContext().getColorFromAttr(R.attr.primaryColorTrans50))
    }

//    private fun populateDigitalWellbeing() {
//        binding.digitalWellbeing.isVisible = requireContext().isPackageInstalled(Constants.DIGITAL_WELLBEING_PACKAGE_NAME).not()
//                && requireContext().isPackageInstalled(Constants.DIGITAL_WELLBEING_SAMSUNG_PACKAGE_NAME).not()
//                && prefs.hideDigitalWellbeing.not()
//    }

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
        // Dismissing the text size dialog applies any pending scale via its dismiss listener
        dialog?.dismiss()
        dialog = null
        applyTextSizeScale()
        super.onDestroyView()
        _binding = null
    }

    override fun onDestroy() {
        viewModel.checkForMessages.call()
        super.onDestroy()
    }
}
