package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.os.Looper
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateRelease
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import java.net.URL
import java.net.URLConnection

/**
 * During GitHub's rate limit a check finds the release without its description. "What's new" in About must keep
 * the notes an earlier check saved, not only in the saved copy but on the screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w1000dp-h700dp-land", shadows = [ManualUpdateCheckNotesTest.Lookup::class])
class ManualUpdateCheckNotesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var screen: DiPlayActivity? = null
    private val release = UpdateRelease(
        tagName = "v9.9.9",
        apkName = "DiPlay-9.9.9-geely.apk",
        apkUrl = "https://example.com/DiPlay-9.9.9-geely.apk",
        checksumsUrl = "https://example.com/SHA256SUMS.txt",
    )

    @Before fun setUp() = clearSettings()

    @After fun tearDown() {
        screen?.let { runCatching { it.finish() } }
        Lookup.found = null
        clearSettings()
    }

    private fun clearSettings() {
        for (name in listOf("diplay", "xcertplay_airplay", "diplay_update_availability")) {
            context.getSharedPreferences(name, 0).edit().clear().commit()
        }
    }

    @Test fun aCheckDuringTheRateLimitKeepsWhatsNewOnTheScreen() {
        UpdateAvailability.save(context, release.copy(notes = "- Faster start"))
        Lookup.found = release
        val home = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "home")).setup().get().also { screen = it }

        ReflectionHelpers.callInstanceMethod<Unit>(home, "checkForUpdates")
        val deadline = System.nanoTime() + 5_000_000_000L
        while (ReflectionHelpers.getField<Any>(home, "updateRelease") == null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }

        assertEquals("- Faster start", ReflectionHelpers.getField<UpdateRelease>(home, "updateRelease").notes)
        assertEquals("- Faster start", ReflectionHelpers.getField<UpdateRelease>(home, "availableUpdate").notes)
    }

    /** GitHub answers with the release found through the fallback, which has no description. */
    @Implements(className = "com.shilapi.xcertplay.update.UpdateReleaseLookup", isInAndroidSdk = false)
    internal class Lookup {
        @Implementation fun latest(installedVersion: String, userAgent: String,
            openConnection: (URL) -> URLConnection): UpdateRelease? = found

        companion object {
            @Volatile var found: UpdateRelease? = null
        }
    }
}
