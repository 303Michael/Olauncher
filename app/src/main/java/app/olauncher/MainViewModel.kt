package app.olauncher

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Build
import android.os.UserHandle
import android.os.UserManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.LaunchLog
import app.olauncher.data.Prefs
import app.olauncher.helper.SingleLiveEvent
import app.olauncher.helper.getAppsList
import app.olauncher.helper.getPrivateSpaceApps
import app.olauncher.helper.getPrivateSpaceUserHandle
import app.olauncher.helper.isOlauncherDefault
import app.olauncher.helper.isPrivateSpaceLocked
import app.olauncher.helper.showToast
import kotlinx.coroutines.launch

class MainViewModel(application: Application, private val state: SavedStateHandle) : AndroidViewModel(application) {

    // A widget being added, kept while its bind or setup screen is open: the home view (and the whole
    // activity, or even the process) can be rebuilt before the result comes back
    var pendingWidgetId: Int
        get() = state["pendingWidgetId"] ?: -1
        set(value) { state["pendingWidgetId"] = value }
    var pendingWidgetInfo: android.appwidget.AppWidgetProviderInfo?
        get() = state["pendingWidgetInfo"]
        set(value) { state["pendingWidgetInfo"] = value }
    var pendingWidgetCell: IntArray // page, column, row
        get() = state["pendingWidgetCell"] ?: intArrayOf(0, 0, 0)
        set(value) { state["pendingWidgetCell"] = value }

    // Grid home: where a picked app should land. Held here because the home view is
    // destroyed while the app list is open.
    var pendingPick: AppModel? = null
    var pendingTarget: IntArray? = null // -1 the dock, -2 a links widget
    var pendingLinksAt: FloatArray? = null // that links widget's page, x, y
    // Something chosen in the app list that is waiting for a spot to be tapped on the home screen
    var placeApp: AppModel? = null
    var placeWidget: android.appwidget.AppWidgetProviderInfo? = null
    // A swipe up from home that carries on as a scrub in the app list
    var scrubActive = false
    var scrubTarget: app.olauncher.ui.WaveSideBar? = null
    // Set when the scrub being carried over began as a swipe up, with where the finger was last seen
    var swipeScrub = false
    var scrubRawX = 0f
    var scrubRawY = 0f
    var homePage = 0 // grid home page currently shown, kept across the home view being rebuilt

    // Apps uninstalled while the launcher runs, as "package\nuser", waiting for the home to take them off.
    // A set, so several in a row all get through; the home takes them when it is free to change.
    private val removedPackages = LinkedHashSet<String>()
    /** Bumped when the home has something to catch up on: apps removed, or apps updated (new icons). */
    val homeEdits = MutableLiveData(0)

    fun packageRemoved(pkg: String, user: UserHandle) {
        removedPackages.add(pkg + "\n" + user)
        homeEdits.value = (homeEdits.value ?: 0) + 1
    }

    fun packageUpdated() {
        homeEdits.value = (homeEdits.value ?: 0) + 1
    }

    // Entries found under a new name at launch: "package\nuser\nold name" to the new one, for the home to fix
    private val movedEntries = LinkedHashMap<String, String>()

    /** Entries whose saved name went out of date, as (package, user, old name, new name); empties the queue. */
    fun takeMovedEntries(): List<List<String>> {
        val out = movedEntries.map { (k, v) -> k.split('\n') + v }
        movedEntries.clear()
        return out
    }

    /** The removed apps not yet taken off the home, as package to user string; empties the queue. */
    fun takeRemovedPackages(): List<Pair<String, String>> {
        val out = removedPackages.map { it.substringBefore('\n') to it.substringAfter('\n') }
        removedPackages.clear()
        return out
    }
    val goFirstPage = SingleLiveEvent<Unit?>()
    private val appContext by lazy { application.applicationContext }
    private val prefs = Prefs(appContext)

    val firstOpen = MutableLiveData<Boolean>()
    val refreshHome = MutableLiveData<Boolean>()
    val toggleDateTime = MutableLiveData<Unit>()
    val updateSwipeApps = MutableLiveData<Any>()
    val appList = MutableLiveData<List<AppModel>?>()
    val hiddenApps = MutableLiveData<List<AppModel>?>()
    val isOlauncherDefault = MutableLiveData<Boolean>()
    val launcherResetFailed = MutableLiveData<Boolean>()

    val privateSpaceApps = MutableLiveData<List<AppModel>?>()
    val privateSpaceLocked = MutableLiveData<Boolean>()
    val privateSpaceAvailable = MutableLiveData<Boolean>()

    // Suppress backToHomeScreen during Private Space lock/unlock auth
    var isPrivateSpaceToggling = false

    val showDialog = SingleLiveEvent<String>()
    /** Result of a widget setup screen that only the activity could start. */
    val widgetConfigured = SingleLiveEvent<Boolean>()
    val resetLauncherLiveData = SingleLiveEvent<Unit?>()
    // Home button for recents feature disabled
    // val showRecentApps = SingleLiveEvent<Unit?>()

    fun selectedApp(appModel: AppModel, flag: Int) {
        if (appModel is AppModel.PrivateSpaceHeader || appModel is AppModel.LetterHeader || appModel is AppModel.ActionRow) return
        when (flag) {
            Constants.FLAG_LAUNCH_APP -> {
                LaunchLog.record(appContext, appModel)
                when (appModel) {
                    is AppModel.PinnedShortcut -> launchShortcut(appModel)
                    is AppModel.App ->
                        launchApp(appModel.appPackage, appModel.activityClassName, appModel.user)

                    else -> {}
                }
            }

            Constants.FLAG_PICK_GRID, Constants.FLAG_PICK_DOCK -> pendingPick = appModel

            Constants.FLAG_HIDDEN_APPS -> {
                if (appModel is AppModel.App) {
                    launchApp(appModel.appPackage, appModel.activityClassName, appModel.user)
                }
            }


            Constants.FLAG_SET_SWIPE_LEFT_APP -> saveSwipeApp(appModel, isLeft = true)
            Constants.FLAG_SET_SWIPE_RIGHT_APP -> saveSwipeApp(appModel, isLeft = false)
        }
    }

    private fun launchShortcut(appModel: AppModel.PinnedShortcut) {
        val launcher = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val query = LauncherApps.ShortcutQuery().apply {
            setPackage(appModel.appPackage)
            setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        }
        try {
            val shortcut = launcher.getShortcuts(query, appModel.user)
                ?.find { it.id == appModel.shortcutId }
            if (shortcut == null) {
                appContext.showToast(appContext.getString(R.string.shortcut_not_found))
                return
            }
            launcher.startShortcut(shortcut, null, null)
        } catch (_: Exception) {
            appContext.showToast(appContext.getString(R.string.unable_to_open_shortcut))
        }
    }

    private fun saveSwipeApp(appModel: AppModel, isLeft: Boolean) {
        when (appModel) {
            is AppModel.PrivateSpaceHeader, is AppModel.LetterHeader, is AppModel.ActionRow -> return
            is AppModel.App -> {
                if (isLeft) {
                    prefs.appNameSwipeLeft = appModel.appLabel
                    prefs.appPackageSwipeLeft = appModel.appPackage
                    prefs.appUserSwipeLeft = appModel.user.toString()
                    prefs.appActivityClassNameSwipeLeft = appModel.activityClassName
                    prefs.isShortcutSwipeLeft = false
                    prefs.shortcutIdSwipeLeft = ""
                } else {
                    prefs.appNameSwipeRight = appModel.appLabel
                    prefs.appPackageSwipeRight = appModel.appPackage
                    prefs.appUserSwipeRight = appModel.user.toString()
                    prefs.appActivityClassNameRight = appModel.activityClassName
                    prefs.isShortcutSwipeRight = false
                    prefs.shortcutIdSwipeRight = ""
                }
            }

            is AppModel.PinnedShortcut -> {
                if (isLeft) {
                    prefs.appNameSwipeLeft = appModel.appLabel
                    prefs.appPackageSwipeLeft = appModel.appPackage
                    prefs.appUserSwipeLeft = appModel.user.toString()
                    prefs.appActivityClassNameSwipeLeft = null
                    prefs.isShortcutSwipeLeft = true
                    prefs.shortcutIdSwipeLeft = appModel.shortcutId
                } else {
                    prefs.appNameSwipeRight = appModel.appLabel
                    prefs.appPackageSwipeRight = appModel.appPackage
                    prefs.appUserSwipeRight = appModel.user.toString()
                    prefs.appActivityClassNameRight = null
                    prefs.isShortcutSwipeRight = true
                    prefs.shortcutIdSwipeRight = appModel.shortcutId
                }
            }
        }
        updateSwipeApps()
    }

    fun firstOpen(value: Boolean) {
        firstOpen.postValue(value)
    }

    fun refreshHome(appCountUpdated: Boolean) {
        refreshHome.value = appCountUpdated
    }

    fun toggleDateTime() {
        toggleDateTime.postValue(Unit)
    }

    private fun updateSwipeApps() {
        updateSwipeApps.postValue(Unit)
    }

    private fun launchApp(packageName: String, activityClassName: String?, userHandle: UserHandle) {
        val launcher = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val activityInfo = launcher.getActivityList(packageName, userHandle)

        val isActivityValid = activityClassName.isNullOrBlank().not()
                && activityInfo.any { it.componentName.className == activityClassName }

        val component = if (isActivityValid)
            ComponentName(packageName, activityClassName)
        else {
            when (activityInfo.size) {
                0 -> {
                    appContext.showToast(appContext.getString(R.string.app_not_found))
                    return
                }

                // The saved entry is gone (an update renamed it): the app's main one, which the system lists first
                else -> ComponentName(packageName, activityInfo[0].name)
            }.also {
                prefs.updateAppActivityClassName(packageName, it.className)
                movedEntries[packageName + "\n" + userHandle + "\n" + activityClassName.orEmpty()] = it.className
                homeEdits.value = (homeEdits.value ?: 0) + 1
            }
        }

        try {
            launcher.startMainActivity(component, userHandle, null, null)
        } catch (e: SecurityException) {
            try {
                launcher.startMainActivity(component, android.os.Process.myUserHandle(), null, null)
            } catch (e: Exception) {
                appContext.showToast(appContext.getString(R.string.unable_to_open_app))
            }
        } catch (e: Exception) {
            appContext.showToast(appContext.getString(R.string.unable_to_open_app))
        }
    }

    fun getAppList(includeHiddenApps: Boolean = false) {
        viewModelScope.launch {
            val apps = getAppsList(appContext, prefs, includeRegularApps = true, includeHiddenApps)
            appList.value = apps
        }
        getPrivateSpaceAppList()
    }

    fun getHiddenApps() {
        viewModelScope.launch {
            hiddenApps.value =
                getAppsList(appContext, prefs, includeRegularApps = false, includeHiddenApps = true)
        }
    }

    fun isOlauncherDefault() {
        isOlauncherDefault.value = isOlauncherDefault(appContext)
    }

    fun getPrivateSpaceAppList() {
        viewModelScope.launch {
            val handle = getPrivateSpaceUserHandle(appContext)
            privateSpaceAvailable.value = handle != null
            if (handle != null) {
                privateSpaceLocked.value = isPrivateSpaceLocked(appContext, handle)
                privateSpaceApps.value = getPrivateSpaceApps(appContext, prefs)
            } else {
                privateSpaceLocked.value = true
                privateSpaceApps.value = emptyList()
            }
        }
    }

    fun openPrivateSpaceSettings() {
        try {
            val intent = Intent("android.settings.PRIVATE_SPACE_SETTINGS")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
            } catch (_: Exception) {
                appContext.showToast(appContext.getString(R.string.unable_to_open_app))
            }
        }
    }

    fun togglePrivateSpaceLock() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val handle = getPrivateSpaceUserHandle(appContext) ?: return
        try {
            isPrivateSpaceToggling = true
            val userManager = appContext.getSystemService(Context.USER_SERVICE) as UserManager
            val currentlyLocked = userManager.isQuietModeEnabled(handle)
            userManager.requestQuietModeEnabled(!currentlyLocked, handle)
        } catch (e: Exception) {
            isPrivateSpaceToggling = false
            e.printStackTrace()
        }
    }

}
