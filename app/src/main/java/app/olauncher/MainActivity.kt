package app.olauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.findNavController
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.databinding.ActivityMainBinding
import app.olauncher.helper.isDefaultLauncher
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import app.olauncher.helper.isTablet
import app.olauncher.helper.resetLauncherViaFakeActivity
import app.olauncher.helper.showLauncherSelector
import app.olauncher.helper.showToast
import app.olauncher.ui.Sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs

    // Lives here, not in the Settings screen: the launcher can reset to the home
    // screen while the file picker is open, which would drop the result.
    val restoreLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                Prefs(this).importJson(text)
                showToast(getString(R.string.restore_done))
                recreate()
            } catch (e: Exception) {
                showToast(getString(R.string.restore_failed))
            }
        }
    }
    // Here for the same reason as the restore picker
    val importFontLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) lifecycleScope.launch {
            val fontPrefs = Prefs(this@MainActivity)
            val (key, error) = withContext(Dispatchers.IO) {
                try {
                    app.olauncher.ui.Fonts.import(applicationContext, fontPrefs, uri) to R.string.font_not_a_font
                } catch (e: app.olauncher.ui.Fonts.TooBig) {
                    null to R.string.font_too_big
                } catch (e: Exception) {
                    null to R.string.font_import_failed
                }
            }
            if (key == null) showToast(getString(error))
            else {
                fontPrefs.fontFamily = key
                showToast(getString(R.string.font_imported, key.substringAfter(':').substringBeforeLast('.')))
                recreate()
            }
        }
    }
    private lateinit var navController: NavController
    private lateinit var viewModel: MainViewModel
    private lateinit var binding: ActivityMainBinding
    private var shownNight = 0
    private var isResumed = false
    private var profileReceiver: BroadcastReceiver? = null
    private var launcherAppsCallback: LauncherApps.Callback? = null

//    override fun onBackPressed() {
//        if (navController.currentDestination?.id != R.id.mainFragment)
//            super.onBackPressed()
//    }

    override fun attachBaseContext(context: Context) {
        val newConfig = Configuration(context.resources.configuration)
        newConfig.fontScale = Prefs(context).textSizeScale
        applyOverrideConfiguration(newConfig)
        super.attachBaseContext(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        prefs.dropRetiredKeys()
        if (isEinkDisplay()) prefs.appTheme = AppCompatDelegate.MODE_NIGHT_NO
        AppCompatDelegate.setDefaultNightMode(prefs.appTheme)
        super.onCreate(savedInstanceState)
        if (prefs.boldFont) theme.applyStyle(R.style.BoldFontOverlay, true)
        app.olauncher.ui.Fonts.overlayStyle(prefs.fontFamily).takeIf { it != 0 }?.let { theme.applyStyle(it, true) }
        if (isEinkDisplay() || isSystemAnimationsDisabled()) theme.applyStyle(R.style.NoAnimationOverlay, true)
        shownNight = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        navController = this.findNavController(R.id.nav_host_fragment)
        viewModel = ViewModelProvider(this)[MainViewModel::class.java]

        val onBackPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back never leaves the home screen; elsewhere it pops the nav stack
                if (navController.currentDestination?.id != R.id.mainFragment)
                    navController.popBackStack()
            }
        }
        onBackPressedDispatcher.addCallback(this, onBackPressedCallback)

        if (prefs.firstOpen) {
            viewModel.firstOpen(true)
            prefs.firstOpen = false
            prefs.firstOpenTime = System.currentTimeMillis()
            viewModel.resetLauncherLiveData.call()
        }

        initObservers(viewModel)
        viewModel.getAppList()
        registerShortcutCallback()
        setupOrientation()

        window.addFlags(FLAG_LAYOUT_NO_LIMITS)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            profileReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    viewModel.isPrivateSpaceToggling = false
                    viewModel.getPrivateSpaceAppList()
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
            }
            registerReceiver(profileReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        viewModel.isPrivateSpaceToggling = false
        viewModel.getAppList()
    }

    private fun registerShortcutCallback() {
        val launcherApps = getSystemService(LauncherApps::class.java)
        launcherAppsCallback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String, user: android.os.UserHandle) {
                app.olauncher.ui.AppIcons.forget(packageName)
                // Only once it is really gone: not an update, and not a profile that is just paused or
                // locked, whose apps only look missing. Taking icons off the home can't be undone.
                if (reallyGone(launcherApps, packageName, user)) viewModel.packageRemoved(packageName, user)
                refreshAppList()
            }

            override fun onPackageAdded(packageName: String, user: android.os.UserHandle) = updated(packageName)
            override fun onPackageChanged(packageName: String, user: android.os.UserHandle) = updated(packageName)

            override fun onPackagesAvailable(
                packageNames: Array<out String>,
                user: android.os.UserHandle,
                replacing: Boolean,
            ) = refreshAppList()

            override fun onPackagesUnavailable(
                packageNames: Array<out String>,
                user: android.os.UserHandle,
                replacing: Boolean,
            ) = refreshAppList()

            private fun updated(packageName: String) {
                app.olauncher.ui.AppIcons.forget(packageName) // a new version can bring a new icon
                viewModel.packageUpdated()
                refreshAppList()
            }

            override fun onShortcutsChanged(
                packageName: String,
                shortcuts: MutableList<ShortcutInfo>,
                user: android.os.UserHandle,
            ) {
                viewModel.getAppList()
            }
        }
        launcherApps.registerCallback(launcherAppsCallback!!)
    }

    private fun reallyGone(launcherApps: LauncherApps, pkg: String, user: android.os.UserHandle): Boolean = try {
        val users = getSystemService(android.os.UserManager::class.java)
        users.isUserUnlocked(user) && !users.isQuietModeEnabled(user) && launcherApps.getActivityList(pkg, user).isEmpty()
    } catch (_: Exception) {
        false
    }

    // Updates come in bursts (a store updating many apps): read the apps once they settle
    private val listRefresh = Runnable { viewModel.getAppList() }

    private fun refreshAppList() {
        binding.root.removeCallbacks(listRefresh)
        binding.root.postDelayed(listRefresh, 400)
    }

    // A swipe up that keeps going carries on as a scrub in the app list: the home view is gone by then,
    // so this is the one place that still sees the finger.
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (::viewModel.isInitialized && viewModel.scrubActive) {
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> viewModel.scrubActive = false // stale, new gesture
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    viewModel.scrubTarget?.forwardScrub(ev.actionMasked, ev.rawX, ev.rawY)
                    viewModel.scrubActive = false
                    viewModel.swipeScrub = false // lifted before the list was there to take it
                    return true
                }
                else -> {
                    viewModel.scrubRawX = ev.rawX
                    viewModel.scrubRawY = ev.rawY
                    viewModel.scrubTarget?.forwardScrub(ev.actionMasked, ev.rawX, ev.rawY)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onStop() {
        viewModel.scrubActive = false
        isResumed = false
        // A restart for a new font, theme or text size is not leaving: stay on the screen that asked for it
        if (!isChangingConfigurations) backToHomeScreen()
        super.onStop()
    }

    override fun onUserLeaveHint() {
        backToHomeScreen()
        super.onUserLeaveHint()
    }

    override fun onNewIntent(intent: Intent?) {
        backToHomeScreen()
        viewModel.homePage = 0
        viewModel.goFirstPage.call()
        super.onNewIntent(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The manifest keeps a light / dark switch from rebuilding the screen, which suits a fixed theme.
        // Following the system, the screen has to be rebuilt to take the new colours.
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (night != shownNight && prefs.appTheme == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) recreate()
        shownNight = night
    }

    private fun initObservers(viewModel: MainViewModel) {
        viewModel.launcherResetFailed.observe(this) {
            openLauncherChooser(it)
        }
        viewModel.resetLauncherLiveData.observe(this) {
            if (isDefaultLauncher() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
                resetLauncherViaFakeActivity()
            else
                showLauncherSelector(Constants.REQUEST_CODE_LAUNCHER_SELECTOR)
        }
        viewModel.showDialog.observe(this) {
            when (it) {
                Constants.Dialog.HIDDEN -> showMessage(R.string.hidden_apps, R.string.hidden_apps_message)
                Constants.Dialog.KEYBOARD -> showMessage(R.string.app_name, R.string.keyboard_message)
            }
        }
    }

    private fun showMessage(title: Int, message: Int) {
        Sheet.dismissAll()
        val sheet = Sheet(this)
        sheet.title(getString(title))
        sheet.message(getString(message))
        sheet.buttons(getString(R.string.okay), {})
        sheet.show()
    }

    @SuppressLint("SourceLockedOrientationActivity")
    private fun setupOrientation() {
        if (isTablet(this) || Build.VERSION.SDK_INT == Build.VERSION_CODES.O)
            return
        // In Android 8.0, windowIsTranslucent cannot be used with screenOrientation=portrait
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    private fun backToHomeScreen() {
        if (viewModel.isPrivateSpaceToggling) return
        Sheet.dismissAll()
        if (navController.currentDestination?.id != R.id.mainFragment)
            navController.popBackStack(R.id.mainFragment, false)
    }

    private fun openLauncherChooser(resetFailed: Boolean) {
        if (resetFailed) {
            val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            startActivity(intent)
        }
    }

    override fun onDestroy() {
        Sheet.dismissAll()
        launcherAppsCallback?.let {
            getSystemService(LauncherApps::class.java).unregisterCallback(it)
        }
        profileReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            Constants.REQUEST_CODE_CONFIGURE_WIDGET ->
                viewModel.widgetConfigured.value = resultCode == Activity.RESULT_OK

            Constants.REQUEST_CODE_LAUNCHER_SELECTOR -> {
                if (resultCode == Activity.RESULT_OK)
                    resetLauncherViaFakeActivity()
            }
        }
    }
}
