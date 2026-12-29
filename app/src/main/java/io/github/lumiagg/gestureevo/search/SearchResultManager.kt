package io.github.lumiagg.gestureevo.search

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.TextView
import android.net.Uri
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.datastore.preferences.core.Preferences
import androidx.interpolator.view.animation.FastOutLinearInInterpolator
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.drake.brv.utils.bindingAdapter
import com.drake.brv.utils.models
import com.drake.brv.utils.setup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityQuickSearchBinding
import io.github.lumiagg.gestureevo.databinding.SearchResultItemBinding
import io.github.lumiagg.gestureevo.databinding.SearchResultPasteImageItemBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.SearchResultPinModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.db.getHiddenSearchResultDao
import io.github.lumiagg.gestureevo.db.getSearchResultPinDao
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.gesture.ui.RoundImageTextView
import io.github.lumiagg.gestureevo.inspire.InspireHelperUtils
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_BOTTOM_INPUT_LAYOUT
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_LONG_PRESS_APP_FREEZE
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_RESULT_DOUBLE_COLUMN
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_SEARCH_CONTACT
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_SEARCH_DYNAMIC_SHORTCUTS
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_SEARCH_HISTORY
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_SEARCH_SETTINGS_SHORTCUTS
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_SHOW_CLIPBOARD_CONTENT
import io.github.lumiagg.gestureevo.settings.SettingsActivity
import io.github.lumiagg.gestureevo.ui.ActionTextMenuItem
import io.github.lumiagg.gestureevo.utils.ActionProxy
import io.github.lumiagg.gestureevo.utils.ClipboardUtils
import io.github.lumiagg.gestureevo.utils.PhoneDetector
import io.github.lumiagg.gestureevo.utils.PhoneDetector.PhoneMatch
import io.github.lumiagg.gestureevo.utils.PinyinUtils
import io.github.lumiagg.gestureevo.utils.SettingsSnapshotCache
import io.github.lumiagg.gestureevo.utils.ToastHelper
import io.github.lumiagg.gestureevo.utils.UrlDetector
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.setAppIcon
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.fitPreviewSampleSize
import io.github.lumiagg.gestureevo.utils.uriBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ln1p

class SearchResultManager(
    private val activity: QuickSearchActivity,
    private val binding: ActivityQuickSearchBinding
) {
    private val uiDispatcher = Dispatchers.Main.immediate
    private val computeDispatcher = Dispatchers.Default
    private val ioDispatcher = Dispatchers.IO
    private val imageLoadMutex = Mutex()
    private val imageJobs = WeakHashMap<View, Job>()
    private var dynamicShortcutSearch = DynamicShortcutSearch(activity)

    private var contactSearchRequested = false
    private var contactSearchEnabled = false
    private var contactObserver: Job? = null
    private var settingsShortcutsSearchEnabled = false
    private var dynamicShortcutSearchEnabled = true
    private var searchHistoryEnabled = true
    private var bottomInputLayoutEnabled = false
    private var resultDoubleColumnEnabled = false
    private var resultGridLayout: SearchResultGridLayout? = null
    private var resultMenu: SearchResultMenu? = null
    private var resultMenuJob: Job? = null
    private var showClipboardContentEnabled = true
    private val lifecycleScope: LifecycleCoroutineScope
        get() = activity.lifecycleScope

    // State management
    private val initMutex = Mutex()
    private val resultPinMutex = Mutex()
    private var cachedPinQuery: String? = null
    private var cachedPinOrder: Map<String, Int> = emptyMap()
    private var displayedPinOrder: Map<String, Int> = emptyMap()
    private var hiddenResultKeys: Set<String> = emptySet()

    // A cancelled initialization job can finish before its sibling search is cancelled.
    private val resultsReady = CompletableDeferred<Unit>()
    private var searchTask: SearchTask? = null
    private var lastResults: List<SearchResult> = emptyList()
    private var lastResultsQuery: String = ""
    private var lastRenderedResults: List<SearchResult>? = null
    private var frozenApps = emptySet<String>()
    private var panelHeightAnimator: ValueAnimator? = null
    private var isTransitioning = false
    private var pendingResults: List<SearchResult>? = null
    private var revealFrom = Int.MAX_VALUE
    private var revealProgress = 1f
    private var lastAvailablePanelHeight = -1
    private val freezeAppearanceAttachListener = object : RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) {
            displayedAppResult(view)?.let { bindAppFreezeAppearance(view, it) }
        }

        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }
    private val availableSpaceLayoutListener =
        View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            onAvailableSpaceChanged()
        }
    private val panelHeightInterpolator = FastOutSlowInInterpolator()
    private val panelCollapseInterpolator = FastOutLinearInInterpolator()
    private val gestureActionSearchCache = ConcurrentHashMap<String, List<String>>()
    private val appSearchNormalizeRegex = Regex("[\\s\\n\\r\\t_\\-./\\\\]+")

    private data class SearchTask(
        val query: String,
        val job: Job,
        val firstResultReady: Deferred<Unit>
    )

    data class QueryAnalysis(
        val text: String,
        val urls: List<String>,
        val phoneMatches: List<PhoneMatch>
    )

    companion object {
        private const val RESULT_DOUBLE_COLUMN_SPAN_COUNT = 2
        private const val RESULT_VIEW_CACHE_SIZE = 12
    }

    fun initialize(
        preferences: Preferences? = null,
        firstFrame: Deferred<Unit>? = null,
        inputWindowReady: Deferred<Unit>? = null
    ) {
        bindAvailableSpaceListener()
        onAvailableSpaceChanged()
        lifecycleScope.launch(uiDispatcher) {
            initMutex.withLock {
                if (resultsReady.isCompleted) return@launch

                initConfigData(preferences ?: activity.settingsStore.data.first())
                hiddenResultKeys = withContext(ioDispatcher) {
                    getHiddenSearchResultDao().getKeys().toHashSet()
                }
                firstFrame?.await()
                inputWindowReady?.await()
                initResultRecycler()
                binding.resultRecycler.addOnChildAttachStateChangeListener(freezeAppearanceAttachListener)
                activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        observeContactsIfEnabled()
                        // The previous visit's Enter action may reference a deleted contact.
                        if (resultsReady.isCompleted && contactSearchEnabled) {
                            val text = binding.searchInput.text?.toString().orEmpty()
                            if (text.isNotBlank()) updateSearchResults(text)
                        }
                    }

                    override fun onResume(owner: LifecycleOwner) {
                        refreshContactAccess()
                    }

                    override fun onStop(owner: LifecycleOwner) {
                        contactObserver?.cancel()
                        contactObserver = null
                        resultMenuJob?.cancel()
                        resultMenu?.dismiss()
                        dynamicShortcutSearch = DynamicShortcutSearch(activity)
                    }

                    override fun onDestroy(owner: LifecycleOwner) {
                        panelHeightAnimator?.cancel()
                        binding.resultRecycler.removeOnChildAttachStateChangeListener(freezeAppearanceAttachListener)
                        binding.searchContainer.removeOnLayoutChangeListener(availableSpaceLayoutListener)
                        binding.topSearchCard.removeOnLayoutChangeListener(availableSpaceLayoutListener)
                        binding.bottomEngineCard.removeOnLayoutChangeListener(availableSpaceLayoutListener)
                        binding.searchBottomBar.removeOnLayoutChangeListener(availableSpaceLayoutListener)
                    }
                })

                resultsReady.complete(Unit)
                observeHiddenResults()
                observeSearchSettings()
            }
        }
    }

    private fun initConfigData(preferences: Preferences) {
        contactSearchRequested = preferences.readKey(KEY_SEARCH_CONTACT, false)
        contactSearchEnabled = contactSearchRequested
        refreshContactAccess()
        settingsShortcutsSearchEnabled =
            preferences.readKey(KEY_SEARCH_SETTINGS_SHORTCUTS, false)
        dynamicShortcutSearchEnabled = preferences.readKey(KEY_SEARCH_DYNAMIC_SHORTCUTS, true)
        searchHistoryEnabled = preferences.readKey(KEY_SEARCH_HISTORY, true)
        bottomInputLayoutEnabled = preferences.readKey(KEY_BOTTOM_INPUT_LAYOUT, false)
        resultDoubleColumnEnabled = preferences.readKey(KEY_RESULT_DOUBLE_COLUMN, false)
        showClipboardContentEnabled = preferences.readKey(KEY_SHOW_CLIPBOARD_CONTENT, true)
    }

    private fun observeHiddenResults() {
        lifecycleScope.launch(uiDispatcher) {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                getHiddenSearchResultDao().observeKeys().collect { keys ->
                    val newKeys = keys.toHashSet()
                    if (newKeys != hiddenResultKeys) {
                        hiddenResultKeys = newKeys
                        updateSearchResults(binding.searchInput.text?.toString().orEmpty())
                    }
                }
            }
        }
    }

    private fun observeSearchSettings() {
        lifecycleScope.launch(uiDispatcher) {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                activity.settingsStore.data.collect { preferences ->
                    contactSearchRequested = preferences.readKey(KEY_SEARCH_CONTACT, false)
                    refreshContactAccess()
                    val enabled = preferences.readKey(KEY_SEARCH_DYNAMIC_SHORTCUTS, true)
                    if (enabled != dynamicShortcutSearchEnabled) {
                        dynamicShortcutSearchEnabled = enabled
                        updateSearchResults(binding.searchInput.text?.toString().orEmpty())
                    }
                }
            }
        }
    }

    private fun observeContactsIfEnabled() {
        if (!contactSearchEnabled || contactObserver?.isActive == true ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        contactObserver = lifecycleScope.launch(uiDispatcher, start = CoroutineStart.UNDISPATCHED) {
            ContactSearchHelper.observeContacts(activity.applicationContext).collect {
                val text = binding.searchInput.text?.toString().orEmpty()
                if (text.isNotBlank()) updateSearchResults(text)
            }
        }
    }

    internal fun refreshContactAccess() {
        val enabled = contactSearchRequested && ContactSearchHelper.hasContactPermission(activity)
        if (enabled == contactSearchEnabled) return
        contactSearchEnabled = enabled
        if (enabled) {
            observeContactsIfEnabled()
            val query = binding.searchInput.text?.toString().orEmpty()
            if (query.isNotBlank()) updateSearchResults(query)
            return
        }
        contactObserver?.cancel()
        contactObserver = null
        lifecycleScope.launch { ContactSearchHelper.clearUnavailableContacts(activity.applicationContext) }
        if (lastResults.any { it is SearchResult.ContactResult } ||
            lastRenderedResults.orEmpty().any { it is SearchResult.ContactResult }) {
            lastResults = lastResults.filterNot { it is SearchResult.ContactResult }
            transitionResults(lastResults, skipFadeOut = true)
        }
    }

    private fun canUseContact(): Boolean {
        if (contactSearchEnabled) refreshContactAccess()
        return contactSearchEnabled
    }

    suspend fun initResultRecycler() {
        resultGridLayout = if (resultDoubleColumnEnabled) SearchResultGridLayout(activity, binding.resultRecycler) else null
        binding.resultRecycler.layoutManager = if (resultDoubleColumnEnabled) {
            GridLayoutManager(activity, RESULT_DOUBLE_COLUMN_SPAN_COUNT).apply {
                reverseLayout = bottomInputLayoutEnabled
                spanSizeLookup = resultGridLayout!!.spanSizeLookup
            }
        } else {
            LinearLayoutManager(activity).apply {
                reverseLayout = bottomInputLayoutEnabled
            }
        }
        if (bottomInputLayoutEnabled) {
            binding.resultRecycler.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) {
                    (binding.resultRecycler.layoutManager as? LinearLayoutManager)
                        ?.scrollToPositionWithOffset(0, 0)
                }
            }
        }
        applyPanelHeight(binding.resultPanel, 0)
        binding.resultRecycler.itemAnimator = null
        binding.resultRecycler.setItemViewCacheSize(RESULT_VIEW_CACHE_SIZE)
        binding.resultRecycler.addRecyclerListener { holder -> imageJobs.remove(holder.itemView)?.cancel() }
        binding.resultRecycler.setup {
            val resultItemLayout = if (resultDoubleColumnEnabled) {
                R.layout.search_result_grid_item
            } else {
                R.layout.search_result_item
            }
            addType<SearchResult.AppResult>(resultItemLayout)
            addType<SearchResult.ShortcutResult>(resultItemLayout)
            addType<SearchResult.ContactResult>(resultItemLayout)
            addType<SearchResult.HistoryResult>(resultItemLayout)
            addType<SearchResult.ClearHistoryAction>(resultItemLayout)
            addType<SearchResult.UrlResult>(resultItemLayout)
            addType<SearchResult.PhoneResult>(resultItemLayout)
            addType<SearchResult.PasteResult>(resultItemLayout)
            addType<SearchResult.PasteImageResult>(R.layout.search_result_paste_image_item)
            addType<SearchResult.GestureActionResult>(resultItemLayout)
            addType<SearchResult.AppSettingsResult>(resultItemLayout)

            onBind {
                imageJobs.remove(itemView)?.cancel()
                val model = getModel<SearchResult>()
                itemView.alpha = if (bindingAdapterPosition >= revealFrom) revealProgress else 1f
                when (model) {
                    is SearchResult.AppResult -> bindAppResult(itemView, model)
                    is SearchResult.ContactResult -> bindContactResult(itemView, model)
                    is SearchResult.ShortcutResult -> bindShortcutResult(itemView, model)
                    is SearchResult.HistoryResult -> bindHistoryResult(itemView, model)
                    is SearchResult.ClearHistoryAction -> bindClearHistoryAction(itemView)
                    is SearchResult.UrlResult -> bindUrlResult(itemView, model)
                    is SearchResult.PhoneResult -> bindPhoneResult(itemView, model)
                    is SearchResult.PasteResult -> bindPasteResult(itemView, model)
                    is SearchResult.PasteImageResult -> bindPasteImageResult(itemView, model)
                    is SearchResult.GestureActionResult -> bindGestureActionResult(itemView, model)
                    is SearchResult.AppSettingsResult -> bindAppSettingsResult(itemView)
                }
                bindAppFreezeAppearance(itemView, model as? SearchResult.AppResult)
                val functionIcon = itemView.findViewById<RoundImageTextView?>(R.id.function_icon)
                val hasMenu = when (model) {
                    is SearchResult.ClearHistoryAction, is SearchResult.PasteImageResult -> false
                    is SearchResult.ShortcutResult -> !model.uri.isNullOrBlank()
                    else -> true
                }
                functionIcon?.visibility = if (hasMenu) View.VISIBLE else View.GONE
                if (hasMenu) {
                    functionIcon?.setImage(R.drawable.baseline_menu_24)
                    functionIcon?.setTint()
                }
                if (model !is SearchResult.PasteImageResult) {
                    resultGridLayout?.bind(itemView, model, bindingAdapterPosition)
                }
            }

            onClick(R.id.result_container) {
                when (val result = getModel<SearchResult>()) {
                    is SearchResult.AppResult -> openApp(result.app, false)
                    is SearchResult.ShortcutResult -> openShortcut(result, false)
                    is SearchResult.ContactResult -> if (canUseContact()) callContact(activity, result.contact)
                    is SearchResult.HistoryResult -> clickText(result.text)
                    is SearchResult.ClearHistoryAction -> confirmClearAllHistory()
                    is SearchResult.UrlResult -> openUrl(result.url)
                    is SearchResult.PhoneResult -> callPhone(result.phone)
                    is SearchResult.PasteResult -> clickText(result.text)
                    is SearchResult.PasteImageResult -> clickImage(result.uri)
                    is SearchResult.GestureActionResult -> executeGestureAction(result.actionType)
                    is SearchResult.AppSettingsResult -> openGestureEvoSettings()
                }
            }

            onLongClick(R.id.result_container) {
                when (val result = getModel<SearchResult>()) {
                    is SearchResult.AppResult -> longPressApp(result.app)
                    is SearchResult.ShortcutResult -> openShortcut(result, true)
                    is SearchResult.HistoryResult -> removeHistory(result.text)
                    is SearchResult.ContactResult -> if (canUseContact()) copyContactNumber(activity, result.contact)

                    else -> {}
                }
            }

            onClick(R.id.function_icon) {
                val result = getModel<SearchResult>()
                val row = itemView
                resultMenuJob?.cancel()
                resultMenuJob = lifecycleScope.launch(uiDispatcher) { showResultOptions(result, row) }
            }

        }
    }

    private fun bindAppResult(itemView: View, model: SearchResult.AppResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.app.name
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        itemBinding.icon.applyGlobalImageRoundPercent = true
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.baseline_image_24)
        loadResultImage(itemView, { IconHelper.getIcon(activity, model.app.pkgName) }) { icon ->
            itemBinding.icon.setAppIcon(icon)
        }
    }

    internal fun setFrozenApps(packages: Set<String>) {
        if (packages == frozenApps) return
        val previous = frozenApps
        frozenApps = packages
        val recycler = binding.resultRecycler
        for (index in 0 until recycler.childCount) {
            val row = recycler.getChildAt(index)
            val result = displayedAppResult(row) ?: continue
            val pkg = result.app.pkgName
            if ((pkg in previous) != (pkg in packages)) bindAppFreezeAppearance(row, result)
        }
    }

    private fun displayedAppResult(row: View): SearchResult.AppResult? =
        lastRenderedResults?.getOrNull(binding.resultRecycler.getChildAdapterPosition(row)) as? SearchResult.AppResult

    private fun bindAppFreezeAppearance(itemView: View, result: SearchResult.AppResult?) {
        val frozen = result != null && result.app.pkgName in frozenApps
        itemView.findViewById<RoundImageTextView>(R.id.icon)?.setSearchAppIconFrozen(frozen)
        itemView.findViewById<TextView>(R.id.result_text)?.contentDescription =
            if (frozen) {
                activity.getString(R.string.search_app_frozen_description, result.app.name)
            } else {
                null
            }
    }

    private fun bindShortcutResult(itemView: View, model: SearchResult.ShortcutResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.title
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        val placeholder = if (model.dynamicPackage == null) R.drawable.baseline_settings_24 else R.drawable.baseline_image_24
        bindBuiltInResultIcon(itemBinding.icon, placeholder)
        val packageName = model.dynamicPackage ?: "com.android.settings"
        loadResultImage(itemView, { IconHelper.getIcon(activity, packageName) }) { icon ->
            itemBinding.icon.applyGlobalImageRoundPercent = true
            itemBinding.icon.setAppIcon(icon)
        }
    }

    private fun bindContactResult(itemView: View, model: SearchResult.ContactResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = activity.getString(R.string.contact_result_label, model.contact.name, model.contact.phoneNumber)
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        val photoUri = model.contact.photoUri
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.person_24px)
        if (photoUri != null) {
            loadResultImage(itemView, { decodeSampledBitmapFromUri(photoUri.toUri(), 128, 128) }) { bitmap ->
                itemBinding.icon.applyGlobalImageRoundPercent = true
                itemBinding.icon.setImage(bitmap)
                itemBinding.icon.clearTint()
            }
        }
    }

    private fun bindHistoryResult(itemView: View, model: SearchResult.HistoryResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.text
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.history_24px)
    }

    private fun bindClearHistoryAction(itemView: View) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = activity.getString(R.string.quick_search_clear_all_history)
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.clear_all_24px)
    }

    private fun bindUrlResult(itemView: View, model: SearchResult.UrlResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.url
        applyResultTextStyle(itemBinding.resultText, isUrl = true)
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.link_20px)
    }

    private fun bindPhoneResult(itemView: View, model: SearchResult.PhoneResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.phone
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.call_20px)
    }

    private fun bindPasteResult(itemView: View, model: SearchResult.PasteResult) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.text
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.content_paste_go_20px)
    }

    private fun bindPasteImageResult(itemView: View, model: SearchResult.PasteImageResult) {
        val itemBinding = SearchResultPasteImageItemBinding.bind(itemView)
        itemBinding.imagePreview.setImageResource(R.drawable.baseline_image_24)
        loadResultImage(itemView, { decodeSampledBitmapFromUri(model.uri, 800, 800) }) { bitmap ->
            itemBinding.imagePreview.setImageBitmap(bitmap)
        }
    }

    private fun <T : Any> loadResultImage(itemView: View, load: () -> T?, apply: (T) -> Unit) {
        imageJobs[itemView] = lifecycleScope.launch(uiDispatcher) {
            try {
                val image = withContext(ioDispatcher) { imageLoadMutex.withLock { load() } }
                if (image != null) apply(image)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the placeholder for unavailable packages, photos, or revoked URI grants.
            }
        }
    }

    private fun decodeSampledBitmapFromUri(uri: Uri, reqWidth: Int, reqHeight: Int): android.graphics.Bitmap? {
        return try {
            val options = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            openUriInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, options)
            }
            if (options.outWidth <= 0 || options.outHeight <= 0) return null

            options.inSampleSize = fitPreviewSampleSize(options.outWidth, options.outHeight, reqWidth, reqHeight)
            options.inJustDecodeBounds = false

            openUriInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, options)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun openUriInputStream(uri: Uri): java.io.InputStream? {
        return try {
            activity.contentResolver.openInputStream(uri)
        } catch (_: Exception) {
            uri.path?.let { path ->
                val file = java.io.File(path)
                if (file.exists()) java.io.FileInputStream(file) else null
            }
        }
    }

    private fun bindGestureActionResult(
        itemView: View,
        model: SearchResult.GestureActionResult
    ) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = model.actionType.showName(activity)
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        bindBuiltInResultIcon(itemBinding.icon, actionIconRes(model.actionType))
    }

    private fun bindAppSettingsResult(itemView: View) {
        val itemBinding = SearchResultItemBinding.bind(itemView)
        itemBinding.resultText.text = activity.getString(R.string.quick_search_app_settings)
        applyResultTextStyle(itemBinding.resultText, isUrl = false)
        bindBuiltInResultIcon(itemBinding.icon, R.drawable.baseline_settings_24)
    }

    private fun bindBuiltInResultIcon(icon: RoundImageTextView, resId: Int) {
        icon.applyGlobalImageRoundPercent = false
        icon.setImageWithBackplate(resId, iconInset = 6.dp2px.toInt())
    }

    private fun applyResultTextStyle(textView: TextView, isUrl: Boolean) {
        val maxLineCount = if (isUrl || resultDoubleColumnEnabled) 2 else 1
        textView.ellipsize = TextUtils.TruncateAt.END
        if (isUrl) {
            textView.setTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                if (resultDoubleColumnEnabled) 13f else 14f
            )
        } else {
            textView.setTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                if (resultDoubleColumnEnabled) 15f else 16f
            )
        }
        textView.isSingleLine = maxLineCount == 1
        textView.setHorizontallyScrolling(false)
        textView.maxLines = maxLineCount
    }

    fun updateSearchResults(query: String) {
        updateSearchResults(
            QueryAnalysis(
                text = query,
                urls = UrlDetector.findUrls(query),
                phoneMatches = PhoneDetector.findPhoneMatches(query)
            )
        )
    }

    suspend fun awaitCurrentSearch() {
        resultsReady.await()
        // The IME may notify TextWatcher again after its newline is filtered out.
        // If that replaced the task while we waited, wait for the replacement too.
        while (true) {
            val task = searchTask
            task?.firstResultReady?.await()
            if (task === searchTask) return
        }
    }

    fun updateSearchResults(analysis: QueryAnalysis) {
        resultMenuJob?.cancel()
        searchTask?.job?.cancel()
        val ready = CompletableDeferred<Unit>()
        val query = analysis.text
        val job = lifecycleScope.launch(uiDispatcher, start = CoroutineStart.LAZY) {
            resultsReady.await()
            val pinQuery = normalizePinQuery(query)
            loadSearchResults(analysis, pinQuery) { results, pinOrder ->
                ensureActive()
                lastResults = results
                lastResultsQuery = pinQuery
                displayedPinOrder = pinOrder
                if ((pendingResults ?: lastRenderedResults) != results) transitionResults(results)
                ready.complete(Unit)
            }
        }
        searchTask = SearchTask(query, job, ready)
        job.invokeOnCompletion { ready.complete(Unit) }
        job.start()
    }

    private fun bindAvailableSpaceListener() {
        binding.searchContainer.addOnLayoutChangeListener(availableSpaceLayoutListener)
        binding.topSearchCard.addOnLayoutChangeListener(availableSpaceLayoutListener)
        binding.bottomEngineCard.addOnLayoutChangeListener(availableSpaceLayoutListener)
        binding.searchBottomBar.addOnLayoutChangeListener(availableSpaceLayoutListener)
    }

    internal fun onAvailableSpaceChanged() {
        val contentHeight = maxFlexibleContentHeight() ?: return
        val engineCard = binding.bottomEngineCard
        if (engineCard.isVisible) {
            val availableForPager = contentHeight - engineCardMargin() -
                engineCard.paddingTop - engineCard.paddingBottom
            binding.enginePager.limitHeight(availableForPager.coerceAtLeast(0))
        }
        val available = maxResultPanelHeight()
        if (available == Int.MAX_VALUE || available == lastAvailablePanelHeight) return
        lastAvailablePanelHeight = available
        relayoutResultPanelForSpace()
    }

    private fun relayoutResultPanelForSpace() {
        // The running timeline clamps against the latest keyboard space each frame.
        if (panelHeightAnimator != null || isTransitioning) return
        val results = lastRenderedResults ?: return
        if (results.isEmpty() || !binding.resultPanel.isVisible) return
        applyPanelHeight(binding.resultPanel, resultPanelHeight(results.size))
    }

    private fun applyResults(results: List<SearchResult>, appendOnly: Boolean) {
        val previousSize = lastRenderedResults?.size ?: 0
        val grid = resultGridLayout
        val lastSpan = if (appendOnly) grid?.spanSizeLookup?.getSpanSize(previousSize - 1) else null
        grid?.updateResults(results)
        if (appendOnly) {
            val adapter = binding.resultRecycler.bindingAdapter
            adapter.mutable.addAll(results.subList(previousSize, results.size))
            adapter.notifyItemRangeInserted(previousSize, results.size - previousSize)
            // The last full-width cell can become half a row when it gains a neighbour.
            if (grid != null && lastSpan != grid.spanSizeLookup.getSpanSize(previousSize - 1)) {
                adapter.notifyItemChanged(previousSize - 1)
            }
        } else {
            resultMenu?.dismiss()
            binding.resultRecycler.models = ArrayList(results)
        }
        lastRenderedResults = results
        activity.appFreezeController.trackResults(results)
    }

    private fun updateRevealingItems() {
        val recycler = binding.resultRecycler
        for (index in 0 until recycler.childCount) {
            val child = recycler.getChildAt(index)
            child.alpha = if (recycler.getChildAdapterPosition(child) >= revealFrom) revealProgress else 1f
        }
    }

    private fun resultPanelHeight(itemCount: Int): Int =
        binding.resultRecycler.heightForCount(itemCount).coerceAtMost(maxResultPanelHeight())

    private fun maxResultPanelHeight(): Int {
        val contentHeight = maxFlexibleContentHeight() ?: return Int.MAX_VALUE
        val engineCard = binding.bottomEngineCard
        val engineSpace = when {
            binding.searchBottomBar.isVisible -> bottomBarSpace(contentHeight)
            engineCard.isVisible -> engineCard.measuredHeight + engineCardMargin()
            else -> 0
        }
        return (contentHeight - engineSpace).coerceAtLeast(0)
    }

    private fun bottomBarSpace(contentHeight: Int): Int {
        val card = binding.bottomEngineCard
        val bar = binding.searchBottomBar
        val overhead = engineCardMargin() + card.paddingTop + card.paddingBottom
        val resultRowHeight = activity.resources.getDimensionPixelSize(R.dimen.search_result_row_min_height)
        val limit = bottomBarHeightLimit(contentHeight - overhead, resultRowHeight, lastResults.isNotEmpty())
        bar.heightLimit = limit
        return overhead + minOf(bar.preferredHeight, limit)
    }

    private fun engineCardMargin(): Int {
        if (bottomInputLayoutEnabled) return 0
        return (binding.bottomEngineCard.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
    }

    private fun maxFlexibleContentHeight(): Int? {
        val parent = binding.searchContainer
        if (parent.height <= 0) return null
        val card = binding.topSearchCard
        val margins = card.layoutParams as? ViewGroup.MarginLayoutParams
        val inputHeight = binding.searchInputRow.height.takeIf { it > 0 }
            ?: binding.searchInputRow.layoutParams?.height?.coerceAtLeast(0)
            ?: 64.dp2px.toInt()
        val dragBar = binding.root.findViewById<View>(R.id.drag_bar_container)
        val dragBarHeight = if (dragBar?.isVisible == true) {
            dragBar.height.takeIf { it > 0 }
                ?: dragBar.layoutParams?.height?.coerceAtLeast(0)
                ?: 24.dp2px.toInt()
        } else {
            0
        }
        val staticTopCardHeight = inputHeight + dragBarHeight + card.paddingTop + card.paddingBottom
        val topMargin = margins?.topMargin ?: 0
        val bottomMargin = margins?.bottomMargin ?: 0
        val viewportHeight = parent.height - parent.paddingTop - parent.paddingBottom
        return (viewportHeight - topMargin - bottomMargin - staticTopCardHeight)
            .coerceAtLeast(0)
    }

    private fun applyPanelHeight(panel: View, height: Int) {
        val clamped = height.coerceAtLeast(0)
        val lp = panel.layoutParams
        if (lp.height != clamped) {
            lp.height = clamped
            panel.layoutParams = lp
        }
    }

    private fun transitionResults(results: List<SearchResult>, skipFadeOut: Boolean = false) {
        val panel = binding.resultPanel
        val recycler = binding.resultRecycler
        val previous = lastRenderedResults.orEmpty()
        panelHeightAnimator?.cancel()
        isTransitioning = true
        pendingResults = results
        val fromHeight = if (panel.isVisible) panel.height.coerceAtLeast(0) else 0
        val fromAlpha = recycler.alpha

        // Ensure the panel starts at fromHeight (e.g. 0) before making it visible,
        // so it does NOT measure at wrap_content and jump up on the first layout pass.
        applyPanelHeight(panel, fromHeight)

        // Only append without fading existing rows when their order/content is unchanged.
        val appendOnly = previous.isNotEmpty() && results.size > previous.size &&
            results.subList(0, previous.size) == previous
        val fadeOld = !skipFadeOut && results.isEmpty() && previous.isNotEmpty() && fromHeight > 0 && fromAlpha > 0f
        val fadeOutMillis = if (fadeOld) 70L else 0L
        var swapped = false
        var targetHeight = fromHeight

        fun swapResults() {
            if (swapped) return
            swapped = true
            revealFrom = if (appendOnly) previous.size else Int.MAX_VALUE
            revealProgress = if (appendOnly) 0f else 1f
            applyResults(results, appendOnly)
            targetHeight = if (results.isEmpty()) 0 else resultPanelHeight(results.size)
            recycler.alpha = if (appendOnly) 1f else if (results.isEmpty()) 0f else 1f
            updateRevealingItems()
        }

        if (!fadeOld) swapResults()
        if (results.isNotEmpty()) panel.isVisible = true
        // One clock owns both content opacity and height; RecyclerView's item animator stays off.
        val resizeMillis = if (fadeOld) 200L else
            (180L + abs(targetHeight - fromHeight) / 3).coerceIn(180L, 300L)
        val totalMillis = fadeOutMillis + resizeMillis
        panelHeightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = totalMillis
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                val elapsed = animator.animatedFraction * totalMillis
                if (elapsed < fadeOutMillis) {
                    recycler.alpha = fromAlpha * (1f - elapsed / fadeOutMillis)
                    applyPanelHeight(panel, fromHeight.coerceAtMost(maxResultPanelHeight()))
                } else {
                    swapResults()
                    val progress = ((elapsed - fadeOutMillis) / resizeMillis).coerceIn(0f, 1f)
                    val eased = if (results.isEmpty()) panelCollapseInterpolator.getInterpolation(progress)
                        else panelHeightInterpolator.getInterpolation(progress)
                    targetHeight = if (results.isEmpty()) 0 else resultPanelHeight(results.size)
                    applyPanelHeight(panel, (fromHeight + (targetHeight - fromHeight) * eased).toInt()
                        .coerceAtMost(maxResultPanelHeight()))
                    if (appendOnly) {
                        revealProgress = eased
                        updateRevealingItems()
                    } else if (results.isEmpty()) {
                        recycler.alpha = (1f - progress)
                    } else {
                        recycler.alpha = 1f
                    }
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    if (panelHeightAnimator !== animation) return
                    panelHeightAnimator = null
                    pendingResults = null
                    isTransitioning = false
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (panelHeightAnimator !== animation) return
                    swapResults()
                    panelHeightAnimator = null
                    pendingResults = null
                    revealFrom = Int.MAX_VALUE
                    revealProgress = 1f
                    recycler.alpha = 1f
                    updateRevealingItems()
                    panel.isVisible = results.isNotEmpty()
                    applyPanelHeight(panel, if (results.isEmpty()) 0 else resultPanelHeight(results.size))
                    isTransitioning = false
                }
            })
        }
        panelHeightAnimator?.start()
    }

    private suspend fun loadSearchResults(
        analysis: QueryAnalysis,
        pinQuery: String,
        publish: (List<SearchResult>, Map<String, Int>) -> Unit
    ) = coroutineScope {
        val query = analysis.text
        val trimmed = query.trim()
        val lookup = normalizeQuickSearchQuery(trimmed)
        val pins = async { loadResultPinOrder(pinQuery) }
        val actions = async {
            if (query.isEmpty()) loadClipboardResults()
            else withContext(computeDispatcher) { buildActionResults(analysis) }
        }
        val groups = if (lookup.isEmpty()) {
            listOf(async {
                val history = when {
                    query.isEmpty() -> emptyList()
                    trimmed.isEmpty() && query.contains(' ') -> withContext(ioDispatcher) {
                        SearchHistoryManager.getAll().map { SearchResult.HistoryResult(it) }.withClearHistoryAction()
                    }
                    else -> filterHistory(trimmed)
                }
                actions.await() + history
            })
        } else {
            val apps = async { filterApps(lookup) }
            listOf(
                async { actions.await() + apps.await() },
                async { filterShortcuts(lookup) },
                async { filterContacts(lookup) },
                async { filterHistory(trimmed) }
            )
        }
        val order = pins.await()
        deliverSearchResults(
            groups, order, hiddenResultKeys,
            allowPartial = lastResultsQuery != pinQuery,
            canReadContacts = ::canUseContact
        ) { publish(it, order) }
    }

    private suspend fun loadResultPinOrder(query: String): Map<String, Int> =
        resultPinMutex.withLock {
            if (cachedPinQuery == query) return@withLock cachedPinOrder
            // Keep only this query, including an empty result, for the lifetime of the search page.
            cachedPinQuery = null
            cachedPinOrder = emptyMap()
            val pins = getSearchResultPinDao().findByQuery(query)
            val order = if (pins.isEmpty()) emptyMap() else {
                val byKey = HashMap<String, Int>(pins.size)
                pins.forEachIndexed { index, pin ->
                    byKey[pin.resultKey] = index
                }
                byKey
            }
            cachedPinQuery = query
            cachedPinOrder = order
            order
        }

    fun triggerFirstResult(): Boolean {
        if (searchTask?.query != binding.searchInput.text?.toString().orEmpty()) return false
        val first = lastResults.firstOrNull() ?: return false
        when (first) {
            is SearchResult.AppResult -> openApp(first.app, false)
            is SearchResult.ShortcutResult -> openShortcut(first, false)
            is SearchResult.ContactResult -> if (canUseContact()) callContact(activity, first.contact)
            is SearchResult.HistoryResult -> {
                if (first.text == binding.searchInput.text?.toString().orEmpty()) return false
                clickText(first.text)
            }
            is SearchResult.ClearHistoryAction -> return false
            is SearchResult.UrlResult -> openUrl(first.url)
            is SearchResult.PhoneResult -> callPhone(first.phone)
            is SearchResult.PasteResult -> clickText(first.text)
            is SearchResult.PasteImageResult -> clickImage(first.uri)
            is SearchResult.GestureActionResult -> executeGestureAction(first.actionType)
            is SearchResult.AppSettingsResult -> openGestureEvoSettings()
        }
        return true
    }

    private suspend fun loadClipboardResults(): List<SearchResult> = withContext(uiDispatcher) {
        if (!showClipboardContentEnabled) return@withContext emptyList()
        val context = activity.applicationContext
        // Older Android versions need a Looper when creating the clipboard service.
        val clip = ClipboardUtils.readPrimaryClip(context) ?: return@withContext emptyList()
        val clipboardImage = if (activity.getAttachedImageUris().isEmpty()) {
            withContext(ioDispatcher) { ClipboardUtils.getImage(context, clip) }
        } else {
            null
        }
        val clipboardText = ClipboardUtils.getText(clip)
        buildList {
            if (clipboardImage != null && activity.getAttachedImageUris().isEmpty()) {
                add(SearchResult.PasteImageResult(clipboardImage))
            }
            if (clipboardText.isNotEmpty()) add(SearchResult.PasteResult(clipboardText))
        }
    }

    private fun buildActionResults(analysis: QueryAnalysis): List<SearchResult> {
        val results = ArrayList<SearchResult>(8)
        val query = analysis.text
        val lookupQuery = normalizeQuickSearchQuery(query)
        results.addAll(buildGestureActionResults(lookupQuery))
        if (matchesGestureEvoSettings(lookupQuery)) {
            results.add(SearchResult.AppSettingsResult)
        }

        val urlSet = LinkedHashSet<String>()
        if (query.contains("#Intent;")) {
            urlSet.add(query)
        }
        analysis.urls.forEach { urlSet.add(it) }
        urlSet.forEach { results.add(SearchResult.UrlResult(it)) }

        val phoneSet = LinkedHashSet<String>()
        analysis.phoneMatches.forEach { phoneSet.add(it.value) }
        phoneSet.forEach { results.add(SearchResult.PhoneResult(it)) }

        return results
    }

    private fun buildGestureActionResults(query: String): List<SearchResult.GestureActionResult> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isEmpty()) return emptyList()
        val normalizedQueryLowercase = normalizedQuery.lowercase()
        return GestureActionType.entries
            .asSequence()
            .filter { it.isQuickSearchWhitelisted() }
            .filter { actionType ->
                getGestureActionSearchTokens(actionType).any {
                    it.contains(normalizedQueryLowercase)
                }
            }
            .map { SearchResult.GestureActionResult(it) }
            .toList()
    }

    private fun getGestureActionSearchTokens(actionType: GestureActionType): List<String> {
        val cacheKey = "${Locale.getDefault().toLanguageTag()}:${actionType.name}"
        return gestureActionSearchCache.getOrPut(cacheKey) {
            buildGestureActionSearchTokens(actionType)
        }
    }

    private fun buildGestureActionSearchTokens(actionType: GestureActionType): List<String> {
        val displayName = actionType.showName(activity)
        val pinyinFull = PinyinUtils.getPinyinParse(displayName)
        val pinyinInitials = PinyinUtils.getPinyinFP(displayName)

        return buildList {
            add(displayName.lowercase())
            add(actionType.name.lowercase())
            add(pinyinFull)
            add(pinyinInitials)
        }.filter { it.isNotEmpty() }.distinct()
    }

    private fun openUrl(url: String) {
        lifecycleScope.launch(uiDispatcher) {
            InspireHelperUtils.extractAndOpenURL(activity.applicationContext, url, side = activity.triggerSide)
            activity.finishWithAnimation()
        }
    }

    private fun callPhone(phone: String) {
        activity.openLink("tel:$phone", false)
    }

    private suspend fun filterApps(inputSequence: String): List<SearchResult.AppResult> =
        withContext(computeDispatcher) {
            val apps = getAPPDao().findQuickSearchApps(inputSequence, APPModel.FLAG_LAUNCHER)
            if (apps.isEmpty()) return@withContext emptyList()
            val normalizedQuery = normalizeAppSearchToken(inputSequence)
            val queryPinyin = normalizeAppSearchToken(PinyinUtils.getPinyinParse(inputSequence))
            val queryInitials = normalizeAppSearchToken(PinyinUtils.getPinyinFP(inputSequence))
            apps.distinct()
                .map {
                    ensureActive()
                    scoreApp(it, normalizedQuery, queryPinyin, queryInitials)
                }
                .sortedWith(
                    compareByDescending<AppSearchScore> { it.totalScore }
                        .thenByDescending { it.matchScore }
                        .thenByDescending { it.recencyScore }
                        .thenByDescending { it.usageScore }
                        .thenByDescending { it.app.lastUsageTime }
                        .thenByDescending { it.app.openCount }
                        .thenBy { it.app.name.lowercase(Locale.ROOT) }
                )
                .map { SearchResult.AppResult(it.app) }
        }

    private fun matchesGestureEvoSettings(query: String): Boolean {
        val normalizedQuery = query.trim().lowercase()
        if (normalizedQuery.isEmpty()) return false
        val title = activity.getString(R.string.quick_search_app_settings).lowercase()
        return listOf(
            title,
            "设置",
            "settings",
            PinyinUtils.getPinyinParse(title),
            PinyinUtils.getPinyinFP(title),
        ).any { token -> token.contains(normalizedQuery) }
    }

    private fun openGestureEvoSettings() {
        activity.startActivity(Intent(activity, SettingsActivity::class.java))
        activity.finishWithAnimation()
    }

    private suspend fun filterContacts(query: String): List<SearchResult.ContactResult> {
        if (!contactSearchEnabled) return emptyList()
        return ContactSearchHelper.searchContacts(activity, query).take(CONTACT_RESULT_LIMIT)
            .map { SearchResult.ContactResult(it) }
    }

    private suspend fun filterShortcuts(query: String): List<SearchResult.ShortcutResult> = coroutineScope {
        val settingsResults = async(ioDispatcher) {
            if (settingsShortcutsSearchEnabled) {
                SettingsShortcutSearchHelper.searchShortcuts(query).map {
                    SearchResult.ShortcutResult(it.name, it.uri, settingsRowId = it.id)
                }
            } else {
                emptyList()
            }
        }
        val dynamicResults = if (dynamicShortcutSearchEnabled) dynamicShortcutSearch.search(query) else emptyList()
        dynamicResults + settingsResults.await()
    }

    private suspend fun filterHistory(query: String): List<SearchResult> {
        if (!searchHistoryEnabled) return emptyList()
        return withContext(ioDispatcher) {
            SearchHistoryManager.search(query)
                .map { SearchResult.HistoryResult(it) }
        }
    }

    internal fun openBottomBarResult(result: SearchResult, longPress: Boolean) {
        if (!activity.canExecuteSearch) return
        when (result) {
            is SearchResult.AppResult -> if (longPress) longPressApp(result.app) else openApp(result.app, false)
            is SearchResult.ShortcutResult -> openShortcut(result, longPress)
            is SearchResult.ContactResult -> {
                if (ContactSearchHelper.hasContactPermission(activity)) callContact(activity, result.contact)
            }
            else -> Unit
        }
    }

    private fun longPressApp(model: APPModel) {
        lifecycleScope.launch(uiDispatcher) {
            val prefs = SettingsSnapshotCache.current ?: activity.settingsStore.data.first()
            if (!activity.canExecuteSearch) return@launch
            if (model.pkgName != activity.packageName && prefs.readKey(KEY_LONG_PRESS_APP_FREEZE, false)) {
                activity.appFreezeController.toggle(model)
            } else {
                openApp(model, true)
            }
        }
    }

    private fun openApp(model: APPModel, freeform: Boolean) {
        if (activity.appFreezeController.isChanging(model.pkgName)) return
        lifecycleScope.launch(uiDispatcher) {
            val link = uriBuilder(GestureActionType.OPEN_APP)
                .appendQueryParameter("pkg", model.pkgName)
                .appendQueryParameter("freeform", freeform.toString())
                .apply {
                    activity.triggerSide?.let { appendQueryParameter("triggerSide", it) }
                }
                .build()
            ActionProxy(activity, link.toString()).execute(side = activity.triggerSide)
            activity.finishWithAnimation()
        }
    }

    private fun openShortcut(result: SearchResult.ShortcutResult, freeform: Boolean) {
        lifecycleScope.launch(uiDispatcher) {
            val dynamicPackage = result.dynamicPackage
            val type = if (dynamicPackage == null) GestureActionType.OTHER_LINK else GestureActionType.OTHER_SHORTCUT
            val link = uriBuilder(type)
                .appendQueryParameter("uri", result.uri)
                .appendQueryParameter("freeform", freeform.toString())
                .apply {
                    dynamicPackage?.let { appendQueryParameter("pkg", it) }
                    activity.triggerSide?.let { appendQueryParameter("triggerSide", it) }
                }
                .build()
            val action = ActionProxy(activity, link.toString())
            if (dynamicPackage == null) {
                action.execute(side = activity.triggerSide)
            } else if (!action.executeLink(side = activity.triggerSide)) {
                return@launch
            }
            activity.finishWithAnimation()
        }
    }

    private fun normalizePinQuery(query: String): String = query.trim().lowercase(Locale.ROOT)

    private suspend fun showResultOptions(result: SearchResult, itemView: View) {
        if (result is SearchResult.ContactResult && !canUseContact()) return
        val resultKey = result.pinKey() ?: return
        // Capture the displayed query so an input change cannot pin a result for another query.
        val query = lastResultsQuery
        val pinned = resultKey in displayedPinOrder
        val anchorView = itemView.findViewById<View>(R.id.function_icon)
        val bottomBarGroup = result.bottomBarGroup()
        val bottomBarPinned = if (bottomBarGroup != null) {
            resultKey in SearchBottomBarPreferences.observeKeys(activity, bottomBarGroup).first()
        } else {
            false
        }
        // Reading a pin can suspend while the input changes or the row is recycled.
        val position = binding.resultRecycler.getChildAdapterPosition(itemView)
        if (!activity.canExecuteSearch || !itemView.isAttachedToWindow || query != lastResultsQuery ||
            normalizePinQuery(binding.searchInput.text?.toString().orEmpty()) != query ||
            lastRenderedResults?.getOrNull(position)?.pinKey() != resultKey
        ) return
        if (result is SearchResult.ContactResult && !canUseContact()) return
        val actions = buildList {
            if (result is SearchResult.AppResult) {
                add(ActionTextMenuItem(activity.getString(R.string.menu_search_app_info)) {
                    openAppSettings(result.app)
                })
            }
            if (result is SearchResult.HistoryResult) {
                add(ActionTextMenuItem(activity.getString(R.string.menu_search_delete_history), destructive = true) {
                    removeHistory(result.text)
                })
            }
            if (result is SearchResult.ContactResult) {
                add(ActionTextMenuItem(activity.getString(R.string.menu_contact_sms)) {
                    if (canUseContact()) sendSmsToContact(activity, result.contact)
                })
                add(ActionTextMenuItem(activity.getString(R.string.menu_contact_copy)) {
                    if (canUseContact()) copyContactNumber(activity, result.contact)
                })
            }
            add(ActionTextMenuItem(
                activity.getString(if (pinned) R.string.menu_search_result_unpin else R.string.menu_search_result_pin)
            ) {
                setResultPinned(query, resultKey, !pinned)
            })
            if (bottomBarGroup != null) {
                val title = if (bottomBarPinned) R.string.menu_search_bottom_bar_unpin
                    else R.string.menu_search_bottom_bar_pin
                add(ActionTextMenuItem(activity.getString(title)) {
                    if (result is SearchResult.ContactResult && !canUseContact()) return@ActionTextMenuItem
                    lifecycleScope.launch(uiDispatcher) {
                        try {
                            SearchBottomBarPreferences.setPinned(
                                activity, bottomBarGroup, resultKey, !bottomBarPinned
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: java.io.IOException) {
                            ToastHelper.showInUIThread(activity.applicationContext, R.string.search_bottom_bar_update_failed)
                        }
                    }
                })
            }
            add(ActionTextMenuItem(activity.getString(R.string.menu_search_result_hide), destructive = true) {
                hideResult(result)
            })
        }
        val menu = resultMenu ?: SearchResultMenu(
            activity,
            binding.root,
            cardBlurEnabled = activity.searchCardBlurEnabled,
            backgroundBlurEnabled = activity.searchWindowBlurEnabled,
        ).also { resultMenu = it }
        menu.show(anchorView, actions)
    }

    private fun hideResult(result: SearchResult) {
        val record = result.hiddenRecord(activity) ?: return
        lifecycleScope.launch(uiDispatcher) {
            try {
                getHiddenSearchResultDao().insert(record)
                if (record.resultKey !in hiddenResultKeys) {
                    hiddenResultKeys = hiddenResultKeys + record.resultKey
                    updateSearchResults(binding.searchInput.text?.toString().orEmpty())
                }
                ToastHelper.showInUIThread(activity.applicationContext, R.string.hidden_search_result_hidden)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                ToastHelper.showInUIThread(activity.applicationContext, R.string.hidden_search_result_update_failed)
            }
        }
    }

    private fun setResultPinned(query: String, resultKey: String, pinned: Boolean) {
        lifecycleScope.launch(uiDispatcher) {
            try {
                resultPinMutex.withLock {
                    val dao = getSearchResultPinDao()
                    if (pinned) {
                        dao.insert(SearchResultPinModel(query, resultKey, System.currentTimeMillis()))
                    } else {
                        dao.delete(query, resultKey)
                    }
                    cachedPinQuery = null
                    cachedPinOrder = emptyMap()
                }
                updateSearchResults(binding.searchInput.text?.toString().orEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                ToastHelper.showInUIThread(activity.applicationContext, R.string.quick_search_pin_failed)
            }
        }
    }

    private fun openAppSettings(app: APPModel) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = "package:${app.pkgName}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private fun executeGestureAction(actionType: GestureActionType) {
        if (!actionType.isQuickSearchWhitelisted()) return
        lifecycleScope.launch(uiDispatcher) {
            val link = uriBuilder(actionType)
                .apply {
                    activity.triggerSide?.let { appendQueryParameter("triggerSide", it) }
                }
                .build()
            ActionProxy(activity, link.toString()).execute(side = activity.triggerSide)
            activity.finishWithAnimation()
        }
    }

    private fun clickText(text: String) {
        activity.applySearchInput(text)
    }

    private fun clickImage(uri: Uri) {
        activity.attachClipboardImage(uri)
    }

    private fun removeHistory(text: String) = lifecycleScope.launch(uiDispatcher) {
        SearchHistoryManager.remove(text)
        refreshHistoryResults()
    }

    private fun confirmClearAllHistory() {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.quick_search_clear_all_history)
            .setMessage(R.string.quick_search_clear_history_confirm_message)
            .setPositiveButton(R.string.quick_search_clear_history_confirm_action) { _, _ ->
                clearAllHistory()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun clearAllHistory() = lifecycleScope.launch(uiDispatcher) {
        SearchHistoryManager.clearAll()
        refreshHistoryResults()
        ToastHelper.showInUIThread(
            activity.applicationContext,
            R.string.quick_search_history_cleared
        )
    }

    private fun actionIconRes(actionType: GestureActionType): Int {
        return when (actionType) {
            GestureActionType.SCREEN_CONTENT -> R.drawable.outline_center_focus_weak_24
            GestureActionType.SCREEN_CONTENT_FULLSCREEN -> R.drawable.ic_screen_content_fullscreen_text_24
            GestureActionType.SCREEN_SEARCH -> R.drawable.search_24px
            GestureActionType.PIN_POOL -> R.drawable.pinboard_24px
            GestureActionType.POINTER -> R.drawable.baseline_control_point_24
            GestureActionType.KEYBOARD -> R.drawable.baseline_keyboard_24
            GestureActionType.FREEFORM_FOREGROUND -> R.drawable.ic_little_window
            GestureActionType.TEMP_DND -> R.drawable.do_not_disturb_on_24px
            GestureActionType.PAUSE_GESTURE -> R.drawable.baseline_gesture_24
            else -> R.drawable.baseline_miscellaneous_services_24
        }
    }

    private fun scoreApp(
        app: APPModel,
        normalizedQuery: String,
        queryPinyin: String,
        queryInitials: String
    ): AppSearchScore {
        val normalizedName = normalizeAppSearchToken(app.name)
        val normalizedPinyin = normalizeAppSearchToken(app.pinyinFK)
        val normalizedInitials = normalizeAppSearchToken(app.initialsFK)

        val nameScore = computeTokenMatchScore(normalizedQuery, normalizedName)
        val includePinyin = normalizedPinyin.isNotEmpty() && normalizedPinyin != normalizedName
        val includeInitials = normalizedInitials.isNotEmpty() &&
                normalizedInitials != normalizedName &&
                normalizedInitials != normalizedPinyin

        val pinyinScore = if (includePinyin) {
            maxOf(
                computeTokenMatchScore(normalizedQuery, normalizedPinyin),
                computeTokenMatchScore(queryPinyin, normalizedPinyin)
            )
        } else {
            0.0
        }
        val initialsScore = if (includeInitials) {
            maxOf(
                computeTokenMatchScore(normalizedQuery, normalizedInitials),
                computeTokenMatchScore(queryInitials, normalizedInitials)
            )
        } else {
            0.0
        }

        // Normalization removes all whitespace, so each nonblank vector has exactly one term.
        val exact = (normalizedQuery.isNotBlank() && normalizedQuery == normalizedName) ||
            (includePinyin && queryPinyin == normalizedPinyin) ||
            (includeInitials && queryInitials == normalizedInitials)
        val similarityScore = if (exact) 28.0 else 0.0

        val usageScore = ln1p(app.openCount.coerceAtLeast(0L).toDouble()) * 14.0
        val recencyScore = computeRecencyScore(app.lastUsageTime)
        val matchScore = (nameScore * 1.2) + (pinyinScore * 0.95) + (initialsScore * 0.88) + similarityScore

        return AppSearchScore(
            app = app,
            totalScore = matchScore + usageScore + recencyScore,
            matchScore = matchScore,
            usageScore = usageScore,
            recencyScore = recencyScore
        )
    }

    private fun computeTokenMatchScore(query: String, candidate: String): Double {
        if (query.isBlank() || candidate.isBlank()) return 0.0
        if (candidate == query) return 320.0
        if (candidate.startsWith(query)) {
            val coverageScore = (query.length.toDouble() / candidate.length.coerceAtLeast(1)) * 40.0
            val lengthScore = query.length.coerceAtMost(12) * 2.0
            return 250.0 + coverageScore + lengthScore
        }
        val containsIndex = candidate.indexOf(query)
        if (containsIndex >= 0) {
            val coverageScore = (query.length.toDouble() / candidate.length.coerceAtLeast(1)) * 36.0
            val positionScore = (28 - containsIndex.coerceAtMost(20)).toDouble()
            return 165.0 + coverageScore + positionScore
        }
        return 0.0
    }

    private fun computeRecencyScore(lastUsageTime: Long): Double {
        if (lastUsageTime <= 0L) return 0.0
        val elapsedHours =
            ((System.currentTimeMillis() - lastUsageTime).coerceAtLeast(0L) / 3_600_000.0)
        return when {
            elapsedHours <= 1.0 -> 72.0
            elapsedHours <= 24.0 -> 72.0 - ((elapsedHours - 1.0) / 23.0) * 24.0
            elapsedHours <= 24.0 * 7 -> 48.0 - ((elapsedHours - 24.0) / (24.0 * 6)) * 24.0
            elapsedHours <= 24.0 * 30 -> 24.0 - ((elapsedHours - 24.0 * 7) / (24.0 * 23)) * 16.0
            else -> maxOf(4.0, 8.0 - ln1p(elapsedHours / (24.0 * 30.0)) * 4.0)
        }
    }

    private fun normalizeAppSearchToken(value: String): String {
        return value
            .trim()
            .lowercase(Locale.ROOT)
            .replace(appSearchNormalizeRegex, "")
    }

    private data class AppSearchScore(
        val app: APPModel,
        val totalScore: Double,
        val matchScore: Double,
        val usageScore: Double,
        val recencyScore: Double
    )

    private fun List<SearchResult>.withClearHistoryAction(): List<SearchResult> {
        if (isEmpty()) return this
        return listOf(SearchResult.ClearHistoryAction) + this
    }

    private fun refreshHistoryResults() {
        updateSearchResults(binding.searchInput.text?.toString().orEmpty())
    }
}
