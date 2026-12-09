package io.github.lumiagg.gestureevo.utils.shortcuts

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutProviderTestActivity : Activity()

class LegacyShortcutProvidersTest {
    @Test
    fun findsAndExplicitlyTargetsPublicProviderWithoutDefaultCategory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val testPackage = instrumentation.context.packageName
        val component = ComponentName(testPackage, ShortcutProviderTestActivity::class.java.name)
        val implicitIntent = Intent(Intent.ACTION_CREATE_SHORTCUT).setPackage(testPackage)
        assertNull(context.packageManager.resolveActivity(implicitIntent, PackageManager.MATCH_DEFAULT_ONLY))

        val provider = queryLegacyShortcutProviders(context, testPackage).single()
        val launchIntent = provider.shortcutCreationIntent()
        assertEquals(Intent.ACTION_CREATE_SHORTCUT, launchIntent.action)
        assertEquals(component, launchIntent.component)
        assertEquals(component.className, context.packageManager.resolveActivity(launchIntent, 0)?.activityInfo?.name)
    }
}
