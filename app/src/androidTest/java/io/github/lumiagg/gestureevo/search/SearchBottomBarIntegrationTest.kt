package io.github.lumiagg.gestureevo.search

import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityQuickSearchBinding
import io.github.lumiagg.gestureevo.databinding.SearchBottomBarItemBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.search.config.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBottomBarIntegrationTest {
    private val app = SearchResult.AppResult(APPModel("Maps", "example.maps"))
    private val shortcut = SearchResult.ShortcutResult("Display", "example://display", settingsRowId = 1)
    private val section = SearchBottomBarSection(listOf(app, shortcut), SearchBottomBarGridSize(1, 2), true)

    @Test fun bothLayoutsKeepInputAndTilesInsideTheKeyboardViewport() = onBothLayouts { binding ->
        val opened = mutableListOf<Pair<SearchResult, Boolean>>()
        binding.enginePager.visibility = View.GONE
        binding.searchBottomBar.render(listOf(section)) { result, longPress -> opened.add(result to longPress) }
        binding.resultPanel.visibility = View.VISIBLE
        binding.resultPanel.layoutParams.height = binding.searchInputRow.layoutParams.height
        layout(binding)
        val input = binding.bounds(binding.searchInputRow)
        val bar = binding.bounds(binding.searchBottomBar)
        assertTrue(binding.searchInput.width > 0 && binding.searchInput.height > 0)
        assertTrue(input.height() > 0 && input.bottom <= bar.top)
        assertTrue(bar.height() > 0 && bar.bottom <= binding.root.height - binding.root.paddingBottom)

        val tile = binding.tile("Maps")
        assertTrue(tile.root.performClick())
        assertTrue(tile.root.performLongClick())
        assertTrue(binding.tile("Display").root.performClick())
        assertEquals(listOf(app to false, app to true, shortcut to false), opened)

        binding.searchInput.setText("maps")
        binding.searchBottomBar.render(emptyList()) { _, _ -> error("Empty bar has no actions") }
        binding.enginePager.configure(QuickSearchEnginePager.Config(1, 5, true, false, false))
        binding.enginePager.visibility = View.VISIBLE
        layout(binding)
        assertEquals(View.GONE, binding.searchBottomBar.visibility)
        assertEquals(0, binding.searchBottomBar.preferredHeight)
        assertEquals("maps", binding.searchInput.text.toString())
        assertTrue(binding.enginePager.height > 0)
        assertTrue(binding.bounds(binding.searchInputRow).bottom <= binding.bounds(binding.enginePager).top)
    }

    @Test fun freezeChangesAffectOnlyTheAppAndSurviveAnIconReplacement() = onBothLayouts { binding ->
        binding.enginePager.visibility = View.GONE
        binding.searchBottomBar.setFrozenApps(setOf(app.app.pkgName))
        binding.searchBottomBar.render(listOf(section)) { _, _ -> }
        layout(binding)
        val tile = binding.tile("Maps")
        assertEquals(
            binding.root.context.getString(R.string.search_app_frozen_description, app.app.name),
            tile.root.contentDescription,
        )
        assertEquals(0.55f, tile.icon.imageFilterView.brightness, 0f)
        assertEquals(1f, binding.tile("Display").icon.imageFilterView.brightness, 0f)
        tile.icon.setImage(ColorDrawable(android.graphics.Color.WHITE))
        assertNotNull(tile.icon.imageFilterView.colorFilter)
        binding.searchBottomBar.setFrozenApps(emptySet())
        assertEquals(1f, tile.icon.imageFilterView.brightness, 0f)
        assertNull(tile.icon.imageFilterView.colorFilter)
        assertEquals(app.app.name, tile.root.contentDescription)
    }

    @Test fun themeRefreshDoesNotReplaceTextWithAnOldIcon() = onBothLayouts { binding ->
        binding.enginePager.visibility = View.GONE
        binding.searchBottomBar.render(listOf(section)) { _, _ -> }
        layout(binding)
        val icon = binding.tile("Maps").icon
        icon.setSearchAppIconFrozen(true)
        icon.setImageWithBackplate(ColorDrawable(android.graphics.Color.WHITE), tintColor = null, iconInset = 6)
        assertNotNull(icon.imageFilterView.colorFilter)
        icon.setImagePadding(3)
        assertEquals(6, icon.imageFilterView.paddingLeft)
        icon.setText("New")
        icon.refreshTheme()
        assertEquals(View.VISIBLE, icon.textView.visibility)
        assertEquals(View.GONE, icon.imageFilterView.visibility)
        assertEquals(1f, icon.imageFilterView.brightness, 0f)
        icon.setImage(ColorDrawable(android.graphics.Color.BLUE))
        assertNull(icon.imageFilterView.colorFilter)
    }

    private fun onBothLayouts(test: (ActivityQuickSearchBinding) -> Unit) = runBlocking {
        withContext(Dispatchers.Main) {
            val appContext = InstrumentationRegistry.getInstrumentation().targetContext
            val inflater = LayoutInflater.from(ContextThemeWrapper(appContext, R.style.Theme_GestureEVO))
            for (layout in listOf(R.layout.activity_quick_search, R.layout.activity_quick_search_bottom_input)) {
                test(ActivityQuickSearchBinding.bind(inflater.inflate(layout, null, false)))
            }
        }
    }

    private fun layout(binding: ActivityQuickSearchBinding) {
        val root = binding.root
        val density = root.resources.displayMetrics.density
        val width = (360 * density).toInt()
        val height = (640 * density).toInt()
        root.setPadding(0, 0, 0, (190 * density).toInt())
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
    }

    private fun ActivityQuickSearchBinding.bounds(view: View) = Rect(0, 0, view.width, view.height).also {
        root.offsetDescendantRectToMyCoords(view, it)
    }

    private fun ActivityQuickSearchBinding.tile(name: String): SearchBottomBarItemBinding {
        val label = searchBottomBar.descendants.filterIsInstance<TextView>()
            .single { it.id == R.id.label && it.text.toString() == name }
        return SearchBottomBarItemBinding.bind(label.parent as View)
    }
}
