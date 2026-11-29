package io.github.lumiagg.gestureevo.settings

import android.content.Intent
import android.view.View
import androidx.core.view.isVisible
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityInspireSettingsBinding

private const val EXTRA_FEATURE_SECTION = "feature_settings_section"

internal fun InspireSettingsActivity.showFeatureSettingsPage(
    binding: ActivityInspireSettingsBinding,
): Boolean {
    val modules = listOf(
        Triple(binding.screenContentEntry, binding.screenContentSwitchCard, R.string.feature_screen_content),
        Triple(binding.pointerEntry, binding.pointerFeatureCard, R.string.feature_pointer),
        Triple(binding.shareEntry, binding.defaultShareBehaviorCard, R.string.feature_share_drop),
        Triple(binding.globalPressEntry, binding.globalPressCard, R.string.feature_global_press),
    )
    val pages = modules.associateBy { (_, card) -> card.id }
    val explicitPage = intent.getIntExtra(EXTRA_FEATURE_SECTION, View.NO_ID)
    val anchor = intent.getIntExtra(SettingsSearchNavigator.EXTRA_TARGET_VIEW_ID, View.NO_ID)
    val targetPage = pages[explicitPage] ?: generateSequence(binding.root.findViewById<View>(anchor)) {
        it.parent as? View
    }.firstNotNullOfOrNull { pages[it.id] }

    binding.featureDirectory.isVisible = targetPage == null
    modules.forEach { module -> module.second.isVisible = module == targetPage }
    if (targetPage != null) {
        val (_, card, title) = targetPage
        // Retain a search-opened module when the activity is recreated.
        intent.putExtra(EXTRA_FEATURE_SECTION, card.id)
        binding.toolbar.setTitle(title)
        binding.screenLinkRulesEntry.setOnClickListener { openLinkDistribution() }
        binding.pointerLinkRulesEntry.setOnClickListener { openLinkDistribution() }
        return false
    }

    modules.forEach { (entry, card) ->
        entry.setOnClickListener {
            startActivity(Intent(this, InspireSettingsActivity::class.java).putExtra(EXTRA_FEATURE_SECTION, card.id))
        }
    }
    binding.linkDistributionEntry.setOnClickListener { openLinkDistribution() }
    binding.freeformEntry.setOnClickListener { startActivity(Intent(this, FreeFormSettingsActivity::class.java)) }
    binding.dynamicShortcutsEntry.setOnClickListener {
        startActivity(Intent(this, DynamicShortcutSettingsActivity::class.java))
    }
    return true
}

private fun InspireSettingsActivity.openLinkDistribution() {
    startActivity(Intent(this, LinkRuleSettingsActivity::class.java))
}
