package app.olauncher.ui

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.findNavController
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.helper.expandNotificationDrawer
import app.olauncher.helper.getUserHandleFromString
import app.olauncher.helper.openCameraApp
import app.olauncher.helper.openDialerApp
import app.olauncher.helper.showToast

class HomeFragment : BaseFragment() {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel

    // Grid home (pages, dock, widgets)
    private var gridHome: GridHome? = null
    private val appWidgetHost by lazy { AppWidgetHost(requireContext().applicationContext, 1024) }
    // Kept for as long as this fragment, which outlives its home view
    private val widgetViews = GridHome.WidgetViews()

    // Registered here (not inside GridHome) so the results survive the home view being rebuilt
    private val bindLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        gridHome?.onBindResult(it.resultCode == Activity.RESULT_OK)
    }
    private val configureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        gridHome?.onConfigureResult(it.resultCode == Activity.RESULT_OK)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val vm = ViewModelProvider(requireActivity())[MainViewModel::class.java]
        val homePrefs = Prefs(requireContext())
        val themed = Palette.overWallpaper(requireContext(), homePrefs.homeTextColor)
        val grid = GridHome(themed, homePrefs, vm, appWidgetHost, gridCallbacks(), widgetViews)
        gridHome = grid
        return grid
    }

    private fun gridCallbacks() = object : GridHome.Callbacks {
        override fun configureInProfile(widgetId: Int) = appWidgetHost.startAppWidgetConfigureActivityForResult(
            requireActivity(), widgetId, 0, Constants.REQUEST_CODE_CONFIGURE_WIDGET, null
        )

        override fun pickApp(flag: Int) = showAppList(flag)
        override fun openAllApps() = showAppList(Constants.FLAG_LAUNCH_APP)
        override fun openSettings() {
            try {
                findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
                viewModel.firstOpen(false)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        override fun launchBind(intent: Intent) = bindLauncher.launch(intent)
        override fun launchConfigure(intent: Intent) = configureLauncher.launch(intent)
        override fun swipeLeft() = openSwipeLeftApp()
        override fun swipeRight() = openSwipeRightApp()
        override fun swipeDown() = expandNotificationDrawer(requireContext())
    }

    override fun onStart() {
        super.onStart()
        appWidgetHost.startListening()
    }

    override fun onStop() {
        gridHome?.dismissMenu()
        gridHome?.commitRemoval()
        super.onStop()
        appWidgetHost.stopListening()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        viewModel = activity?.run {
            ViewModelProvider(this)[MainViewModel::class.java]
        } ?: throw Exception("Invalid Activity")

        viewModel.goFirstPage.observe(viewLifecycleOwner) { gridHome?.showFirstPage() }
        viewModel.widgetConfigured.observe(viewLifecycleOwner) { gridHome?.onConfigureResult(it) }
        // Apps uninstalled or updated while the home is showing (or the list on top of it)
        var seenEdits = viewModel.homeEdits.value ?: 0
        viewModel.homeEdits.observe(viewLifecycleOwner) {
            if (it != seenEdits) {
                seenEdits = it
                gridHome?.takeHomeEdits()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        gridHome?.onResume()
        Palette.barIcons(requireActivity().window, Palette.darkText(requireContext(), Prefs(requireContext()).homeTextColor))
        viewModel.isOlauncherDefault()
        if (prefs.showStatusBar) showStatusBar()
        else hideStatusBar()
    }

    private fun launchAppOrShortcut(
        appName: String,
        packageName: String,
        activityClassName: String?,
        shortcutId: String?,
        isShortcut: Boolean,
        userString: String,
        fallback: (() -> Unit)? = null,
    ) {
        if (appName.isEmpty()) {
            requireContext().showToast(getString(R.string.long_press_to_select_app))
            return
        }
        if (isShortcut && !shortcutId.isNullOrEmpty()) {
            viewModel.selectedApp(
                AppModel.PinnedShortcut(
                    shortcutId = shortcutId,
                    appLabel = appName,
                    user = getUserHandleFromString(requireContext(), userString),
                    key = null,
                    appPackage = packageName,
                    isNew = false,
                ),
                Constants.FLAG_LAUNCH_APP
            )
        } else if (packageName.isNotEmpty()) {
            viewModel.selectedApp(
                AppModel.App(
                    appLabel = appName,
                    key = null,
                    appPackage = packageName,
                    activityClassName = activityClassName,
                    isNew = false,
                    user = getUserHandleFromString(requireContext(), userString)
                ),
                Constants.FLAG_LAUNCH_APP
            )
        } else {
            fallback?.invoke()
        }
    }

    private fun openSwipeRightApp() {
        if (!prefs.swipeRightEnabled) return
        launchAppOrShortcut(
            appName = prefs.appNameSwipeRight,
            packageName = prefs.appPackageSwipeRight,
            activityClassName = prefs.appActivityClassNameRight,
            shortcutId = prefs.shortcutIdSwipeRight,
            isShortcut = prefs.isShortcutSwipeRight,
            userString = prefs.appUserSwipeRight,
            fallback = { openDialerApp(requireContext()) }
        )
    }

    private fun openSwipeLeftApp() {
        if (!prefs.swipeLeftEnabled) return
        launchAppOrShortcut(
            appName = prefs.appNameSwipeLeft,
            packageName = prefs.appPackageSwipeLeft,
            activityClassName = prefs.appActivityClassNameSwipeLeft,
            shortcutId = prefs.shortcutIdSwipeLeft,
            isShortcut = prefs.isShortcutSwipeLeft,
            userString = prefs.appUserSwipeLeft,
            fallback = { openCameraApp(requireContext()) }
        )
    }

    // The apps were read on the way back to the home, and are read again whenever apps change
    private fun showAppList(flag: Int) {
        try {
            // The list animates itself (so its scrubber stays still under the finger); the home just waits underneath
            val mode = prefs.listAnimation
            val options = if (mode == 0) null else androidx.navigation.NavOptions.Builder()
                .setExitAnim(R.anim.fade_exit_instant)
                .setPopEnterAnim(R.anim.slide_in_top)
                .setPopExitAnim(R.anim.fade_exit)
                .build()
            findNavController().navigate(
                R.id.action_mainFragment_to_appListFragment,
                bundleOf(
                    Constants.Key.FLAG to flag,
                    Constants.Key.ANIM to (mode != 0),
                ),
                options
            )
        } catch (e: Exception) {
            // The action fails when the home is no longer the current screen (most often: the list is
            // already open). Only retry from the home, or a second list would open over the first.
            e.printStackTrace()
            val nav = findNavController()
            if (nav.currentDestination?.id == R.id.mainFragment) try {
                nav.navigate(R.id.appListFragment, bundleOf(Constants.Key.FLAG to flag))
            } catch (e2: Exception) {
                e2.printStackTrace()
            }
        }
    }

    private fun showStatusBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            requireActivity().window.insetsController?.show(WindowInsets.Type.statusBars())
        else
            @Suppress("DEPRECATION", "InlinedApi")
            requireActivity().window.decorView.apply {
                systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            }
    }

    private fun hideStatusBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            requireActivity().window.insetsController?.hide(WindowInsets.Type.statusBars())
        else {
            @Suppress("DEPRECATION")
            requireActivity().window.decorView.apply {
                systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE or View.SYSTEM_UI_FLAG_FULLSCREEN
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        gridHome = null
    }
}
