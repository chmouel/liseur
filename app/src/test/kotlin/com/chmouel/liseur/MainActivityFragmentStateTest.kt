package com.chmouel.liseur

import android.app.Fragment
import android.os.Bundle
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [28], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class MainActivityFragmentStateTest {

    class UnstrippedActivity : ComponentActivity()

    class StrippedActivity : ComponentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            stripPlatformFragments(savedInstanceState)
            super.onCreate(savedInstanceState)
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `stale obfuscated ReportFragment crashes without strip and restores cleanly with strip`() {
        val savedState = Bundle()
        val initialController = Robolectric.buildActivity(UnstrippedActivity::class.java).setup()
        initialController.get().savedStateRegistry.registerSavedStateProvider("test_sentinel") {
            Bundle().apply { putString("value", "keep-me") }
        }
        initialController.saveInstanceState(savedState)

        // Simulate an app update where the saved obfuscated class name now resolves to a non-Fragment class.
        val fmState = savedState.getParcelable<android.os.Parcelable>(PLATFORM_FRAGMENTS_STATE_KEY)
        assertNotNull("API 28 ComponentActivity should save ReportFragment state", fmState)
        val activeField = fmState!!.javaClass.getDeclaredField("mActive").apply { isAccessible = true }
        val active = activeField.get(fmState) as Array<*>
        val fragmentState = active.first { it != null }!!
        val classNameField = fragmentState.javaClass.getDeclaredField("mClassName").apply { isAccessible = true }
        classNameField.set(fragmentState, String::class.java.name)

        // Without stripping, Activity.onCreate fails with Fragment$InstantiationException -> ClassCastException.
        val unstrippedCopy = Bundle(savedState)
        var thrown: Throwable? = null
        try {
            Robolectric.buildActivity(UnstrippedActivity::class.java).create(unstrippedCopy)
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue(
            "Expected Fragment\$InstantiationException, got $thrown",
            thrown is Fragment.InstantiationException,
        )
        assertTrue(
            "Expected ClassCastException cause, got ${thrown?.cause}",
            thrown?.cause is ClassCastException,
        )

        // With stripPlatformFragments before super.onCreate, restoration succeeds and preserves SavedStateRegistry.
        val strippedCopy = Bundle(savedState)
        val recreated = Robolectric.buildActivity(StrippedActivity::class.java)
            .create(strippedCopy)
            .get()

        assertFalse(strippedCopy.containsKey(PLATFORM_FRAGMENTS_STATE_KEY))
        assertEquals(
            "keep-me",
            recreated.savedStateRegistry.consumeRestoredStateForKey("test_sentinel")?.getString("value"),
        )
        assertNotNull(
            "ComponentActivity should re-inject ReportFragment after super.onCreate",
            recreated.fragmentManager.findFragmentByTag("androidx.lifecycle.LifecycleDispatcher.report_fragment_tag"),
        )
    }

    @Test
    fun `stripPlatformFragments ignores null state`() {
        stripPlatformFragments(null)
    }
}
