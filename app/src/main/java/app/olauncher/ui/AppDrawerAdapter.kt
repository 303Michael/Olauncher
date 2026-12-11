package app.olauncher.ui

import android.content.Context
import android.os.UserHandle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filterable
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.helper.getColorFromAttr
import app.olauncher.databinding.AdapterAppDrawerBinding
import app.olauncher.databinding.AdapterLetterHeaderBinding
import app.olauncher.databinding.AdapterPrivateSpaceHeaderBinding
import app.olauncher.helper.appLabelMatches

class AppDrawerAdapter(
    private var flag: Int,
    private val appLabelGravity: Int,
    private val appClickListener: (AppModel) -> Unit,
    private val appMenuListener: (AppModel) -> Unit,
    private val privateSpaceToggleListener: () -> Unit = {},
    private val privateSpaceSettingsListener: () -> Unit = {},
    private val minTapWidthDp: Int = 112,
    private val displayMode: Int = 0,
    private val navScalePct: Int = 100,
    private val listScalePct: Int = 100,
    private val spacingDp: Int = -1,
    private val appToHomeListener: ((AppModel) -> Unit)? = null,
) : ListAdapter<AppModel, RecyclerView.ViewHolder>(DIFF_CALLBACK), Filterable {

    companion object {
        const val VIEW_TYPE_APP = 0
        const val VIEW_TYPE_PRIVATE_HEADER = 1
        const val VIEW_TYPE_LETTER_HEADER = 2
        const val VIEW_TYPE_ACTION = 3

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AppModel>() {
            override fun areItemsTheSame(oldItem: AppModel, newItem: AppModel): Boolean = when {
                oldItem is AppModel.App && newItem is AppModel.App ->
                    oldItem.appPackage == newItem.appPackage && oldItem.user == newItem.user

                oldItem is AppModel.PinnedShortcut && newItem is AppModel.PinnedShortcut ->
                    oldItem.identity == newItem.identity

                oldItem is AppModel.PrivateSpaceHeader && newItem is AppModel.PrivateSpaceHeader -> true

                oldItem is AppModel.LetterHeader && newItem is AppModel.LetterHeader ->
                    oldItem.letter == newItem.letter

                oldItem is AppModel.ActionRow && newItem is AppModel.ActionRow ->
                    oldItem.action == newItem.action

                else -> false
            }

            override fun areContentsTheSame(oldItem: AppModel, newItem: AppModel): Boolean =
                oldItem == newItem
        }
    }

    private var autoLaunch = true
    private var isBangSearch = false
    private var autoLaunchedQuery: String? = null
    var allowAutoLaunch = true
    private val appFilter = createAppFilter()
    private val myUserHandle = android.os.Process.myUserHandle()

    // Fired after the displayed list changes, so the A-Z scrubber can refresh.
    var onListChanged: (() -> Unit)? = null

    var appsList: MutableList<AppModel> = mutableListOf()

    /** Tap on an [AppModel.ActionRow]: its action name. */
    var onAction: ((String) -> Unit)? = null

    /** Favorites and suggestions, picked from the list, to head it. */
    var topApps: ((List<AppModel>) -> List<AppModel>)? = null

    /** Used for the labels of the launcher's own section at the end of the list. */
    var labelContext: Context? = null

    /** Show a plain list (e.g. recently installed apps) in place of the normal one; the filter brings the normal one back. */
    fun showPlain(items: List<AppModel>) {
        parkedList = null
        appFilteredList = items.toMutableList()
        submitList(appFilteredList) { onListChanged?.invoke() }
    }
    var appFilteredList: MutableList<AppModel> = mutableListOf()

    // While scrubbing with "show only the touched letter", the full list is parked here
    private var parkedList: MutableList<AppModel>? = null

    /** Show just one letter's section (header and its apps). [showAll] puts the full list back. */
    fun showOnlyLetter(letter: String) {
        val full = parkedList ?: currentList.toMutableList().also { parkedList = it }
        val start = full.indexOfFirst { it is AppModel.LetterHeader && it.letter == letter }
        if (start < 0) return
        var end = full.size
        for (i in start + 1 until full.size) if ((full[i] as? AppModel.LetterHeader)?.letter?.isNotEmpty() == true || full[i] is AppModel.PrivateSpaceHeader) { end = i; break }
        appFilteredList = full.subList(start, end).toMutableList()
        submitList(appFilteredList)
    }

    /** Put the full list back; [done] runs once the list on screen has actually been swapped. */
    fun showAll(done: () -> Unit = {}) {
        val full = parkedList ?: return
        parkedList = null
        appFilteredList = full
        submitList(full) { done() }
    }

    override fun getItemViewType(position: Int): Int {
        // Rows come from the list on screen: appFilteredList can be a step ahead while a new list is being diffed
        return when (currentList.getOrNull(position)) {
            is AppModel.PrivateSpaceHeader -> VIEW_TYPE_PRIVATE_HEADER
            is AppModel.LetterHeader -> VIEW_TYPE_LETTER_HEADER
            is AppModel.ActionRow -> VIEW_TYPE_ACTION
            else -> VIEW_TYPE_APP
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val holder = when (viewType) {
            VIEW_TYPE_PRIVATE_HEADER -> PrivateSpaceHeaderViewHolder(
                AdapterPrivateSpaceHeaderBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )

            VIEW_TYPE_ACTION -> ActionViewHolder(
                // Same look as an app row: the app text style, padding and colour
                android.widget.TextView(parent.context, null, 0, R.style.TextLarge).apply {
                    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
                    val d = resources.displayMetrics.density
                    val v = if (spacingDp >= 0) (spacingDp * d).toInt() else resources.getDimensionPixelSize(R.dimen.app_padding_vertical)
                    setPadding((24 * d).toInt(), v, (24 * d).toInt(), v)
                    maxLines = 1
                    typeface = Fonts.typeface(Prefs(parent.context))
                }
            )

            VIEW_TYPE_LETTER_HEADER -> LetterHeaderViewHolder(
                AdapterLetterHeaderBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )

            else -> ViewHolder(
                AdapterAppDrawerBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )
        }
        Fonts.applyImported(Prefs(parent.context), holder.itemView)
        return holder
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        try {
            if (position == RecyclerView.NO_POSITION) return
            val appModel = currentList.getOrNull(position) ?: return
            when (holder) {
                is PrivateSpaceHeaderViewHolder -> {
                    holder.bind(
                        appLabelGravity,
                        privateSpaceToggleListener,
                        privateSpaceSettingsListener,
                    )
                }

                is ActionViewHolder -> {
                    val row = appModel as AppModel.ActionRow
                    holder.tv.text = row.appLabel
                    holder.tv.gravity = appLabelGravity
                    if (holder.baseSize == 0f) holder.baseSize = holder.tv.textSize
                    holder.tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, holder.baseSize * listScalePct / 100f)
                    holder.tv.setOnClickListener { onAction?.invoke(row.action) }
                }

                is LetterHeaderViewHolder -> holder.bind(
                    (appModel as AppModel.LetterHeader).title,
                    appLabelGravity,
                    navScalePct,
                )

                is ViewHolder -> holder.bind(
                    appLabelGravity,
                    (minTapWidthDp * holder.itemView.resources.displayMetrics.density).toInt(),
                    displayMode,
                    myUserHandle,
                    appModel,
                    appClickListener,
                    appMenuListener,
                    appToHomeListener,
                    listScalePct,
                    if (spacingDp >= 0) (spacingDp * holder.itemView.resources.displayMetrics.density).toInt()
                    else holder.itemView.resources.getDimensionPixelSize(R.dimen.app_padding_vertical),
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun getFilter(): Filter = this.appFilter

    private fun createAppFilter(): Filter {
        return object : Filter() {
            override fun performFiltering(charSearch: CharSequence?): FilterResults {
                isBangSearch = charSearch?.startsWith("!") ?: false
                autoLaunch = allowAutoLaunch && (charSearch?.startsWith(" ")?.not() ?: true)

                val appFilteredList = (if (charSearch.isNullOrBlank()) withLetterHeaders(appsList)
                else appsList.filter { app ->
                    app !is AppModel.PrivateSpaceHeader && appLabelMatches(app.appLabel, charSearch)
                } as MutableList<AppModel>)

                val filterResults = FilterResults()
                filterResults.values = appFilteredList
                return filterResults
            }

            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                results?.values?.let {
                    val items = it as MutableList<AppModel>
                    parkedList = null
                    appFilteredList = items
                    submitList(appFilteredList) {
                        autoLaunch(constraint?.toString())
                        onListChanged?.invoke()
                    }
                }
            }
        }
    }

    private fun autoLaunch(query: String?) {
        // App list refreshes re-run the current query, so launch only once until it changes
        if (query == autoLaunchedQuery) return
        autoLaunchedQuery = null
        try {
            if (itemCount == 1
                && autoLaunch
                && isBangSearch.not()
                && flag == Constants.FLAG_LAUNCH_APP
                && appFilteredList.isNotEmpty()
                && appFilteredList[0] !is AppModel.PrivateSpaceHeader
                // Skip the empty bottom-padding item, left alone when the app list is empty
                && appFilteredList[0].appPackage.isNotEmpty()
            ) {
                autoLaunchedQuery = query
                appClickListener(appFilteredList[0])
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** The list to show and search. [show] false leaves the screen to a filter run that follows. */
    fun setAppList(appsList: MutableList<AppModel>, show: Boolean = true) {
        // Add empty app for bottom padding in recyclerview and assign to list
        appsList.add(
            AppModel.App(
                appLabel = "",
                key = null,
                appPackage = "",
                activityClassName = "",
                isNew = false,
                user = android.os.Process.myUserHandle()
            )
        )
        this.appsList = appsList
        if (!show) return
        parkedList = null
        this.appFilteredList = withLetterHeaders(appsList)
        submitList(appFilteredList) { onListChanged?.invoke() }
    }

    /** An item of the full list, even while only one letter's section is showing. */
    fun fullListItem(position: Int): AppModel? = (parkedList ?: currentList).getOrNull(position)

    /** Section letter -> adapter position, in display order. Empty while searching. */
    fun letterPositions(): LinkedHashMap<String, Int> {
        val map = LinkedHashMap<String, Int>()
        (parkedList ?: currentList).forEachIndexed { i, item ->
            if (item is AppModel.LetterHeader && item.letter.isNotEmpty()) map[item.letter] = i // no letter: the Suggested heading
        }
        return map
    }

    // Insert an A-Z section header before each new first letter. Only the main
    // launch list gets headers, and none go into the Private Space section.
    private fun withLetterHeaders(apps: MutableList<AppModel>): MutableList<AppModel> {
        if (flag != Constants.FLAG_LAUNCH_APP && flag != Constants.FLAG_PICK_GRID && flag != Constants.FLAG_PICK_DOCK &&
            flag != Constants.FLAG_SET_SWIPE_LEFT_APP && flag != Constants.FLAG_SET_SWIPE_RIGHT_APP) return apps
        val result = mutableListOf<AppModel>()
        var lastLetter: String? = null
        var inPrivateSpace = false
        // They appear again under their letter below; searching goes through the plain list, so no doubles there
        val top = if (flag == Constants.FLAG_LAUNCH_APP) topApps?.invoke(apps).orEmpty() else emptyList()
        if (top.isNotEmpty()) {
            result.add(AppModel.LetterHeader("★"))
            result.addAll(top)
        }
        for (app in apps) {
            if (app is AppModel.PrivateSpaceHeader) inPrivateSpace = true
            if (!inPrivateSpace && app.appLabel.isNotEmpty()) {
                val first = app.appLabel.first()
                val letter = if (first.isLetter()) first.uppercaseChar().toString() else "#"
                if (letter != lastLetter) {
                    result.add(AppModel.LetterHeader(letter))
                    lastLetter = letter
                }
            }
            result.add(app)
        }
        // Like Niagara: the launcher's own section at the very end
        if (flag == Constants.FLAG_LAUNCH_APP) {
            val ctx = labelContext
            result.add(AppModel.LetterHeader("•", ctx?.getString(R.string.app_name) ?: "Launcher"))
            result.add(AppModel.ActionRow("recent", ctx?.getString(R.string.recently_installed) ?: "Recently installed"))
            result.add(AppModel.ActionRow("hidden", ctx?.getString(R.string.hidden_apps) ?: "Hidden apps"))
            result.add(AppModel.ActionRow("settings", ctx?.getString(R.string.grid_settings) ?: "Settings"))
        }
        return result
    }

    fun launchFirstInList() {
        val first = appFilteredList.firstOrNull {
            it !is AppModel.PrivateSpaceHeader && it !is AppModel.LetterHeader && it.appPackage.isNotEmpty()
        }
        if (first != null) appClickListener(first)
    }

    class ActionViewHolder(val tv: android.widget.TextView) : RecyclerView.ViewHolder(tv) {
        var baseSize = 0f
    }

    class LetterHeaderViewHolder(private val binding: AdapterLetterHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        private var baseSize = 0f

        fun bind(letter: String, appLabelGravity: Int, scalePct: Int = 100) = with(binding.letterHeader) {
            if (baseSize == 0f) baseSize = textSize
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, baseSize * scalePct / 100f)
            text = letter
            gravity = appLabelGravity
        }
    }

    class PrivateSpaceHeaderViewHolder(private val binding: AdapterPrivateSpaceHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(
            appLabelGravity: Int,
            toggleListener: () -> Unit,
            settingsListener: () -> Unit,
        ) = with(binding) {
            privateSpaceTitle.gravity = appLabelGravity
            privateSpaceTitle.setOnClickListener { toggleListener() }
            privateSpaceTitle.setOnLongClickListener {
                settingsListener()
                true
            }
        }
    }

    class ViewHolder(private val binding: AdapterAppDrawerBinding) :
        RecyclerView.ViewHolder(binding.root) {
        private var baseTitleSize = 0f

        fun bind(
            appLabelGravity: Int,
            minTapWidthPx: Int,
            displayMode: Int,
            myUserHandle: UserHandle,
            appModel: AppModel,
            clickListener: (AppModel) -> Unit,
            menuListener: (AppModel) -> Unit,
            toHomeListener: ((AppModel) -> Unit)? = null,
            scalePct: Int = 100,
            padV: Int = 0,
        ) = with(binding) {
            if (baseTitleSize == 0f) baseTitleSize = appTitle.textSize
            appTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, baseTitleSize * scalePct / 100f)
            // Show indicators in title based on app type and state
            val iconOnly = displayMode == 2 && appModel is AppModel.App
            appTitle.text = if (iconOnly) "" else buildString {
                append(appModel.appLabel)
                if (appModel.isNew) append(" ✦")
            }
            appTitle.contentDescription = appModel.appLabel
            val icon = if (displayMode != 0 && appModel.appPackage.isNotEmpty())
                AppIcons.load(root.context, appModel) else null
            if (icon != null) {
                val size = (root.resources.displayMetrics.density * 36).toInt()
                icon.setBounds(0, 0, size, size)
                appTitle.setCompoundDrawablesRelative(icon, null, null, null)
                appTitle.compoundDrawablePadding = if (iconOnly) 0 else (root.resources.displayMetrics.density * 16).toInt()
            } else {
                appTitle.setCompoundDrawablesRelative(null, null, null, null)
            }
            // Icon only: each icon sits in the middle of its cell of the grid, with the spacing all round it
            val side = if (iconOnly) padV else (24 * root.resources.displayMetrics.density).toInt()
            appTitle.setPadding(side, padV, side, padV)
            appTitle.gravity = if (iconOnly) android.view.Gravity.CENTER else appLabelGravity
            appTitle.minWidth = if (iconOnly) 0 else minTapWidthPx
            // The title only spans its own text (plus a minimum width), so a tap in the
            // blank space beside an app name does nothing. Keep it aligned as configured.
            (appTitle.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let {
                it.gravity = if (iconOnly) android.view.Gravity.CENTER_HORIZONTAL else appLabelGravity
                appTitle.layoutParams = it
            }
            otherProfileIndicator.isVisible = appModel.user != myUserHandle

            appTitle.setOnClickListener { clickListener(appModel) }

            // Hold and drag sends the app to the home screen; hold and let go opens its menu
            var down = false
            var longFired = false
            var startX = 0f
            var startY = 0f
            val slop = android.view.ViewConfiguration.get(root.context).scaledTouchSlop * 2
            appTitle.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        startX = e.rawX; startY = e.rawY; down = true; longFired = false
                    }
                    android.view.MotionEvent.ACTION_MOVE ->
                        if (longFired && toHomeListener != null &&
                            (Math.abs(e.rawX - startX) > slop || Math.abs(e.rawY - startY) > slop)
                        ) {
                            longFired = false
                            toHomeListener(appModel)
                        }
                    android.view.MotionEvent.ACTION_UP -> {
                        down = false
                        if (longFired) { longFired = false; menuListener(appModel) }
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> { down = false; longFired = false }
                }
                false
            }

            appTitle.setOnLongClickListener {
                if (appModel.appPackage.isEmpty()) return@setOnLongClickListener false
                // A screen reader long-presses without touching, so there is no release to wait for
                if (!down) menuListener(appModel) else {
                    longFired = true
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    // Stop the list from scrolling away the drag that may follow
                    appTitle.parent?.requestDisallowInterceptTouchEvent(true)
                }
                true
            }
        }
    }
}
