package io.github.lumiagg.gestureevo.settings.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.SearchBottomBarPinChoiceBinding
import io.github.lumiagg.gestureevo.databinding.SearchBottomBarPinPickerBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.BaseModel
import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.db.getShortcutDao
import io.github.lumiagg.gestureevo.search.ContactSearchHelper
import io.github.lumiagg.gestureevo.search.SearchBottomBarGroup
import io.github.lumiagg.gestureevo.search.SettingsShortcutSearchHelper
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.search.pinKey
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.app.syncAppCatalogIfNeeded
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.IconImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SearchBottomBarPinPicker(
    private val activity: AppCompatActivity,
    private val group: SearchBottomBarGroup,
    private val pinnedKeys: Set<String>,
    private val onAdd: (String) -> Unit,
) {
    fun show() {
        val themedContext = DynamicColorUtils.dynamicThemedContext(activity)
        val dialog = BottomSheetDialog(themedContext, R.style.ThemeOverlay_BottomSheetDialog_Scrollable)
        val binding = SearchBottomBarPinPickerBinding.inflate(LayoutInflater.from(themedContext))
        val adapter = ChoiceAdapter(activity.lifecycleScope) { key ->
            if (dialog.isShowing) {
                dialog.dismiss()
                onAdd(key)
            }
        }
        binding.choices.layoutManager = LinearLayoutManager(themedContext)
        binding.choices.adapter = adapter
        binding.choices.itemAnimator = null
        val bottomPadding = binding.choices.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.choices) { view, insets ->
            view.updatePadding(bottom = bottomPadding + insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        dialog.setContentView(binding.root)
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        )
        dialog.setOnShowListener {
            DynamicColorUtils.applyBottomSheetSurface(dialog)
            dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
                ?.layoutParams?.height = ViewGroup.LayoutParams.MATCH_PARENT
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            binding.root.requestFocus()
        }

        var fullList: List<PinChoice>? = null
        var filterJob: Job? = null
        fun renderChoices() {
            val items = fullList ?: return
            val query = binding.searchInput.text?.toString()?.trim().orEmpty()
            filterJob?.cancel()
            filterJob = activity.lifecycleScope.launch {
                val visible = if (query.isEmpty()) items else withContext(Dispatchers.Default) {
                    items.filter { it.matches(query) }
                }
                adapter.submitList(visible)
                binding.status.setText(R.string.search_bottom_bar_picker_empty)
                binding.status.isVisible = visible.isEmpty()
            }
        }
        binding.searchInput.doAfterTextChanged { renderChoices() }
        dialog.show()
        val loadJob = activity.lifecycleScope.launch {
            try {
                fullList = withContext(Dispatchers.IO) { loadChoices(activity.applicationContext) }
                renderChoices()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                binding.status.setText(R.string.search_bottom_bar_picker_load_failed)
                binding.status.isVisible = true
            } finally {
                binding.progress.isVisible = false
            }
        }
        dialog.setOnDismissListener {
            loadJob.cancel()
            filterJob?.cancel()
            binding.choices.adapter = null
        }
    }

    private suspend fun loadChoices(context: Context): List<PinChoice> {
        val choices = when (group) {
            SearchBottomBarGroup.PINNED_APPS -> {
                syncAppCatalogIfNeeded(context)
                getAPPDao().getAll(APPModel.FLAG_LAUNCHER).filterNot { it.isRemove }
                    .mapNotNull { app ->
                        SearchResult.AppResult(app).pinKey()?.let { PinChoice(it, app, app.pkgName) }
                    }
            }
            SearchBottomBarGroup.CONTACTS ->
                ContactSearchHelper.loadContacts(context).filter { it.phoneNumber.isNotBlank() }
                    .mapNotNull { contact ->
                        SearchResult.ContactResult(contact).pinKey()?.let { PinChoice(it, contact, contact.phoneNumber) }
                    }
            SearchBottomBarGroup.SHORTCUTS -> {
                SettingsShortcutSearchHelper.syncShortcutsToDatabase(context)
                getShortcutDao().getAll().mapNotNull { shortcut ->
                    SearchResult.ShortcutResult(shortcut.name, shortcut.uri, settingsRowId = shortcut.id)
                        .pinKey()?.let { PinChoice(it, shortcut) }
                }
            }
            SearchBottomBarGroup.RECENT_APPS -> emptyList()
        }
        return choices.filterNot { it.key in pinnedKeys }.distinctBy(PinChoice::key)
    }

    private data class PinChoice(val key: String, val model: BaseModel, val detail: String? = null) {
        fun matches(query: String): Boolean {
            if (model.name.contains(query, ignoreCase = true) ||
                model.pinyinFK.contains(query, ignoreCase = true) ||
                model.initialsFK.contains(query, ignoreCase = true) ||
                detail?.contains(query, ignoreCase = true) == true
            ) return true
            return model is ContactModel && query.all(Char::isDigit) &&
                model.phoneNumber.filter(Char::isDigit).contains(query)
        }
    }

    private class ChoiceHolder(val binding: SearchBottomBarPinChoiceBinding) :
        RecyclerView.ViewHolder(binding.root) {
        var iconJob: Job? = null
    }

    private class ChoiceAdapter(
        private val scope: LifecycleCoroutineScope,
        private val onChoose: (String) -> Unit,
    ) : ListAdapter<PinChoice, ChoiceHolder>(object : DiffUtil.ItemCallback<PinChoice>() {
        override fun areItemsTheSame(old: PinChoice, new: PinChoice) = old.key == new.key
        override fun areContentsTheSame(old: PinChoice, new: PinChoice) = old == new
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChoiceHolder =
            ChoiceHolder(SearchBottomBarPinChoiceBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: ChoiceHolder, position: Int) {
            val choice = getItem(position)
            val binding = holder.binding
            binding.choiceName.text = choice.model.name
            binding.detail.text = choice.detail
            binding.detail.isVisible = !choice.detail.isNullOrEmpty()
            binding.root.setOnClickListener { onChoose(choice.key) }

            val fallback = when (choice.model) {
                is APPModel -> R.drawable.baseline_image_24
                is ContactModel -> R.drawable.person_24px
                else -> R.drawable.baseline_settings_24
            }
            binding.icon.applyGlobalImageRoundPercent = false
            binding.icon.setImageWithBackplate(fallback, iconInset = 6.dp2px.toInt())
            holder.iconJob?.cancel()
            val context = binding.root.context.applicationContext
            holder.iconJob = scope.launch {
                val icon = withContext(Dispatchers.IO) {
                    when (val model = choice.model) {
                        is APPModel -> IconHelper.getIcon(context, model.pkgName)
                        is ContactModel -> IconImageIO.read(context, model.photoUri?.toUri(), 128, 128)
                        else -> null
                    }
                }
                if (icon != null) {
                    binding.icon.applyGlobalImageRoundPercent = true
                    binding.icon.setImage(icon)
                    binding.icon.clearTint()
                }
            }
        }

        override fun onViewRecycled(holder: ChoiceHolder) {
            holder.iconJob?.cancel()
            holder.iconJob = null
        }
    }
}
