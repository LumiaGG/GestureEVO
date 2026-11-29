package io.github.lumiagg.gestureevo.settings

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Context.ACCESSIBILITY_SERVICE
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.transition.Fade
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.core.app.ActivityOptionsCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivitySettingsBinding
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.gesture.config.ActionConfig
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerDataManager
import io.github.lumiagg.gestureevo.gesture.config.GestureActionDataManager
import io.github.lumiagg.gestureevo.settings.ui.showAboutBottomSheet
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.PreferenceDataStoreAdapter
import io.github.lumiagg.gestureevo.utils.Rom
import io.github.lumiagg.gestureevo.utils.fullscreenOverlayCompatibilityKey
import io.github.lumiagg.gestureevo.utils.fullscreenOverlayCompatibilityNoticeKey
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.saveKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

class SettingsActivity : AppCompatActivity() {
    lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupSystemBars()
        applySystemBarInsets()
        setupSearchTransition()

        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings, SettingsFragment())
                .commit()
        }
        binding.settingsSearchEntryCard.setOnClickListener {
            openSettingsSearch()
        }

        showFullscreenOverlayCompatibilityNotice()
    }

    private fun showFullscreenOverlayCompatibilityNotice() {
        if (!Rom.isOppoFamilyDevice()) return
        lifecycleScope.launch {
            val preferences = settingsStore.data.first()
            if (preferences[fullscreenOverlayCompatibilityKey] != null ||
                preferences[fullscreenOverlayCompatibilityNoticeKey] == true
            ) return@launch

            var showNotice = false
            settingsStore.edit {
                showNotice = it[fullscreenOverlayCompatibilityKey] == null &&
                    it[fullscreenOverlayCompatibilityNoticeKey] != true
                if (showNotice) it[fullscreenOverlayCompatibilityNoticeKey] = true
            }
            if (!showNotice || isFinishing) return@launch

            MaterialAlertDialogBuilder(this@SettingsActivity)
                .setTitle(R.string.fullscreen_overlay_compatibility_title)
                .setMessage(R.string.fullscreen_overlay_compatibility_notice)
                .setNegativeButton(R.string.fullscreen_overlay_compatibility_acknowledge, null)
                .setPositiveButton(R.string.fullscreen_overlay_compatibility_open_settings) { _, _ ->
                    startActivity(Intent(this@SettingsActivity, BackgroundStabilityActivity::class.java).apply {
                        putExtra(
                            SettingsSearchNavigator.EXTRA_TARGET_VIEW_ID,
                            R.id.fullscreenOverlayCompatibilityCard
                        )
                    })
                }
                .show()
        }
    }

    private fun setupSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = DynamicColorUtils.surfaceContainerColor
    }

    private fun applySystemBarInsets() {
        val initialTop = binding.appBar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(binding.appBar) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                view.paddingLeft,
                initialTop + systemBars.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.appBar)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        (supportFragmentManager.findFragmentById(R.id.settings) as? SettingsFragment)
            ?.handlePendingNavigation()
    }

    private fun setupSearchTransition() {
        window.sharedElementExitTransition = SettingsSearchNavigator.buildSharedElementTransition(this)
        window.sharedElementReenterTransition = SettingsSearchNavigator.buildSharedElementTransition(this)
        window.exitTransition = Fade().apply { duration = 140L }
        window.reenterTransition = Fade().apply { duration = 140L }
    }

    private fun openSettingsSearch() {
        val options = ActivityOptionsCompat.makeSceneTransitionAnimation(
            this,
            binding.settingsSearchEntryCard,
            getString(R.string.settings_search_box_transition_name)
        )
        startActivity(Intent(this, SettingsSearchActivity::class.java), options.toBundle())
    }

    class SettingsFragment : PreferenceFragmentCompat() {
        private var preferenceService: Preference? = null

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            setDivider(null)
            listView.clipToPadding = false
            val initialBottom = listView.paddingBottom
            ViewCompat.setOnApplyWindowInsetsListener(listView) { list, insets ->
                val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
                list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight,
                    initialBottom + bottom + (16 * resources.displayMetrics.density).toInt())
                insets
            }
            ViewCompat.requestApplyInsets(listView)
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceManager.preferenceDataStore =
                PreferenceDataStoreAdapter(requireContext().settingsStore, lifecycleScope)
            setPreferencesFromResource(R.xml.root_preferences, rootKey)
            findPreference<Preference>("preferenceDynamicShortcuts")?.setOnPreferenceClickListener {
                startActivity(Intent(requireActivity(), DynamicShortcutSettingsActivity::class.java))
                true
            }
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    refreshConfigurationSummaries()
                }
            }

            findPreference<Preference>("preferenceSettingsGuide")?.setOnPreferenceClickListener {
                startActivity(Intent(requireActivity(), SettingsGuideActivity::class.java))
                true
            }

            findPreference<Preference>("preferenceConfigTrigger")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            FreeTriggerSettingsActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceActionView")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            ActionViewSettingsActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceAppearance")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            AppearanceSettingsActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceSearch")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            SearchEngineSettingsActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceFreeform")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            FreeFormSettingsActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceAbout")?.apply {
                setOnPreferenceClickListener {
                    showAboutBottomSheet(requireActivity() as AppCompatActivity)
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceData")?.apply {
                setOnPreferenceClickListener {
                    startActivity(Intent(requireActivity(), DataBackActivity::class.java))
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceExternalAction")?.apply {
                setOnPreferenceClickListener {
                    startActivity(Intent(requireActivity(), ExternalActionSettingsActivity::class.java))
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceLink")?.apply {
                setOnPreferenceClickListener {
                    startActivity(Intent(requireActivity(), LinkRuleSettingsActivity::class.java))
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceInspire")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            InspireSettingsActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            findPreference<Preference>("preferenceBackgroundStability")?.apply {
                setOnPreferenceClickListener {
                    startActivity(
                        Intent(
                            requireActivity(),
                            BackgroundStabilityActivity::class.java
                        )
                    )
                    return@setOnPreferenceClickListener true
                }
            }

            preferenceService = findPreference<Preference>("preferenceService")?.apply {
                updateAccessibilityServiceStatus(this)
                setOnPreferenceClickListener {
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    intent.flags =
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    startActivity(intent)
                    return@setOnPreferenceClickListener true
                }
            }
        }

        override fun onResume() {
            super.onResume()
            preferenceService?.let { updateAccessibilityServiceStatus(it) }
            handlePendingNavigation()
        }

        fun handlePendingNavigation() {
            val targetPreferenceKey = activity?.intent
                ?.getStringExtra(SettingsSearchNavigator.EXTRA_TARGET_PREFERENCE_KEY)
                ?: return
            listView?.post {
                scrollToPreference(targetPreferenceKey)
                activity?.intent?.removeExtra(SettingsSearchNavigator.EXTRA_TARGET_PREFERENCE_KEY)
            }
        }

        private suspend fun refreshConfigurationSummaries() {
            val context = requireContext().applicationContext
            try {
                val triggers = FreeTriggerDataManager.readTriggers(context)
                val groups = GestureActionDataManager.readActionListTags(context)
                findPreference<Preference>("preferenceConfigTrigger")?.summary = getString(
                    R.string.settings_trigger_count, triggers.size, triggers.count { it.enable }
                )
                findPreference<Preference>("preferenceActionView")?.summary = getString(
                    R.string.settings_wheel_count, groups.size,
                    groups.firstOrNull { it.tag == ActionConfig.DEFAULT_TAG }?.name.orEmpty()
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("SettingsActivity", "Unable to read configuration summaries", failure)
                listOf("preferenceConfigTrigger", "preferenceActionView").forEach {
                    findPreference<Preference>(it)?.setSummary(R.string.settings_summary_unavailable)
                }
            }
        }

        private fun updateAccessibilityServiceStatus(preference: Preference) {
            lifecycleScope.launch(Dispatchers.IO) {
                autoOpenAccessibilityService(requireContext())
                val title = if (evoAccessibilityServiceIsEnable(requireContext())) {
                    getString(R.string.settings_accessibility_running)
                } else {
                    getString(R.string.settings_accessibility_off)
                }
                withContext(Dispatchers.Main) { preference.title = title }
            }
        }
    }
}

fun evoAccessibilityServiceIsEnable(context: Context): Boolean {
    val accessibilityManager =
        (context.getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager)
    val accessibilityServices = accessibilityManager.getEnabledAccessibilityServiceList(
        AccessibilityServiceInfo.FEEDBACK_ALL_MASK
    )
    for (info in accessibilityServices) {
        if (info.id.contains(context.packageName)) {
            return true
        }
    }
    return false
}

suspend fun autoOpenAccessibilityService(context: Context): Boolean =
    withContext(Dispatchers.Default) {
        if (evoAccessibilityServiceIsEnable(context)) {
            return@withContext true
        } else {
            try {
                Log.d("SettingsActivity", "autoOpenAccessibilityService: ")
                val enabledService = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
                val targetService = ComponentName(context, GestureService::class.java).flattenToString()
                val services = linkedSetOf<String>()
                enabledService
                    ?.split(':')
                    ?.asSequence()
                    ?.map(String::trim)
                    ?.filter { it.isNotEmpty() && it != "null" }
                    ?.forEach(services::add)
                services.add(targetService)
                Settings.Secure.putString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    services.joinToString(":")
                )
                Settings.Secure.putInt(
                    context.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1
                )
                delay(300)
                return@withContext true
            } catch (e: SecurityException) {
                return@withContext false
            }
        }
    }
