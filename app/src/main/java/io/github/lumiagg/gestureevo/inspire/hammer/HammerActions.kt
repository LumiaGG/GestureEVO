package io.github.lumiagg.gestureevo.inspire.hammer

import android.app.Activity
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.github.lumiagg.gestureevo.inspire.InspireHelperUtils
import io.github.lumiagg.gestureevo.search.SearchEngineExecutor
import io.github.lumiagg.gestureevo.search.config.SearchEngineDataManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Toolbar actions of the Big Bang sheet that reuse GestureEVO's own search and translation
 * flows. Java calls these statically from [BoomActionHandler].
 */
internal object HammerActions {
    private const val TAG = "HammerActions"

    /**
     * A click follows the configured search target. A long press asks for the same search in a
     * freeform window, through the same executor the search overlay uses.
     */
    @JvmStatic
    fun search(activity: Activity, text: String, freeform: Boolean) {
        val host = activity as? AppCompatActivity ?: return
        if (text.isBlank()) return
        host.lifecycleScope.launch {
            if (freeform) {
                val engine = try {
                    withContext(Dispatchers.IO) {
                        val engines = SearchEngineDataManager.readSearchEngineList(host)
                            .filter { it.showInSearchEngineList }
                        val defaultTag = SearchEngineDataManager.getDefaultEngineTag(host)
                        engines.firstOrNull { it.tag == defaultTag } ?: engines.firstOrNull()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Unable to load the default search engine", error)
                    null
                }
                if (engine != null) {
                    SearchEngineExecutor(host, engine, true) {}.execute(query = text)
                    return@launch
                }
            }
            InspireHelperUtils.searchText(host, text)
        }
    }

    @JvmStatic
    fun translate(activity: Activity, text: String) {
        val host = activity as? AppCompatActivity ?: return
        if (text.isBlank()) return
        host.lifecycleScope.launch { InspireHelperUtils.translateText(host, text) }
    }
}
